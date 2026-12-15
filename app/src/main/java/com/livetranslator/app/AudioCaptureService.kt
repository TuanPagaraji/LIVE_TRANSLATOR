package com.livetranslator.app

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import android.util.Base64
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sqrt

private class WorkerHttpException(
    val statusCode: Int,
    message: String
) : Exception(message)

class AudioCaptureService : Service() {

    companion object {
        const val ACTION_START = "com.livetranslator.START_CAPTURE"
        const val ACTION_STOP = "com.livetranslator.STOP_CAPTURE"

        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_DATA = "projection_data"
        const val EXTRA_AUDIO_SOURCE = "audio_source"

        const val SOURCE_MICROPHONE = "MICROPHONE"
        const val SOURCE_INTERNAL = "INTERNAL"

        const val PREFS = "live_translator_audio"
        const val KEY_STATUS = "status"
        const val KEY_LEVEL = "level"
        const val KEY_LANGUAGE = "detected_language"
        const val KEY_AUDIO_SOURCE = "audio_source"

        const val KEY_RECORDING_STATE = "recording_state"
        const val KEY_PROCESSING_STATE = "processing_state"

        const val RECORDING_IDLE = "IDLE"
        const val RECORDING_STARTING = "STARTING"
        const val RECORDING_ACTIVE = "RECORDING"
        const val RECORDING_STOPPING = "STOPPING"
        const val RECORDING_STOPPED = "STOPPED"

        const val PROCESSING_IDLE = "IDLE"
        const val PROCESSING_ACTIVE = "ACTIVE"
        const val PROCESSING_DRAINING = "DRAINING"

        private const val CHANNEL_ID = "live_translator_capture"
        private const val NOTIFICATION_ID = 1001
        private const val TAG = "LiveTranslatorAudio"

        private const val SAMPLE_RATE = 16000
        private const val CHANNEL_COUNT = 2
        private const val CHUNK_SECONDS = 2
        private const val CHUNK_SAMPLES =
            SAMPLE_RATE * CHANNEL_COUNT * CHUNK_SECONDS

        private const val MIN_AUDIO_RMS = 250.0
        private const val MAX_RESPONSE_SIZE = 1024 * 1024
        // Antrean TTS tidak dibatasi dengan membuang teks.
        private const val MAX_UPLOAD_RETRIES = 2
    }

    private var projection: MediaProjection? = null
    private var audioRecord: AudioRecord? = null
    private var captureThread: Thread? = null

    private val running = AtomicBoolean(false)

    private val persistentDrainScheduled = AtomicBoolean(false)
    private val persistentDrainLock = Any()


    // Status untuk menyelesaikan antrean ketika STOP normal.
    private val acceptingUploads = AtomicBoolean(false)
    private val gracefulStopRequested = AtomicBoolean(false)
    private val gracefulFinalizationStarted = AtomicBoolean(false)
    private val gracefulShutdownCompleted = AtomicBoolean(false)

    private val mainHandler = Handler(Looper.getMainLooper())

    // Satu upload aktif dan maksimal dua potongan menunggu.
    // Batas antrean menjaga penggunaan RAM tetap terkendali.
    private val uploadExecutor = ThreadPoolExecutor(
        1,
        1,
        0L,
        TimeUnit.MILLISECONDS,
        ArrayBlockingQueue<Runnable>(2),
        ThreadPoolExecutor.AbortPolicy()
    )

    private val connectionLock = Any()
    private var activeConnection: HttpURLConnection? = null

    private var textToSpeech: TextToSpeech? = null
    private var ttsReady = false
    private var lastSpokenText = ""

    // Seluruh variabel antrean TTS hanya diakses dari main thread.
    private val pendingTtsTexts = ArrayDeque<String>()
    private var ttsOutstandingCount = 0
    private var activeTtsUtteranceId: String? = null

