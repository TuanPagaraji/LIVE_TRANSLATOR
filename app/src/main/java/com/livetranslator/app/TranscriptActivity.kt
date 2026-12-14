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

    private val refreshHandler = Handler(Looper.getMainLooper())
    private var lastRecordCount = -1
    private var lastPendingCount = -1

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

        // Bangun ulang tampilan hanya jika ada perubahan.
        if (
            records.size == lastRecordCount &&
            pending == lastPendingCount
        ) {
            return
        }

        lastRecordCount = records.size
        lastPendingCount = pending
        content.removeAllViews()

        summary.text = buildString {
            append("${records.size} potongan terjemahan tersimpan")

            if (pending > 0) {
                append("\n$pending potongan audio masih menunggu diproses.")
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
