package com.livetranslator.app

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.ActivityNotFoundException
import android.content.Context
import android.widget.Toast

class TranscriptActivity : Activity() {

    private val backgroundColor = Color.rgb(8, 18, 35)
    private val cardColor = Color.rgb(18, 34, 57)
    private val blue = Color.rgb(35, 145, 255)
    private val white = Color.WHITE
    private val muted = Color.rgb(165, 184, 207)

    private lateinit var content: LinearLayout
    private lateinit var summary: TextView
    private lateinit var repairButton: Button

    private val refreshHandler = Handler(Looper.getMainLooper())
    private var lastRecordCount = -1
    private var lastPendingCount = -1
    private var lastProcessingState = ""

    private val refreshTask = object : Runnable {
        override fun run() {
            if (!isFinishing && !isDestroyed) {
                loadTranscript()
                refreshHandler.postDelayed(this, 1000L)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.statusBarColor = backgroundColor
        window.navigationBarColor = backgroundColor

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(backgroundColor)
            setPadding(dp(18), dp(20), dp(18), dp(15))
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val title = TextView(this).apply {
            text = "HASIL TERJEMAHAN"
            textSize = 20f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(white)
        }

        header.addView(
            title,
            LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f
            )
        )

        val closeButton = button("KEMBALI", Color.rgb(65, 85, 110))
        closeButton.setOnClickListener { finish() }

        header.addView(closeButton)
        root.addView(header)

        root.addView(space(12))

        summary = TextView(this).apply {
            textSize = 13f
            setTextColor(muted)
        }

        root.addView(summary)
        root.addView(space(12))

        val scroll = ScrollView(this)

        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        scroll.addView(content)

        root.addView(
            scroll,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        )

        root.addView(space(12))

        repairButton = button(
            "MENUNGGU SEMUA TERJEMAHAN...",
            Color.rgb(45, 105, 145)
        )

        repairButton.setOnClickListener {
            repairTranslationWithChatGPT()
        }

        root.addView(
            repairButton,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(50)
            )
        )

        root.addView(space(8))

        val clearButton = button("BERSIHKAN HASIL TERJEMAHAN", Color.rgb(190, 55, 55))
        clearButton.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("Bersihkan hasil terjemahan?")
                .setMessage(
                    "Semua riwayat terjemahan akan dihapus. " +
                    "Audio asli, arsip audio, dan antrean audio tertunda tetap aman."
                )
                .setNegativeButton("BATAL", null)
                .setPositiveButton("BERSIHKAN") { _, _ ->
                    val cleared = PersistentAudioStore.clearTranscript(this)
                    lastRecordCount = -1
                    loadTranscript()

                    Toast.makeText(
                        this,
                        if (cleared) "Riwayat terjemahan dibersihkan."
                        else "Gagal membersihkan riwayat.",
                        Toast.LENGTH_LONG
                    ).show()
                }
                .show()
        }

