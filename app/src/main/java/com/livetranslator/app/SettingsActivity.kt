package com.livetranslator.app

import android.app.Activity
import android.os.Bundle
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class SettingsActivity : Activity() {

    private val bg = Color.rgb(245, 248, 253)
    private val cardBg = Color.WHITE
    private val blue = Color.rgb(30, 105, 230)
    private val dark = Color.rgb(30, 45, 65)
    private val muted = Color.rgb(110, 125, 145)
    private val green = Color.rgb(30, 145, 105)

    private lateinit var urlInput: EditText
    private lateinit var tokenInput: EditText
    private lateinit var statusText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.statusBarColor = bg
        window.navigationBarColor = bg

        if (android.os.Build.VERSION.SDK_INT >= 23) {
            window.decorView.systemUiVisibility =
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or
                View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        }

        val scroll = ScrollView(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(25), dp(20), dp(25))
            setBackgroundColor(bg)
        }

        root.addView(text("PENGATURAN KONEKSI", 23f, dark, true))
        root.addView(space(9))

        root.addView(text(
            "Hubungkan LIVE TRANSLATOR dengan Cloudflare Workers AI.",
            14f,
            muted,
            false
        ))

        root.addView(space(24))

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(19), dp(20), dp(19), dp(20))
            background = rounded(cardBg, 19)
            elevation = dp(2).toFloat()
        }

        card.addView(text("ALAMAT WORKER", 13f, dark, true))
        card.addView(space(9))

        urlInput = EditText(this).apply {
            hint = "https://nama-worker.nama-akun.workers.dev"
            textSize = 13f
            setSingleLine(true)
            setTextColor(dark)
            setHintTextColor(muted)
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_VARIATION_URI
            setPadding(dp(13), dp(13), dp(13), dp(13))
            background = rounded(Color.rgb(246, 249, 253), 11)
        }

        card.addView(
            urlInput,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(52)
            )
        )

        card.addView(space(21))

        card.addView(text("TOKEN APLIKASI", 13f, dark, true))
        card.addView(space(9))

        tokenInput = EditText(this).apply {
            hint = "Masukkan APP_TOKEN"
            textSize = 13f
            setSingleLine(true)
            setTextColor(dark)
            setHintTextColor(muted)
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_VARIATION_PASSWORD
            setPadding(dp(13), dp(13), dp(13), dp(13))
            background = rounded(Color.rgb(246, 249, 253), 11)
        }

        card.addView(
            tokenInput,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(52)
            )
        )

        card.addView(space(11))

        card.addView(text(
            "Token disimpan terenkripsi menggunakan Android Keystore. Kosongkan kolom token untuk mempertahankan token yang sudah tersimpan.",
            12f,
            muted,
            false
        ))

        card.addView(space(20))

        statusText = text(
            if (AppConfigStore.hasToken(this))
                "TOKEN SUDAH TERSIMPAN"
            else
                "TOKEN BELUM DIATUR",
            13f,
            if (AppConfigStore.hasToken(this)) green else Color.rgb(205, 125, 30),
            true
        )

        card.addView(statusText)
        root.addView(card)
        root.addView(space(20))

        val saveButton = Button(this).apply {
            text = "SIMPAN PENGATURAN"
            textSize = 13f
            isAllCaps = false
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            background = rounded(blue, 15)
            stateListAnimator = null
            setOnClickListener { saveSettings() }
        }

        root.addView(
            saveButton,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(54)
            )
        )

        root.addView(space(11))

        val backButton = Button(this).apply {
            text = "KEMBALI"
            textSize = 13f
            isAllCaps = false
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(dark)
            background = rounded(Color.rgb(230, 236, 245), 15)
            stateListAnimator = null
            setOnClickListener { finish() }
        }

        root.addView(
            backButton,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(50)
            )
        )

        root.addView(space(20))

        val footer = text(
            "LIVE TRANSLATOR",
            11f,
            muted,
            true
        )

        footer.gravity = android.view.Gravity.CENTER
        root.addView(footer)

        urlInput.setText(AppConfigStore.getWorkerUrl(this))

        scroll.addView(root)
        setContentView(scroll)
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
            statusText.setTextColor(green)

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

            if (bold) {
                typeface = Typeface.DEFAULT_BOLD
            }
        }
    }

    private fun space(height: Int): View {
        return View(this).apply {
            layoutParams = LinearLayout.LayoutParams(1, dp(height))
        }
    }

    private fun rounded(
        color: Int,
        radius: Int
    ): GradientDrawable {
        return GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radius).toFloat()
        }
    }

    private fun dp(value: Int): Int {
        return (value * resources.displayMetrics.density).toInt()
    }
}
