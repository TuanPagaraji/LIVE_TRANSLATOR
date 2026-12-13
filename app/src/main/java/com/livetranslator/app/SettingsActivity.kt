package com.livetranslator.app

import android.app.Activity
import android.os.Bundle
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

class SettingsActivity : Activity() {

    private val bg = Color.rgb(8, 18, 35)
    private val cardBg = Color.rgb(18, 34, 57)
    private val blue = Color.rgb(35, 145, 255)
    private val white = Color.WHITE
    private val muted = Color.rgb(165, 184, 207)

    private lateinit var urlInput: EditText
    private lateinit var tokenInput: EditText
    private lateinit var statusText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.statusBarColor = bg
        window.navigationBarColor = bg

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(28), dp(22), dp(24))
            setBackgroundColor(bg)
        }

        root.addView(text("PENGATURAN KONEKSI", 22f, white, true))
        root.addView(space(8))
        root.addView(text(
            "Hubungkan LIVE TRANSLATOR dengan Cloudflare Workers AI.",
            14f, muted, false
        ))
        root.addView(space(25))

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(18))
            background = rounded(cardBg, 18)
        }

        card.addView(text("ALAMAT WORKER", 13f, white, true))
        card.addView(space(8))

        urlInput = EditText(this).apply {
            hint = "https://nama-worker.nama-akun.workers.dev"
            textSize = 13f
            setSingleLine(true)
            setTextColor(white)
            setHintTextColor(muted)
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_VARIATION_URI
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = rounded(Color.rgb(30, 48, 72), 10)
        }

        card.addView(urlInput)
        card.addView(space(20))

        card.addView(text("TOKEN APLIKASI", 13f, white, true))
        card.addView(space(8))

        tokenInput = EditText(this).apply {
            hint = "Masukkan APP_TOKEN"
            textSize = 13f
            setSingleLine(true)
            setTextColor(white)
            setHintTextColor(muted)
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_VARIATION_PASSWORD
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = rounded(Color.rgb(30, 48, 72), 10)
        }

        card.addView(tokenInput)
        card.addView(space(9))

        card.addView(text(
            "Token disimpan terenkripsi menggunakan Android Keystore. " +
                "Kosongkan kolom token untuk mempertahankan token yang sudah tersimpan.",
            12f, muted, false
        ))

        card.addView(space(18))

        statusText = text(
            if (AppConfigStore.hasToken(this))
                "TOKEN SUDAH TERSIMPAN"
            else
                "TOKEN BELUM DIATUR",
            13f,
            if (AppConfigStore.hasToken(this)) Color.GREEN else Color.YELLOW,
            true
        )

        card.addView(statusText)
        root.addView(card)
        root.addView(space(20))

        val saveButton = Button(this).apply {
            text = "SIMPAN PENGATURAN"
            isAllCaps = false
            setTextColor(white)
            background = rounded(blue, 14)
            setOnClickListener { saveSettings() }
        }

        root.addView(
            saveButton,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(54)
            )
        )

        root.addView(space(12))

        val backButton = Button(this).apply {
            text = "KEMBALI"
            isAllCaps = false
            setTextColor(white)
            background = rounded(Color.rgb(65, 80, 100), 14)
            setOnClickListener { finish() }
        }

        root.addView(
            backButton,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(50)
            )
        )

        urlInput.setText(AppConfigStore.getWorkerUrl(this))

        setContentView(root)
    }

    private fun saveSettings() {
        val url = urlInput.text.toString().trim()
        val token = tokenInput.text.toString().trim()

        if (!url.startsWith("https://")) {
            Toast.makeText(
                this,
                "Alamat Worker harus menggunakan HTTPS.",
                Toast.LENGTH_LONG
            ).show()
            return
        }

        if (token.isBlank() && !AppConfigStore.hasToken(this)) {
            Toast.makeText(
                this,
                "Masukkan token aplikasi terlebih dahulu.",
                Toast.LENGTH_LONG
            ).show()
            return
        }

        try {
            AppConfigStore.save(this, url, token)
            tokenInput.text.clear()

            statusText.text = "PENGATURAN TERSIMPAN"
            statusText.setTextColor(Color.GREEN)

            Toast.makeText(
                this,
                "Pengaturan berhasil disimpan.",
                Toast.LENGTH_LONG
            ).show()

        } catch (e: Exception) {
            Toast.makeText(
                this,
                "Gagal menyimpan: ${e.message}",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun text(
        value: String,
        size: Float,
        color: Int,
        bold: Boolean
    ): TextView {
        return TextView(this).apply {
            text = value
            textSize = size
            setTextColor(color)
            if (bold) typeface = Typeface.DEFAULT_BOLD
        }
    }

    private fun space(height: Int) =
        android.view.View(this).apply {
            layoutParams = LinearLayout.LayoutParams(1, dp(height))
        }

    private fun rounded(color: Int, radius: Int) =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radius).toFloat()
        }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}