    override fun onCreate() {
        super.onCreate()

        textToSpeech = TextToSpeech(this) { result ->
            mainHandler.post {
                if (gracefulShutdownCompleted.get()) {
                    return@post
                }

                if (result == TextToSpeech.SUCCESS) {
                    val ttsAudioAttributes = AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()

                    val audioAttributesResult =
                        textToSpeech?.setAudioAttributes(ttsAudioAttributes)

                    if (audioAttributesResult != TextToSpeech.SUCCESS) {
                        Log.w(TAG, "Pengaturan AudioAttributes TTS tidak berhasil")
                    }

                    val languageResult = textToSpeech?.setLanguage(
                        Locale("id", "ID")
                    )

                    ttsReady =
                        languageResult != TextToSpeech.LANG_MISSING_DATA &&
                        languageResult != TextToSpeech.LANG_NOT_SUPPORTED

                    textToSpeech?.setOnUtteranceProgressListener(
                        object : UtteranceProgressListener() {
                            override fun onStart(utteranceId: String?) {
                                Log.d(TAG, "TTS mulai: $utteranceId")
                            }

                            override fun onDone(utteranceId: String?) {
                                mainHandler.post {
                                    completeTtsUtterance(
                                        utteranceId,
                                        "TTS selesai"
                                    )
                                }
                            }

                            override fun onError(utteranceId: String?) {
                                mainHandler.post {
                                    completeTtsUtterance(
                                        utteranceId,
                                        "TTS mengalami error"
                                    )
                                }
                            }

                            override fun onStop(
                                utteranceId: String?,
                                interrupted: Boolean
                            ) {
                                mainHandler.post {
                                    completeTtsUtterance(
                                        utteranceId,
                                        "TTS dihentikan, interrupted=$interrupted"
                                    )
                                }
                            }
                        }
                    )

                    if (!ttsReady) {
                        Log.w(TAG, "Bahasa Indonesia TTS tidak tersedia")
                    } else {
                        Log.i(TAG, "TTS siap")
                        flushPendingTts()
                    }
                } else {
                    ttsReady = false
                    Log.e(TAG, "Inisialisasi TTS gagal")
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int
    ): Int {

        when (intent?.action) {

            ACTION_START -> {
                if (gracefulStopRequested.get()) {
                    updateStatus("SEDANG MENYELESAIKAN AUDIO")
                    return START_NOT_STICKY
                }

                if (running.get()) {
                    updateStatus("AUDIO SUDAH BERJALAN")
                    return START_NOT_STICKY
                }

                try {
                    val audioSource = intent.getStringExtra(
                        EXTRA_AUDIO_SOURCE
                    ) ?: SOURCE_INTERNAL

                    if (
                        audioSource != SOURCE_MICROPHONE &&
                        audioSource != SOURCE_INTERNAL
                    ) {
                        throw IllegalStateException(
                            "Sumber audio tidak dikenal"
                        )
                    }

                    startForegroundNotification(audioSource)

                    val resultCode = intent.getIntExtra(
                        EXTRA_RESULT_CODE,
                        0
                    )

                    val data = if (Build.VERSION.SDK_INT >= 33) {
                        intent.getParcelableExtra(
                            EXTRA_DATA,
                            Intent::class.java
                        )
                    } else {
                        @Suppress("DEPRECATION")
                        intent.getParcelableExtra(EXTRA_DATA)
                    }

                    if (
                        audioSource == SOURCE_INTERNAL &&
                        (data == null || resultCode != Activity.RESULT_OK)
                    ) {
                        throw IllegalStateException(
                            "Data izin MediaProjection tidak valid"
                        )
                    }

                    updateRecordingState(RECORDING_STARTING)
                    updateProcessingState(PROCESSING_ACTIVE)

                    startCapture(resultCode, data, audioSource)

                } catch (e: Exception) {
                    Log.e(TAG, "Gagal memulai layanan", e)
                    updateStatus("GAGAL: ${e.message}")
                    stopCapture(updateStatus = false)
                    stopSelf()
                }
            }

            ACTION_STOP -> {
                requestGracefulStop()
            }

            else -> {
                stopSelf()
            }
        }

        return START_NOT_STICKY
    }

    private fun startForegroundNotification(audioSource: String) {
        val manager = getSystemService(
            NotificationManager::class.java
        )

        val channel = NotificationChannel(
            CHANNEL_ID,
            "LIVE TRANSLATOR Audio",
            NotificationManager.IMPORTANCE_LOW
        )

        manager.createNotificationChannel(channel)

        val notification = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("LIVE TRANSLATOR")
            .setContentText("Audio diterjemahkan secara langsung")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                if (audioSource == SOURCE_MICROPHONE) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                } else {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                }
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun startCapture(
        resultCode: Int,
        data: Intent?,
        audioSource: String
    ) {
        try {
            val recorderBuilder: AudioRecord.Builder

            if (audioSource == SOURCE_MICROPHONE) {
                recorderBuilder = AudioRecord.Builder()
                    .setAudioSource(MediaRecorder.AudioSource.MIC)
            } else {
                val projectionData = data
                    ?: throw IllegalStateException(
                        "Data izin MediaProjection tidak tersedia"
                    )

                val manager = getSystemService(
                    MEDIA_PROJECTION_SERVICE
                ) as MediaProjectionManager

                val mediaProjection = manager.getMediaProjection(
                    resultCode,
                    projectionData
                ) ?: throw IllegalStateException(
                    "MediaProjection tidak tersedia"
                )

                projection = mediaProjection

                mediaProjection.registerCallback(
                    object : MediaProjection.Callback() {
                        override fun onStop() {
                            Log.i(TAG, "MediaProjection dihentikan")

                            if (gracefulStopRequested.get()) {
                                Log.i(TAG, "Callback diabaikan selama graceful shutdown")
                                return
                            }

                            if (!running.get()) {
                                stopSelf()
                                return
                            }

                            stopCapture(
                                finalStatus = "CAPTURE DIHENTIKAN SISTEM",
                                stopProjection = false
                            )

                            stopSelf()
                        }
                    },
                    mainHandler
                )

                val config = AudioPlaybackCaptureConfiguration
                    .Builder(mediaProjection)
                    .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                    .addMatchingUsage(AudioAttributes.USAGE_GAME)
                    .build()

                recorderBuilder = AudioRecord.Builder()
                    .setAudioPlaybackCaptureConfig(config)
            }

            val format = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                .build()

            val minBuffer = AudioRecord.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_STEREO,
                AudioFormat.ENCODING_PCM_16BIT
            )

            if (minBuffer <= 0) {
                throw IllegalStateException(
                    "Format audio tidak didukung: $minBuffer"
                )
            }

            val bufferSize = minBuffer * 2

            val recorder = recorderBuilder
                .setAudioFormat(format)
                .setBufferSizeInBytes(bufferSize)
                .build()

            audioRecord = recorder

            if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                throw IllegalStateException(
                    "AudioRecord gagal diinisialisasi"
                )
            }

            recorder.startRecording()

            if (recorder.recordingState !=
                AudioRecord.RECORDSTATE_RECORDING
            ) {
                throw IllegalStateException(
                    "AudioRecord tidak berhasil dimulai"
                )
            }

            // Bersihkan file sementara dari penulisan yang terputus.
            val removedTempFiles =
                PersistentAudioStore.cleanupOrphanedTempFiles(this)

            if (removedTempFiles > 0) {
                Log.i(
                    TAG,
                    "File audio sementara dibersihkan: $removedTempFiles"
                )
            }

            // Pulihkan audio staging dari sesi sebelumnya.
            val recoveredCapture =
                PersistentAudioStore.recoverInterruptedCapture(this)

            if (recoveredCapture != null) {
                Log.w(
                    TAG,
                    "AUDIO SESI SEBELUMNYA DIPULIHKAN: ${recoveredCapture.name}"
                )
            }

            // Siapkan status untuk sesi capture yang baru.
            acceptingUploads.set(true)


            // Pulihkan audio tertunda dari sesi sebelumnya.
            schedulePersistentDrain()

            gracefulStopRequested.set(false)
            gracefulFinalizationStarted.set(false)
            gracefulShutdownCompleted.set(false)

            running.set(true)
            updateStatus("MENANGKAP AUDIO")

            // Status diperbarui setelah AudioRecord benar-benar aktif,
            // tetapi sebelum capture thread mulai berjalan.
            updateRecordingState(RECORDING_ACTIVE)

            val thread = Thread {
                captureLoop(bufferSize / 2)
            }

            thread.name = "LiveTranslatorCapture"
            captureThread = thread
            thread.start()

            Log.i(TAG, "Audio capture berhasil dimulai")

        } catch (e: Exception) {
            Log.e(TAG, "Capture gagal", e)

            stopCapture(
                finalStatus = "GAGAL: ${e.message}"
            )

            stopSelf()
        }
    }

    private fun captureLoop(bufferSamples: Int) {
        val buffer = ShortArray(bufferSamples.coerceAtLeast(1024))

        var chunkSampleCount = 0
        var sumSquares = 0.0
        var errorMessage: String? = null

        while (running.get()) {
            try {
                val recorder = audioRecord ?: break

                val count = recorder.read(
                    buffer,
                    0,
                    buffer.size
                )

                if (count > 0) {
                    var localSum = 0.0

                    for (i in 0 until count) {
                        val value = buffer[i].toDouble()
                        localSum += value * value
                    }

                    val bytes = ByteArray(count * 2)

                    for (i in 0 until count) {
                        val sample = buffer[i].toInt()
                        bytes[i * 2] = sample.toByte()
                        bytes[i * 2 + 1] =
                            (sample shr 8).toByte()
                    }

                    // Simpan hasil capture sebelum melanjutkan pemrosesan.
                    // Jika gagal, staging yang sudah ada tidak dihapus.
                    PersistentAudioStore.appendCapture(this, bytes)

                    sumSquares += localSum
                    chunkSampleCount += count

                    val rms = sqrt(localSum / count)

                    val level = (
                        rms / 32768.0 * 100.0
                    ).toInt().coerceIn(0, 100)

                    getSharedPreferences(
                        PREFS,
                        MODE_PRIVATE
                    ).edit()
                        .putInt(KEY_LEVEL, level)
                        .apply()

                    if (chunkSampleCount >= CHUNK_SAMPLES) {
                        val averageRms = sqrt(
                            sumSquares / chunkSampleCount
                        )

                        if (averageRms >= MIN_AUDIO_RMS) {
                            val file =
                                PersistentAudioStore.finalizeCapture(this)

                            if (file != null) {
                                Log.i(
                                    TAG,
                                    "Audio capture difinalisasi: ${file.name}"
                                )
                                updateStatus(
                                    "AUDIO TERSIMPAN - MENUNGGU TERJEMAHAN"
                                )
                                schedulePersistentDrain()
                            }
                        } else {
                            if (!PersistentAudioStore.discardCapture(this)) {
                                throw IllegalStateException(
                                    "Gagal membuang staging audio senyap"
                                )
                            }

                            Log.d(TAG, "Potongan audio senyap dilewati")
                        }

                        chunkSampleCount = 0
                        sumSquares = 0.0
                    }

                } else if (count < 0) {
                    errorMessage = "KESALAHAN AUDIO: $count"
                    break
                }

            } catch (e: Exception) {
                Log.e(TAG, "Audio capture atau penyimpanan gagal", e)
                errorMessage = "KESALAHAN AUDIO: ${e.message}"
                break
            }
        }

        // STOP normal: finalisasi staging yang belum mencapai 2 detik.
        if (gracefulStopRequested.get()) {
            try {
                if (chunkSampleCount > 0) {
                    val averageRms = sqrt(
                        sumSquares / chunkSampleCount
                    )

                    if (averageRms >= MIN_AUDIO_RMS) {
                        val file =
                            PersistentAudioStore.finalizeCapture(this)

                        if (file != null) {
                            Log.i(
                                TAG,
                                "Audio terakhir difinalisasi: ${file.name}"
                            )
                        }

                        schedulePersistentDrain()
                    } else {
                        if (!PersistentAudioStore.discardCapture(this)) {
                            throw IllegalStateException(
                                "Gagal membuang staging audio terakhir yang senyap"
                            )
                        }

                        Log.d(TAG, "Sisa audio senyap dilewati")
                    }
                }
            } catch (e: Exception) {
                // Staging dipertahankan jika finalisasi gagal.
                Log.e(TAG, "Gagal memfinalisasi audio terakhir", e)
            }

            // Audio terakhir sudah difinalisasi atau staging
            // dipertahankan jika finalisasi gagal.
            // Lepaskan perangkat sebelum menunggu upload dan TTS.
            releaseCaptureResources()
            updateRecordingState(RECORDING_STOPPED)

            Log.i(TAG, "Perekaman selesai; perangkat audio dilepas")

            beginUploadDrain()
            return
        }

        // Jika capture berhenti tidak normal, staging tetap ada
        // dan akan dipulihkan ketika sesi berikutnya dimulai.
        if (running.get()) {
            mainHandler.post {
                if (running.get()) {
                    stopCapture(
                        finalStatus = errorMessage ?: "CAPTURE TERHENTI"
                    )
                    stopSelf()
                }
            }
        }
    }


    private fun submitAudioChunk(pcm: ByteArray): Boolean {
        if (!acceptingUploads.get()) return false

        return try {
            val file = PersistentAudioStore.enqueue(this, pcm)

            Log.i(
                TAG,
                "Audio tersimpan permanen: ${file.name}, ${pcm.size} bytes"
            )

            updateStatus(
                "AUDIO TERSIMPAN - MENUNGGU TERJEMAHAN"
            )

            schedulePersistentDrain()
            true

        } catch (e: Exception) {
            Log.e(TAG, "Gagal menyimpan audio permanen", e)
            updateStatus("GAGAL MENYIMPAN AUDIO")
            false
        }
    }

    private fun schedulePersistentDrain() {
        if (!acceptingUploads.get()) return

        if (!persistentDrainScheduled.compareAndSet(false, true)) {
            return
        }

        try {
            uploadExecutor.execute {
                try {
                    processPersistentAudioQueue()
                } finally {
                    persistentDrainScheduled.set(false)

                    // Memeriksa kembali kemungkinan ada audio
                    // yang masuk ketika proses antrean berakhir.
                    synchronized(persistentDrainLock) {
                        if (
                            acceptingUploads.get() &&
                            PersistentAudioStore.pendingCount(this) > 0
                        ) {
                            schedulePersistentDrain()
                        }
                    }
                }
            }
        } catch (e: RejectedExecutionException) {
            persistentDrainScheduled.set(false)
            Log.w(TAG, "Executor menolak proses antrean", e)
        } catch (e: Exception) {
            persistentDrainScheduled.set(false)
            Log.e(TAG, "Gagal menjadwalkan antrean permanen", e)
        }
    }

    private fun processPersistentAudioQueue() {
        while (acceptingUploads.get()) {
            val pending = PersistentAudioStore.pendingFiles(this)
            val file = pending.firstOrNull() ?: break

            try {
                val url = AppConfigStore
                    .getWorkerUrl(this)
                    .trim()
                    .trimEnd('/')

                val token = AppConfigStore.getToken(this)

                if (url.isBlank() || token.isBlank()) {
                    updateStatus("URL/TOKEN WORKER BELUM DIATUR")
                    break
                }

                updateStatus(
                    "MENERJEMAHKAN AUDIO (${pending.size} TERTUNDA)"
                )

                val pcm = PersistentAudioStore.readAudio(file)
                val wav = createWav(pcm)

                val contextJson = PersistentAudioStore.recentTranscriptContext(this)
                val contextHeader = if (contextJson.isBlank()) "" else
                    Base64.encodeToString(
                        contextJson.toByteArray(Charsets.UTF_8),
                        Base64.NO_WRAP
                    )

                val started = System.nanoTime()
                val response = sendAudioWithRetry(url, token, wav, contextHeader)
                val elapsed = (System.nanoTime() - started) / 1_000_000

                Log.i(TAG, "Cloudflare selesai dalam ${elapsed} ms")

                if (!acceptingUploads.get()) {
                    // File tetap disimpan jika proses dihentikan.
                    break
                }

                if (!response.optBoolean("ok", false)) {
                    val error = response.optString(
                        "error",
                        "Pemrosesan audio gagal"
                    )

                    Log.e(TAG, "Worker error: $error")
                    updateStatus("AUDIO TERTUNDA: $error")
                    break
                }

                val translated = response.optString(
                    "translated",
                    ""
                ).trim()

                val original = response.optString(
                    "original",
                    ""
                ).trim()

                val language = response.optString(
                    "detected_language",
                    ""
                ).trim()

                if (language.isNotBlank() && language != "unknown") {
                    val languageName = getLanguageName(language)

                    getSharedPreferences(PREFS, MODE_PRIVATE)
                        .edit()
                        .putString(
                            KEY_LANGUAGE,
                            "Bahasa $languageName terdeteksi"
                        )
                        .apply()

                    Log.i(TAG, "Bahasa terdeteksi: $languageName")
                }

                if (translated.isNotBlank()) {
                    // Simpan hasil terlebih dahulu.
                    // File audio tidak boleh dihapus sebelum
                    // hasil terjemahan tersimpan secara permanen.
                    PersistentAudioStore.appendTranscript(
                        this,
                        file.name,
                        original,
                        translated,
                        language
                    )

                    Log.i(
                        TAG,
                        "Terjemahan tersimpan: ${file.name}"
                    )

                    if (!acceptingUploads.get()) {
                        // Transkrip sudah aman. Audio masih
                        // dipertahankan sampai proses berikutnya.
                        break
                    }

                    showTranslatedSubtitle(translated)
                    speakTranslation(translated)

                    Log.d(TAG, "Teks asli: $original")
                    Log.d(TAG, "Terjemahan: $translated")
                } else {
                    // Audio tanpa hasil tetap disimpan di arsip.
                    // Lanjutkan antrean agar satu file tidak memblokir lainnya.
                    val archived = PersistentAudioStore.archiveAudio(
                        file,
                        "no_translation"
                    )
                    Log.w(
                        TAG,
                        "AUDIO TANPA TERJEMAHAN DIARSIPKAN: ${archived.name}"
                    )
                    updateStatus(
                        "AUDIO TANPA UCAPAN DIARSIPKAN - MELANJUTKAN ANTREAN"
                    )
                    continue
                }

                // Baru hapus setelah respons valid dan,
                // jika ada ucapan, transkrip sudah tersimpan.
                if (!PersistentAudioStore.deleteAudio(file)) {
                    Log.e(TAG, "Gagal menghapus audio selesai: ${file.name}")
                    updateStatus("HASIL TERSIMPAN - AUDIO PERLU PEMBERSIHAN")
                    break
                }

                val remaining = PersistentAudioStore.pendingCount(this)

                if (remaining > 0) {
                    updateStatus(
                        "TERJEMAHAN BERHASIL - SISA $remaining AUDIO"
                    )
                } else {
                    updateStatus("TERJEMAHAN BERHASIL")
                }

            } catch (e: Exception) {
                Log.e(
                    TAG,
                    "Pemrosesan audio tertunda: ${file.name}",
                    e
                )

                if (acceptingUploads.get()) {
                    updateStatus(
                        "AUDIO TERTUNDA: ${PersistentAudioStore.pendingCount(this)}"
                    )
                }

                // Jangan melompati file yang gagal.
                // Urutan audio berikutnya harus tetap dijaga.
                break
            }
        }

        val remaining = PersistentAudioStore.pendingCount(this)

        Log.i(TAG, "Antrean permanen tersisa: $remaining")
    }

    private fun createWav(pcm: ByteArray): ByteArray {
        val output = ByteArrayOutputStream(pcm.size + 44)
        val data = DataOutputStream(output)

        val byteRate = SAMPLE_RATE * CHANNEL_COUNT * 2
        val blockAlign = CHANNEL_COUNT * 2

        data.writeBytes("RIFF")
        writeLittleEndianInt(data, 36 + pcm.size)
        data.writeBytes("WAVE")

        data.writeBytes("fmt ")
        writeLittleEndianInt(data, 16)
        writeLittleEndianShort(data, 1)
        writeLittleEndianShort(data, CHANNEL_COUNT)
        writeLittleEndianInt(data, SAMPLE_RATE)
        writeLittleEndianInt(data, byteRate)
        writeLittleEndianShort(data, blockAlign)
        writeLittleEndianShort(data, 16)

        data.writeBytes("data")
        writeLittleEndianInt(data, pcm.size)
        data.write(pcm)
        data.flush()

        return output.toByteArray()
    }

    private fun writeLittleEndianInt(
        output: DataOutputStream,
        value: Int
    ) {
        output.writeByte(value and 0xff)
        output.writeByte((value shr 8) and 0xff)
        output.writeByte((value shr 16) and 0xff)
        output.writeByte((value shr 24) and 0xff)
    }

    private fun writeLittleEndianShort(
        output: DataOutputStream,
        value: Int
    ) {
        output.writeByte(value and 0xff)
        output.writeByte((value shr 8) and 0xff)
    }

    private fun sendAudioWithRetry(
        workerUrl: String,
        token: String,
        wav: ByteArray,
        contextHeader: String
    ): JSONObject {
        val endpoint = URL("$workerUrl/process")
        val protocol = endpoint.protocol.lowercase(Locale.ROOT)

        require(protocol == "http" || protocol == "https") {
            "URL Worker harus menggunakan HTTP atau HTTPS"
        }

        var attempt = 0

        while (true) {
            if (!acceptingUploads.get()) {
                throw InterruptedException("Capture sudah dihentikan")
            }

            try {
                return sendAudio(workerUrl, token, wav, contextHeader)
            } catch (e: WorkerHttpException) {
                val retryable = e.statusCode == 429 ||
                    e.statusCode in 500..599

                if (!retryable || attempt >= MAX_UPLOAD_RETRIES) {
                    throw e
                }

                attempt++
                Log.w(
                    TAG,
                    "HTTP ${e.statusCode}; percobaan ulang $attempt/$MAX_UPLOAD_RETRIES"
                )
            } catch (e: IOException) {
                if (attempt >= MAX_UPLOAD_RETRIES) throw e

                attempt++
                Log.w(
                    TAG,
                    "Gangguan jaringan; percobaan ulang $attempt/$MAX_UPLOAD_RETRIES",
                    e
                )
            }

            if (!acceptingUploads.get()) {
                throw InterruptedException("Capture dihentikan saat retry")
            }

            try {
                Thread.sleep(1000L * attempt)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw e
            }
        }
    }

    private fun sendAudio(
        workerUrl: String,
        token: String,
        wav: ByteArray,
        contextHeader: String
    ): JSONObject {
        val endpoint = URL("$workerUrl/process")
        val connection = endpoint.openConnection() as HttpURLConnection

        synchronized(connectionLock) {
            if (!acceptingUploads.get()) {
                connection.disconnect()
                throw IllegalStateException("Capture sudah dihentikan")
            }

            activeConnection = connection
        }

        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 20000
            connection.readTimeout = 60000
            connection.doOutput = true
            connection.useCaches = false

            connection.setRequestProperty(
                "Authorization",
                "Bearer $token"
            )

            connection.setRequestProperty(
                "Content-Type",
                "audio/wav"
            )

            connection.setRequestProperty(
                "Accept",
                "application/json"
            )

            if (contextHeader.isNotBlank()) {
                connection.setRequestProperty(
                    "X-Translation-Context",
                    contextHeader
                )
            }

            connection.setFixedLengthStreamingMode(wav.size)

            connection.outputStream.use { stream ->
                stream.write(wav)
                stream.flush()
            }

            val statusCode = connection.responseCode

            val responseStream = if (statusCode in 200..299) {
                connection.inputStream
            } else {
                connection.errorStream
            }

            val contentLength = connection.getHeaderFieldLong(
                "Content-Length",
                -1L
            )

            if (contentLength > MAX_RESPONSE_SIZE) {
                throw IllegalStateException(
                    "Respons Worker terlalu besar"
                )
            }

            val responseText = responseStream?.use { stream ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                var totalBytes = 0

                while (true) {
                    val remaining = MAX_RESPONSE_SIZE + 1 - totalBytes
                    if (remaining <= 0) {
                        throw IllegalStateException(
                            "Respons Worker terlalu besar"
                        )
                    }

                    val count = stream.read(
                        buffer,
                        0,
                        minOf(buffer.size, remaining)
                    )

                    if (count < 0) break
                    if (count == 0) continue

                    output.write(buffer, 0, count)
                    totalBytes += count

                    if (totalBytes > MAX_RESPONSE_SIZE) {
                        throw IllegalStateException(
                            "Respons Worker terlalu besar"
                        )
                    }
                }

                String(output.toByteArray(), Charsets.UTF_8)
            } ?: ""

            if (statusCode !in 200..299) {
                val errorMessage = try {
                    JSONObject(responseText).optString(
                        "error",
                        "Kesalahan server"
                    )
                } catch (_: Exception) {
                    "Respons error bukan JSON valid"
                }

                throw WorkerHttpException(
                    statusCode,
                    "HTTP $statusCode: $errorMessage"
                )
            }

            return try {
                JSONObject(responseText)
            } catch (e: Exception) {
                throw IllegalStateException(
                    "Respons Worker tidak valid (HTTP $statusCode)"
                )
            }

        } finally {
            try {
                connection.disconnect()
            } finally {
                synchronized(connectionLock) {
                    if (activeConnection === connection) {
                        activeConnection = null
                    }
                }
            }
        }
    }

