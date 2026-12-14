package com.livetranslator.app

import android.content.Context
import org.json.JSONObject
import org.json.JSONArray
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.FileReader
import java.util.Locale

object PersistentAudioStore {

    private const val AUDIO_DIRECTORY = "audio_pending"
    private const val TRANSCRIPT_FILE = "transcript.jsonl"

    private val lock = Any()
    private var counter = 0

    private fun audioDirectory(context: Context): File {
        return File(context.filesDir, AUDIO_DIRECTORY).apply {
            if (!exists()) mkdirs()
        }
    }

    private fun transcriptFile(context: Context): File {
        return File(context.filesDir, TRANSCRIPT_FILE)
    }

    /**
     * Menyimpan PCM ke file sementara terlebih dahulu.
     * File baru dianggap masuk antrean setelah rename berhasil.
     */
    fun enqueue(context: Context, pcm: ByteArray): File {
        require(pcm.isNotEmpty()) {
            "Data audio kosong"
        }

        synchronized(lock) {
            val directory = audioDirectory(context)

            var destination: File

            do {
                val name = String.format(
                    Locale.US,
                    "%013d_%06d.pcm",
                    System.currentTimeMillis(),
                    counter++
                )

                destination = File(directory, name)

            } while (destination.exists())

            val temporary = File(
                directory,
                destination.name + ".tmp"
            )

            try {
                FileOutputStream(temporary).use { output ->
                    output.write(pcm)
                    output.flush()
                    output.fd.sync()
                }

                if (!temporary.renameTo(destination)) {
                    throw IllegalStateException(
                        "Gagal memasukkan audio ke antrean permanen"
                    )
                }

                return destination

            } catch (e: Exception) {
                temporary.delete()
                throw e
            }
        }
    }

    private fun activeCaptureFile(context: Context): File {
        return File(audioDirectory(context), "active_capture.part")
    }

    private fun newPendingFile(directory: File): File {
        var destination: File

        do {
            val name = String.format(
                Locale.US,
                "%013d_%06d.pcm",
                System.currentTimeMillis(),
                counter++
            )
            destination = File(directory, name)
        } while (destination.exists())

        return destination
    }

    /**
     * Menambahkan hasil pembacaan AudioRecord ke file staging.
     * Data disinkronkan agar tetap tersedia setelah proses mati.
     */
    fun appendCapture(context: Context, pcm: ByteArray) {
        require(pcm.isNotEmpty()) {
            "Data capture kosong"
        }

        synchronized(lock) {
            val file = activeCaptureFile(context)

            FileOutputStream(file, true).use { output ->
                output.write(pcm)
                output.flush()
                output.fd.sync()
            }
        }
    }

    /**
     * Mengubah staging menjadi file antrean PCM secara atomik.
     * Staging tidak dihapus jika rename gagal.
     */
    fun finalizeCapture(context: Context): File? {
        synchronized(lock) {
            val directory = audioDirectory(context)
            val staging = activeCaptureFile(context)

            if (!staging.exists() || staging.length() == 0L) {
                return null
            }

            val destination = newPendingFile(directory)

            if (!staging.renameTo(destination)) {
                throw IllegalStateException(
                    "Gagal memfinalisasi audio staging"
                )
            }

            return destination
        }
    }

    /**
     * Memulihkan staging yang tertinggal akibat proses terhenti.
     * Audio tidak dibuang meskipun durasinya belum mencapai 2 detik.
     */
    fun recoverInterruptedCapture(context: Context): File? {
        synchronized(lock) {
            val directory = audioDirectory(context)
            val staging = activeCaptureFile(context)

            if (!staging.exists()) {
                return null
            }

            if (staging.length() == 0L) {
                staging.delete()
                return null
            }

            val destination = newPendingFile(directory)

            if (!staging.renameTo(destination)) {
                throw IllegalStateException(
                    "Gagal memulihkan audio staging"
                )
            }

            return destination
        }
    }

    /**
     * Hanya digunakan untuk membuang potongan yang terbukti senyap.
     */
    fun discardCapture(context: Context): Boolean {
        synchronized(lock) {
            val staging = activeCaptureFile(context)
            return !staging.exists() || staging.delete()
        }
    }

    /**
     * Menghapus file sementara dari penulisan yang terputus.
     * File PCM permanen dan transkrip tidak disentuh.
     */
    fun cleanupOrphanedTempFiles(context: Context): Int {
        synchronized(lock) {
            val directory = audioDirectory(context)
            var removed = 0

            directory.listFiles()?.forEach { file ->
                if (
                    file.isFile &&
                    file.name.endsWith(".pcm.tmp")
                ) {
                    if (file.delete()) {
                        removed++
                    }
                }
            }

            return removed
        }
    }

