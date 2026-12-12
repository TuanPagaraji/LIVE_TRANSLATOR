package com.livetranslator.app

import android.app.Activity
import android.os.Bundle
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class MainActivity : Activity() {

    private val bg = Color.rgb(8, 18, 35)
    private val cardBg = Color.rgb(18, 34, 57)
    private val blue = Color.rgb(35, 145, 255)
    private val orange = Color.rgb(255, 157, 36)
    private val white = Color.WHITE
    private val muted = Color.rgb(165, 184, 207)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.statusBarColor = bg
        window.navigationBarColor = bg

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
        }

        val scroll = ScrollView(this)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(28), dp(22), dp(24))
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val logo = TextView(this).apply {
            text = "A 文"
            textSize = 23f
            gravity = Gravity.CENTER
            setTextColor(white)
            typeface = Typeface.DEFAULT_BOLD
            background = rounded(blue, 18)
        }

        header.addView(logo, LinearLayout.LayoutParams(dp(58), dp(58)))

        val brand = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(13), 0, 0, 0)
        }

        brand.addView(label("LIVE TRANSLATOR", 19f, white, true))
        brand.addView(label("GLOBAL TALK", 11f, muted, true))

        header.addView(brand)
        content.addView(header)

        content.addView(space(34))
        content.addView(label("PENERJEMAH VIDEO", 12f, blue, true))
        content.addView(space(7))
        content.addView(label("Pahami dunia", 30f, white, true))
        content.addView(label("tanpa batas bahasa.", 30f, white, true))
        content.addView(space(12))
        content.addView(label(
            "Dengarkan, terjemahkan, dan pahami percakapan dari berbagai bahasa.",
            14f, muted, false
        ))

        content.addView(space(28))

        val statusCard = card()

        statusCard.addView(label("STATUS MESIN PENERJEMAH", 12f, muted, true))
        statusCard.addView(space(13))
        statusCard.addView(label("SEDANG DIPERSIAPKAN", 20f, orange, true))
        statusCard.addView(space(8))
        statusCard.addView(label(
            "Fitur penerjemahan audio sedang dalam tahap pengembangan.",
            13f, muted, false
        ))

        content.addView(statusCard)

        content.addView(space(27))
        content.addView(label("FITUR UTAMA", 15f, white, true))
        content.addView(space(13))

        content.addView(feature(
            "01",
            "Audio Capture",
            "Menangkap suara video dari aplikasi yang mendukung."
        ))

        content.addView(space(10))

        content.addView(feature(
            "02",
            "Floating Subtitle",
            "Menampilkan terjemahan langsung di atas video."
        ))

        content.addView(space(10))

        content.addView(feature(
            "03",
            "Voice Translation",
            "Membacakan hasil terjemahan dalam bahasa Indonesia."
        ))

        content.addView(space(28))

        val note = label(
            "LIVE TRANSLATOR  •  GLOBAL TALK\nDibuat untuk membantu memahami dunia.",
            12f, muted, false
        )
        note.gravity = Gravity.CENTER
        content.addView(note)

        scroll.addView(content)
        root.addView(scroll)

        setContentView(root)
    }

    private fun feature(
        number: String,
        title: String,
        description: String
    ): View {
        val box = card()

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val badge = TextView(this).apply {
            text = number
            textSize = 15f
            gravity = Gravity.CENTER
            setTextColor(white)
            typeface = Typeface.DEFAULT_BOLD
            background = rounded(Color.rgb(30, 75, 125), 13)
        }

        row.addView(badge, LinearLayout.LayoutParams(dp(43), dp(43)))

        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(13), 0, 0, 0)
        }

        texts.addView(label(title, 16f, white, true))
        texts.addView(space(5))
        texts.addView(label(description, 12f, muted, false))

        row.addView(texts, LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
        ))

        box.addView(row)
        return box
    }

    private fun card(): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(18))
            background = rounded(cardBg, 20)
        }
    }

    private fun label(
        textValue: String,
        size: Float,
        color: Int,
        bold: Boolean
    ): TextView {
        return TextView(this).apply {
            text = textValue
            textSize = size
            setTextColor(color)
            if (bold) typeface = Typeface.DEFAULT_BOLD
        }
    }

    private fun space(height: Int): View {
        return View(this).apply {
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