    private fun showTranslatedSubtitle(text: String) {
        val subtitlePostedAtNanos = System.nanoTime()

        mainHandler.post {
            val subtitleDisplayedAtNanos = System.nanoTime()
            Log.i(
                TAG,
                "LATENCY pengiriman subtitle ke Main Thread: ${(subtitleDisplayedAtNanos - subtitlePostedAtNanos) / 1_000_000} ms"
            )

            if (!acceptingUploads.get()) return@post

            val intent = Intent(
                this,
                FloatingSubtitleService::class.java
            ).apply {
                action = FloatingSubtitleService.ACTION_UPDATE
                putExtra(
                    FloatingSubtitleService.EXTRA_TEXT,
                    text
                )
            }

            try {
                startService(intent)
            } catch (e: Exception) {
                Log.e(TAG, "Gagal memperbarui subtitle", e)
            }
        }
    }


    private fun speakTranslation(text: String) {
        mainHandler.post {
            if (
                !acceptingUploads.get() ||
                gracefulShutdownCompleted.get()
            ) {
                return@post
            }

            lastSpokenText = text
            pendingTtsTexts.addLast(text)

            Log.d(
                TAG,
                "Terjemahan masuk antrean TTS. Antrean=${pendingTtsTexts.size}"
            )

            flushPendingTts()
        }
    }