    fun pendingFiles(context: Context): List<File> {
        return synchronized(lock) {
            audioDirectory(context)
                .listFiles()
                ?.filter {
                    it.isFile && it.name.endsWith(".pcm")
                }
                ?.sortedBy { it.name }
                ?: emptyList()
        }
    }

    fun pendingCount(context: Context): Int {
        return pendingFiles(context).size
    }

    fun readAudio(file: File): ByteArray {
        return file.readBytes()
    }

    /**
     * Mengarsipkan audio yang tidak menghasilkan transkripsi.
     * File tetap disimpan, tetapi tidak menghalangi antrean.
     */
    fun archiveAudio(file: File, reason: String): File {
        synchronized(lock) {
            val archiveDir = File(file.parentFile, "audio_review")
            if (!archiveDir.exists() && !archiveDir.mkdirs()) {
                throw IllegalStateException("Gagal membuat arsip audio")
            }

            val destination = File(
                archiveDir,
                file.nameWithoutExtension + "_" +
                    reason + ".pcm"
            )

            if (!file.renameTo(destination)) {
                throw IllegalStateException(
                    "Gagal mengarsipkan audio: ${file.name}"
                )
            }
            return destination
        }
    }

    fun deleteAudio(file: File): Boolean {
        synchronized(lock) {
            return !file.exists() || file.delete()
        }
    }

    /**
     * Menyimpan hasil berdasarkan ID audio.
     * ID yang sama tidak akan ditambahkan dua kali.
     */
    fun appendTranscript(
        context: Context,
        chunkId: String,
        original: String,
        translated: String,
        language: String
    ) {
        synchronized(lock) {
            val file = transcriptFile(context)

            if (file.exists()) {
                BufferedReader(FileReader(file)).use { reader ->
                    while (true) {
                        val line = reader.readLine() ?: break

                        try {
                            val existing = JSONObject(line)

                            if (existing.optString("chunk_id") == chunkId) {
                                return
                            }
                        } catch (_: Exception) {
                            // Baris rusak tidak menghentikan pembacaan.
                        }
                    }
                }
            }

            val record = JSONObject().apply {
                put("chunk_id", chunkId)
                put("timestamp", System.currentTimeMillis())
                put("original", original)
                put("translated", translated)
                put("language", language)
            }

            FileOutputStream(file, true).use { output ->
                output.write(
                    (record.toString() + "\n").toByteArray(Charsets.UTF_8)
                )
                output.flush()
                output.fd.sync()
            }
        }
    }

    fun readTranscript(context: Context): List<JSONObject> {
        synchronized(lock) {
            val file = transcriptFile(context)

            if (!file.exists()) {
                return emptyList()
            }

            val result = mutableListOf<JSONObject>()

            BufferedReader(FileReader(file)).use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break

                    try {
                        val record = JSONObject(line)

                        if (record.optString("translated").isNotBlank()) {
                            result.add(record)
                        }
                    } catch (_: Exception) {
                        // Lewati baris rusak.
                    }
                }
            }

            return result
        }
    }


    /**
     * Mengambil konteks percakapan dari transkrip sebelumnya.
     * Hanya teks asli dan bahasa yang tersedia yang digunakan.
     */
    fun recentTranscriptContext(
        context: Context,
        maxRecords: Int = 4,
        maxChars: Int = 1000
    ): String {
        if (maxRecords <= 0 || maxChars <= 0) return ""

        synchronized(lock) {
            val records = readTranscript(context)
                .filter {
                    it.optString("original").isNotBlank() &&
                    it.optString("language").isNotBlank()
                }
                .takeLast(maxRecords)

            val selected = mutableListOf<JSONObject>()
            var remaining = maxChars

            for (record in records.asReversed()) {
                if (remaining <= 0) break

                val original = record.optString("original").trim()
                val language = record.optString("language").trim()

                if (original.isBlank() || language.isBlank()) continue

                val text = original.take(remaining)
                if (text.isBlank()) continue

                selected.add(JSONObject().apply {
                    put("language", language)
                    put("original", text)
                })

                remaining -= text.length
            }

            if (selected.isEmpty()) return ""

            val result = JSONArray()
            selected.asReversed().forEach { result.put(it) }

            return result.toString()
        }
    }

    fun clearTranscript(context: Context): Boolean {
        synchronized(lock) {
            return !transcriptFile(context).exists() ||
                transcriptFile(context).delete()
        }
    }
}