        root.addView(
            clearButton,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(50)
            )
        )

        root.addView(space(8))

        val copyButton = button("SALIN SEMUA TERJEMAHAN", blue)
        copyButton.setOnClickListener {
            copyTranscript()
        }

        root.addView(
            copyButton,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(50)
            )
        )

        setContentView(root)
        loadTranscript()
    }

    override fun onResume() {
        super.onResume()
        refreshHandler.removeCallbacks(refreshTask)
        refreshHandler.post(refreshTask)
    }

    override fun onPause() {
        refreshHandler.removeCallbacks(refreshTask)
        super.onPause()
    }

    private fun loadTranscript() {
        val records = PersistentAudioStore.readTranscript(this)
        val pending = PersistentAudioStore.pendingCount(this)

        val prefs = getSharedPreferences(
            AudioCaptureService.PREFS,
            MODE_PRIVATE
        )

        val processingState = prefs.getString(
            AudioCaptureService.KEY_PROCESSING_STATE,
            AudioCaptureService.PROCESSING_IDLE
        ) ?: AudioCaptureService.PROCESSING_IDLE

        val hasTranslation = records.any {
            it.optString("translated", "").isNotBlank()
        }

        val canRepair =
            processingState == AudioCaptureService.PROCESSING_IDLE &&
            pending == 0 &&
            hasTranslation

        repairButton.isEnabled = canRepair
        repairButton.text = if (canRepair) {
            "📝 PERBAIKI TERJEMAHAN DENGAN CHATGPT"
        } else {
            "MENUNGGU SEMUA TERJEMAHAN..."
        }
        repairButton.alpha = if (canRepair) 1f else 0.55f

        // Bangun ulang tampilan hanya jika ada perubahan.
        if (
            records.size == lastRecordCount &&
            pending == lastPendingCount &&
            processingState == lastProcessingState
        ) {
            return
        }

        lastRecordCount = records.size
        lastPendingCount = pending
        lastProcessingState = processingState
        content.removeAllViews()

        summary.text = buildString {
            append("${records.size} potongan terjemahan tersimpan")

            if (pending > 0) {
                append("\n$pending potongan audio masih menunggu diproses.")
            }

            if (processingState != AudioCaptureService.PROCESSING_IDLE) {
                append("\nPemrosesan audio belum selesai.")
            }
        }

        if (records.isEmpty()) {
            val empty = TextView(this).apply {
                text = "Belum ada hasil terjemahan.\n\nMulai menangkap audio video untuk mengisi halaman ini."
                textSize = 15f
                setTextColor(muted)
                gravity = Gravity.CENTER
                setPadding(dp(20), dp(50), dp(20), dp(50))
            }

            content.addView(empty)
            return
        }

        records.forEachIndexed { index, record ->

            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(15), dp(16), dp(15))
                background = rounded(cardColor, 16)
            }

            val number = TextView(this).apply {
                text = "BAGIAN ${index + 1}"
                textSize = 11f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(blue)
            }

            card.addView(number)
            card.addView(space(8))

            val language = record.optString("language", "")

            if (language.isNotBlank() && language != "unknown") {
                val languageText = TextView(this).apply {
                    text = "Bahasa sumber: $language"
                    textSize = 12f
                    setTextColor(muted)
                }

                card.addView(languageText)
                card.addView(space(7))
            }

            val original = record.optString("original", "")

            if (original.isNotBlank()) {
                val originalTitle = TextView(this).apply {
                    text = "TEKS ASLI"
                    textSize = 11f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(muted)
                }

                card.addView(originalTitle)
                card.addView(space(4))

                val originalText = TextView(this).apply {
                    text = original
                    textSize = 14f
                    setTextColor(muted)
                }

                card.addView(originalText)
                card.addView(space(12))
            }

            val translatedTitle = TextView(this).apply {
                text = "TERJEMAHAN INDONESIA"
                textSize = 11f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(blue)
            }

            card.addView(translatedTitle)
            card.addView(space(5))

            val translatedText = TextView(this).apply {
                text = record.optString("translated", "")
                textSize = 16f
                setTextColor(white)
            }

            card.addView(translatedText)

            content.addView(card)
            content.addView(space(10))
        }
    }

    private fun repairTranslationWithChatGPT() {
        val prefs = getSharedPreferences(
            AudioCaptureService.PREFS,
            MODE_PRIVATE
        )

        val processingState = prefs.getString(
            AudioCaptureService.KEY_PROCESSING_STATE,
            AudioCaptureService.PROCESSING_IDLE
        ) ?: AudioCaptureService.PROCESSING_IDLE

        if (
            processingState != AudioCaptureService.PROCESSING_IDLE ||
            PersistentAudioStore.pendingCount(this) > 0
        ) {
            Toast.makeText(
                this,
                "Tunggu sampai seluruh pemrosesan audio selesai.",
                Toast.LENGTH_LONG
            ).show()
            return
        }

        val records = PersistentAudioStore.readTranscript(this)

        val translations = records.mapNotNull { record ->
            record.optString("translated", "")
                .trim()
                .takeIf { it.isNotBlank() }
        }

        if (translations.isEmpty()) {
            Toast.makeText(
                this,
                "Belum ada hasil terjemahan untuk diperbaiki.",
                Toast.LENGTH_SHORT
            ).show()
            return
        }

        val prompt = buildString {
            append(
                "Tolong perbaiki dan susun seluruh hasil terjemahan berikut " +
                "menjadi bahasa Indonesia yang alami, runtut, dan mudah dipahami.\n\n"
            )

            append("Ketentuan:\n")
            append("- Pertahankan makna dan maksud pembicara.\n")
            append("- Perbaiki tata bahasa, ejaan, tanda baca, dan susunan kalimat.\n")
            append("- Gabungkan potongan terjemahan menjadi paragraf yang saling berhubungan jika konteks memungkinkan.\n")
            append("- Jangan menambahkan informasi yang tidak ada dalam teks.\n")
            append("- Jika ada bagian ambigu atau tidak jelas, tandai dan jangan menebak.\n")
            append("- Keluarkan hasil akhir saja, tanpa penjelasan tambahan.\n\n")
            append("HASIL TERJEMAHAN:\n\n")

            translations.forEachIndexed { index, text ->
                append("[Bagian ${index + 1}]\n")
                append(text)
                append("\n\n")
            }
        }

        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, prompt)
            setPackage("com.openai.chatgpt")
        }

        try {
            startActivity(sendIntent)
        } catch (_: ActivityNotFoundException) {
            val chooserIntent = Intent.createChooser(
                Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, prompt)
                },
                "Kirim terjemahan ke ChatGPT"
            )

            try {
                startActivity(chooserIntent)
            } catch (e: Exception) {
                Toast.makeText(
                    this,
                    "Tidak dapat membuka aplikasi untuk mengirim teks.",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun copyTranscript() {
        val records = PersistentAudioStore.readTranscript(this)

        if (records.isEmpty()) {
            Toast.makeText(
                this,
                "Belum ada terjemahan untuk disalin",
                Toast.LENGTH_SHORT
            ).show()
            return
        }

        val text = records.mapIndexed { index, record ->
            buildString {
                append("BAGIAN ${index + 1}\n")

                val original = record.optString("original", "")
                if (original.isNotBlank()) {
                    append("Asli: $original\n")
                }

                append("Terjemahan: ")
                append(record.optString("translated", ""))
            }
        }.joinToString("\n\n")

        val clipboard = getSystemService(
            Context.CLIPBOARD_SERVICE
        ) as ClipboardManager

        clipboard.setPrimaryClip(
            ClipData.newPlainText("Hasil Terjemahan", text)
        )

        Toast.makeText(
            this,
            "Semua terjemahan berhasil disalin",
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun button(textValue: String, color: Int): Button {
        return Button(this).apply {
            text = textValue
            textSize = 12f
            isAllCaps = false
            setTextColor(white)
            background = rounded(color, 13)
        }
    }

    private fun space(height: Int): android.view.View {
        return android.view.View(this).apply {
            layoutParams = LinearLayout.LayoutParams(1, dp(height))
        }
    }

    private fun rounded(color: Int, radius: Int): GradientDrawable {
        return GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radius).toFloat()
        }
    }

    private fun dp(value: Int): Int {
        return (value * resources.displayMetrics.density).toInt()
    }
}