    private fun completeTtsUtterance(
        utteranceId: String?,
        result: String
    ) {
        if (utteranceId == null || utteranceId != activeTtsUtteranceId) {
            Log.d(TAG, "Callback TTS lama diabaikan: $utteranceId")
            return
        }

        activeTtsUtteranceId = null
        ttsOutstandingCount = 0

        Log.d(TAG, "$result: $utteranceId")

        if (acceptingUploads.get()) {
            flushPendingTts()
        }
    }

    private fun flushPendingTts() {
        if (
            !acceptingUploads.get() ||
            !ttsReady ||
            activeTtsUtteranceId != null ||
            pendingTtsTexts.isEmpty()
        ) {
            return
        }

        val text = pendingTtsTexts.removeFirst()
        val utteranceId = "live_translator_${System.nanoTime()}"

        activeTtsUtteranceId = utteranceId
        ttsOutstandingCount = 1

        try {
            val result = textToSpeech?.speak(
                text,
                TextToSpeech.QUEUE_ADD,
                null,
                utteranceId
            ) ?: TextToSpeech.ERROR

            if (result == TextToSpeech.ERROR) {
                activeTtsUtteranceId = null
                ttsOutstandingCount = 0
                pendingTtsTexts.addFirst(text)
                ttsReady = false
                Log.e(TAG, "TTS menolak ucapan; teks dipertahankan: $utteranceId")
            } else {
                Log.d(TAG, "Ucapan dikirim ke TTS: $utteranceId")
            }
        } catch (e: Exception) {
            activeTtsUtteranceId = null
            ttsOutstandingCount = 0
            pendingTtsTexts.addFirst(text)
            ttsReady = false
            Log.e(TAG, "TTS gagal; teks dipertahankan dalam antrean", e)
        }
    }


