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
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import kotlin.math.sqrt
import java.util.concurrent.atomic.AtomicBoolean

class AudioCaptureService : Service() {

    companion object {
        const val ACTION_START = "com.livetranslator.START_CAPTURE"
        const val ACTION_STOP = "com.livetranslator.STOP_CAPTURE"

        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_DATA = "projection_data"

        const val PREFS = "live_translator_audio"
        const val KEY_STATUS = "status"
        const val KEY_LEVEL = "level"

        private const val CHANNEL_ID = "live_translator_capture"
        private const val NOTIFICATION_ID = 1001
        private const val TAG = "LiveTranslatorAudio"
    }

    private var projection: MediaProjection? = null
    private var audioRecord: AudioRecord? = null
    private var captureThread: Thread? = null

    private val running = AtomicBoolean(false)
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int
    ): Int {

        when (intent?.action) {

            ACTION_START -> {
                if (running.get()) {
                    updateStatus("AUDIO SUDAH BERJALAN")
                    return START_NOT_STICKY
                }

                try {
                    startForegroundNotification()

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

                    if (data == null || resultCode != Activity.RESULT_OK) {
                        throw IllegalStateException(
                            "Data izin MediaProjection tidak valid"
                        )
                    }

                    startCapture(resultCode, data)

                } catch (e: Exception) {
                    Log.e(TAG, "Gagal memulai layanan", e)
                    updateStatus("GAGAL: ${e.message}")
                    stopCapture(updateStatus = false)
                    stopSelf()
                }
            }

            ACTION_STOP -> {
                stopCapture()
                stopSelf()
            }

            else -> {
                stopSelf()
            }
        }

        return START_NOT_STICKY
    }

    private fun startForegroundNotification() {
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
            .setContentText("Audio capture sedang berjalan")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(
                NOTIFICATION_ID,
                notification
            )
        }
    }

    private fun startCapture(
        resultCode: Int,
        data: Intent
    ) {
        try {
            val manager = getSystemService(
                MEDIA_PROJECTION_SERVICE
            ) as MediaProjectionManager

            val mediaProjection = manager.getMediaProjection(
                resultCode,
                data
            ) ?: throw IllegalStateException(
                "MediaProjection tidak tersedia"
            )

            projection = mediaProjection

            mediaProjection.registerCallback(
                object : MediaProjection.Callback() {
                    override fun onStop() {
                        Log.i(TAG, "MediaProjection dihentikan")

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

            val sampleRate = 16000

            val format = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(sampleRate)
                .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                .build()

            val minBuffer = AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_STEREO,
                AudioFormat.ENCODING_PCM_16BIT
            )

            if (minBuffer <= 0) {
                throw IllegalStateException(
                    "Format audio tidak didukung: $minBuffer"
                )
            }

            val bufferSize = minBuffer * 2

            val recorder = AudioRecord.Builder()
                .setAudioFormat(format)
                .setBufferSizeInBytes(bufferSize)
                .setAudioPlaybackCaptureConfig(config)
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

            running.set(true)

            updateStatus("MENANGKAP AUDIO")

            captureThread = Thread {
                captureLoop(bufferSize / 2)
            }.apply {
                name = "LiveTranslatorCapture"
                start()
            }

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
        val buffer = ShortArray(bufferSamples)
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
                    var sum = 0.0

                    for (i in 0 until count) {
                        val value = buffer[i].toDouble()
                        sum += value * value
                    }

                    val rms = sqrt(sum / count)

                    val level = (
                        rms / 32768.0 * 100.0
                    ).toInt().coerceIn(0, 100)

                    getSharedPreferences(
                        PREFS,
                        MODE_PRIVATE
                    ).edit()
                        .putInt(KEY_LEVEL, level)
                        .apply()

                } else if (count < 0) {
                    errorMessage = "KESALAHAN AUDIO: $count"
                    break
                }

            } catch (e: Exception) {
                Log.e(TAG, "Audio read error", e)
                errorMessage = "KESALAHAN AUDIO: ${e.message}"
                break
            }
        }

        if (running.get()) {
            mainHandler.post {
                if (running.get()) {
                    stopCapture(
                        finalStatus = errorMessage
                            ?: "CAPTURE TERHENTI"
                    )

                    stopSelf()
                }
            }
        }
    }

    private fun stopCapture(
        finalStatus: String = "BERHENTI",
        stopProjection: Boolean = true,
        updateStatus: Boolean = true
    ) {
        running.set(false)

        val recorder = audioRecord
        audioRecord = null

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

    private fun updateStatus(value: String) {
        getSharedPreferences(PREFS, MODE_PRIVATE)
            .edit()
            .putString(KEY_STATUS, value)
            .apply()
    }

    override fun onDestroy() {
        stopCapture(
            finalStatus = "LAYANAN DITUTUP"
        )

        mainHandler.removeCallbacksAndMessages(null)

        super.onDestroy()
    }
}