    private fun submitFinalAudioChunk(pcm: ByteArray): Boolean {
        if (!acceptingUploads.get()) {
            Log.e(TAG, "Tidak menerima audio terakhir")
            return false
        }

        return submitAudioChunk(pcm)
    }

    private fun requestGracefulStop() {
        if (!gracefulStopRequested.compareAndSet(false, true)) {
            return
        }

        updateRecordingState(RECORDING_STOPPING)
        updateStatus("MENYELESAIKAN AUDIO TERAKHIR")

        running.set(false)

        val recorder = audioRecord
        val thread = captureThread

        // Tidak ada capture thread yang dapat menyelesaikan audio.
        if (thread == null) {
            try {
                recorder?.stop()
            } catch (e: Exception) {
                Log.w(TAG, "AudioRecord sudah berhenti atau gagal dihentikan", e)
            }

            releaseCaptureResources()
            updateRecordingState(RECORDING_STOPPED)

            beginUploadDrain()
            return
        }

        // Thread tetap akan keluar dan memulai drain meskipun recorder null.
        if (recorder == null) {
            return
        }

        try {
            // Menghentikan read() agar captureLoop menyelesaikan sisa audio.
            recorder.stop()
        } catch (e: Exception) {
            Log.e(TAG, "Gagal menghentikan AudioRecord secara normal", e)

            stopCapture(
                finalStatus = "PENGHENTIAN DARURAT: ${e.message}"
            )
            stopSelf()
        }
    }

    private fun beginUploadDrain() {
        if (!gracefulFinalizationStarted.compareAndSet(false, true)) {
            return
        }

        updateProcessingState(PROCESSING_DRAINING)
        updateStatus("MENUNGGU HASIL TERJEMAHAN")

        // Tidak menerima tugas baru setelah seluruh potongan audio dikirim.
        uploadExecutor.shutdown()

        Thread {
            try {
                while (!uploadExecutor.awaitTermination(
                    1,
                    TimeUnit.SECONDS
                )) {
                    // Menunggu upload aktif dan antrean selesai.
                }

                mainHandler.post {
                    waitForTtsAndFinalize(System.currentTimeMillis())
                }

            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                Log.e(TAG, "Penungguan antrean upload terinterupsi", e)

                mainHandler.post {
                    stopCapture(
                        finalStatus = "PENGHENTIAN DARURAT: ANTREAN TERGANGGU"
                    )
                    stopSelf()
                }
            }
        }.apply {
            name = "LiveTranslatorUploadDrain"
            isDaemon = true
            start()
        }
    }


    private fun waitForTtsAndFinalize(startTime: Long) {
        flushPendingTts()

        val speaking = try {
            textToSpeech?.isSpeaking == true
        } catch (e: Exception) {
            Log.w(TAG, "Tidak dapat memeriksa status TTS", e)
            false
        }

        val hasPending = pendingTtsTexts.isNotEmpty()
        val hasOutstanding = ttsOutstandingCount > 0

        if (
            (hasPending || hasOutstanding || speaking) &&
            System.currentTimeMillis() - startTime >= 120000L
        ) {
            Log.e(
                TAG,
                "Batas tunggu TTS tercapai. Teks tertunda: ${pendingTtsTexts.size}"
            )
            finishGracefulStop()
            return
        }

        if (hasPending || hasOutstanding || speaking) {
            updateStatus(
                "MENUNGGU TTS - ${pendingTtsTexts.size} TERJEMAHAN"
            )

            mainHandler.postDelayed({
                waitForTtsAndFinalize(startTime)
            }, 500L)

            return
        }

        Log.i(TAG, "Semua antrean TTS selesai.")
        finishGracefulStop()
    }

    private fun finishGracefulStop() {
        acceptingUploads.set(false)

        val thread = captureThread
        if (thread != null && thread !== Thread.currentThread()) {
            try {
                thread.join(1000)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
        captureThread = null

        releaseCaptureResources()
        updateRecordingState(RECORDING_STOPPED)

        try {
            stopService(
                Intent(this, FloatingSubtitleService::class.java)
            )
        } catch (e: Exception) {
            Log.w(TAG, "Gagal menutup Floating Subtitle", e)
        }

        getSharedPreferences(PREFS, MODE_PRIVATE)
            .edit()
            .putInt(KEY_LEVEL, 0)
            .apply()

        val pendingAfterStop = PersistentAudioStore.pendingCount(this)

        val pendingSpeech = pendingTtsTexts.size

        if (pendingAfterStop > 0 || pendingSpeech > 0) {
            updateStatus(
                "BERHENTI - AUDIO TERTUNDA: $pendingAfterStop, TTS TERTUNDA: $pendingSpeech"
            )
        } else {
            updateStatus("BERHENTI - SEMUA AUDIO DAN TTS SELESAI")
        }

        if (Build.VERSION.SDK_INT >= 24) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }

        updateRecordingState(RECORDING_STOPPED)
        updateProcessingState(PROCESSING_IDLE)

        gracefulShutdownCompleted.set(true)

        Log.i(TAG, "Graceful shutdown selesai")
        stopSelf()
    }

    private fun stopCapture(
        finalStatus: String = "BERHENTI",
        stopProjection: Boolean = true,
        updateStatus: Boolean = true
    ) {
        updateRecordingState(RECORDING_STOPPING)
        running.set(false)
        acceptingUploads.set(false)

        // Batalkan koneksi HTTP yang sedang mengirim audio.
        synchronized(connectionLock) {
            try {
                activeConnection?.disconnect()
            } catch (e: Exception) {
                Log.w(TAG, "Gagal membatalkan koneksi HTTP", e)
            }
        }

        // Audio permanen tidak dihapus.
        // Hanya tugas RAM yang dibatalkan; file tetap tersedia
        // untuk diproses pada sesi berikutnya.
        uploadExecutor.queue.clear()

        // Hentikan suara terjemahan yang sedang berjalan.
        try {
            textToSpeech?.stop()
        } catch (e: Exception) {
            Log.w(TAG, "Gagal menghentikan TTS", e)
        }

        // Hilangkan jendela Floating Subtitle.
        try {
            stopService(
                Intent(this, FloatingSubtitleService::class.java)
            )
        } catch (e: Exception) {
            Log.w(TAG, "Gagal menghentikan Floating Subtitle", e)
        }

        val recorder = audioRecord

        try {
            recorder?.stop()
        } catch (e: Exception) {
            Log.w(TAG, "AudioRecord stop", e)
        }

        val thread = captureThread
        captureThread = null

        if (thread != null && thread !== Thread.currentThread()) {
            try {
                thread.join(1000)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }

        releaseCaptureResources(stopProjection)
        updateRecordingState(RECORDING_STOPPED)
        updateProcessingState(PROCESSING_IDLE)

        getSharedPreferences(PREFS, MODE_PRIVATE)
            .edit()
            .putInt(KEY_LEVEL, 0)
            .apply()

        if (updateStatus) {
            updateStatus(finalStatus)
        }

        if (Build.VERSION.SDK_INT >= 24) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }

        Log.i(TAG, "Audio capture dihentikan")
    }

    private fun getLanguageName(language: String): String {
        return when (language.lowercase(Locale.ROOT)) {
            "en", "english" -> "Inggris"
            "id", "indonesian" -> "Indonesia"
            "ja", "japanese" -> "Jepang"
            "zh", "chinese" -> "Mandarin"
            "ko", "korean" -> "Korea"
            "es", "spanish" -> "Spanyol"
            "fr", "french" -> "Prancis"
            "de", "german" -> "Jerman"
            "it", "italian" -> "Italia"
            "pt", "portuguese" -> "Portugis"
            "ru", "russian" -> "Rusia"
            "ar", "arabic" -> "Arab"
            "hi", "hindi" -> "Hindi"
            "nl", "dutch" -> "Belanda"
            "tr", "turkish" -> "Turki"
            "vi", "vietnamese" -> "Vietnam"
            "th", "thai" -> "Thailand"
            "ms", "malay" -> "Melayu"
            "pl", "polish" -> "Polandia"
            "sv", "swedish" -> "Swedia"
            "da", "danish" -> "Denmark"
            "fi", "finnish" -> "Finlandia"
            "no", "norwegian" -> "Norwegia"
            "el", "greek" -> "Yunani"
            "he", "hebrew" -> "Ibrani"
            "bn", "bengali" -> "Bengali"
            "fa", "persian" -> "Persia"
            "ta", "tamil" -> "Tamil"
            "te", "telugu" -> "Telugu"
            "ur", "urdu" -> "Urdu"
            "sw", "swahili" -> "Swahili"
            "uk", "ukrainian" -> "Ukraina"
            "ro", "romanian" -> "Rumania"
            "hu", "hungarian" -> "Hungaria"
            "cs", "czech" -> "Ceko"
            "hr", "croatian" -> "Kroasia"
            "sr", "serbian" -> "Serbia"
            "bg", "bulgarian" -> "Bulgaria"
            "ca", "catalan" -> "Katalan"
            "sk", "slovak" -> "Slovakia"
            "sl", "slovenian" -> "Slovenia"
            "mr", "marathi" -> "Marathi"
            else -> language.replaceFirstChar {
                if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString()
            }
        }
    }

    private fun updateStatus(value: String) {
        getSharedPreferences(PREFS, MODE_PRIVATE)
            .edit()
            .putString(KEY_STATUS, value)
            .apply()
    }

    private fun updateRecordingState(value: String) {
        getSharedPreferences(PREFS, MODE_PRIVATE)
            .edit()
            .putString(KEY_RECORDING_STATE, value)
            .apply()
    }

    private fun updateProcessingState(value: String) {
        getSharedPreferences(PREFS, MODE_PRIVATE)
            .edit()
            .putString(KEY_PROCESSING_STATE, value)
            .apply()
    }

    private fun releaseCaptureResources(
        stopProjection: Boolean = true
    ) {
        val recorder = audioRecord
        audioRecord = null

        try {
            recorder?.release()
        } catch (e: Exception) {
            Log.w(TAG, "AudioRecord release", e)
        }

        val oldProjection = projection
        projection = null

        if (stopProjection) {
            try {
                oldProjection?.stop()
            } catch (e: Exception) {
                Log.w(TAG, "MediaProjection stop", e)
            }
        }
    }

    override fun onDestroy() {
        val completed = gracefulShutdownCompleted.get()

        if (!completed) {
            // Penutupan tidak normal tetap memakai jalur darurat.
            stopCapture(
                finalStatus = "LAYANAN DITUTUP",
                updateStatus = running.get()
            )

            try {
                uploadExecutor.shutdownNow()
            } catch (e: Exception) {
                Log.w(TAG, "Executor shutdown", e)
            }
        } else {
            Log.i(TAG, "onDestroy: graceful shutdown sudah selesai")
        }

        mainHandler.removeCallbacksAndMessages(null)

        ttsReady = false

        try {
            if (!completed) {
                textToSpeech?.stop()
            }
            textToSpeech?.shutdown()
        } catch (e: Exception) {
            Log.w(TAG, "TTS shutdown", e)
        }

        textToSpeech = null

        super.onDestroy()
    }
}
