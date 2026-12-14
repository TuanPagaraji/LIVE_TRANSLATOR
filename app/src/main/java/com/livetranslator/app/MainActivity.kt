package com.livetranslator.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Build
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.provider.Settings
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Button
import android.os.Handler
import android.os.Looper

class MainActivity : Activity() {

    private val bg = Color.rgb(8, 18, 35)
    private val cardBg = Color.rgb(18, 34, 57)
    private val blue = Color.rgb(35, 145, 255)
    private val orange = Color.rgb(255, 157, 36)
    private val white = Color.WHITE
    private val muted = Color.rgb(165, 184, 207)

    private lateinit var statusText: TextView
    private lateinit var detectedLanguageText: TextView
    private lateinit var levelText: TextView
    private lateinit var overlayStatusText: TextView
    private lateinit var startButton: Button
    private lateinit var stopButton: Button

    private val handler = Handler(Looper.getMainLooper())

    private val REQUEST_CAPTURE = 200

    private var awaitingOverlayPermission = false
    private var notificationPermissionHandled = false

    private val refresh = object : Runnable {
        override fun run() {
            val prefs = getSharedPreferences(
                AudioCaptureService.PREFS,
                MODE_PRIVATE
            )

            statusText.text = prefs.getString(
                AudioCaptureService.KEY_STATUS,
                "SIAP"
            )

            detectedLanguageText.text = prefs.getString(
                AudioCaptureService.KEY_LANGUAGE,
                "Belum ada bahasa terdeteksi"
            )

            levelText.text = "Level Audio: ${
                prefs.getInt(AudioCaptureService.KEY_LEVEL, 0)
            }%"

            val overlayPrefs = getSharedPreferences(
                FloatingSubtitleService.PREFS,
                MODE_PRIVATE
            )

            overlayStatusText.text = overlayPrefs.getString(
                FloatingSubtitleService.KEY_STATUS,
                "BELUM AKTIF"
            )

            handler.postDelayed(this, 500)
        }
    }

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

        content.addView(space(18))

        val settingsButton = button("PENGATURAN KONEKSI CLOUDFLARE", blue)
        settingsButton.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        content.addView(
            settingsButton,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(50)
            )
        )

        content.addView(space(30))
        content.addView(label("PENERJEMAH VIDEO", 12f, blue, true))
        content.addView(space(7))
        content.addView(label("Pahami dunia", 30f, white, true))
        content.addView(label("tanpa batas bahasa.", 30f, white, true))
        content.addView(space(12))

        content.addView(label(
            "Tangkap suara video dan persiapkan terjemahan langsung dalam bahasa Indonesia.",
            14f,
            muted,
            false
        ))

        content.addView(space(25))

        val statusCard = card()
        statusCard.addView(label("STATUS AUDIO CAPTURE", 12f, muted, true))
        statusCard.addView(space(12))

        statusText = label("SIAP", 20f, orange, true)
        statusCard.addView(statusText)

        statusCard.addView(space(12))
        statusCard.addView(
            label("BAHASA VIDEO", 12f, muted, true)
        )
        statusCard.addView(space(5))

        detectedLanguageText = label(
            "Belum ada bahasa terdeteksi",
            17f,
            white,
            true
        )
        statusCard.addView(detectedLanguageText)

        statusCard.addView(space(12))
        levelText = label("Level Audio: 0%", 14f, white, true)
        statusCard.addView(levelText)

        statusCard.addView(space(14))
        statusCard.addView(
            label("STATUS FLOATING SUBTITLE", 12f, muted, true)
        )
        statusCard.addView(space(6))

        overlayStatusText = label("BELUM AKTIF", 14f, orange, true)
        statusCard.addView(overlayStatusText)

        content.addView(statusCard)
        content.addView(space(18))

        startButton = button("MULAI MENANGKAP AUDIO", blue)
        startButton.setOnClickListener {
            notificationPermissionHandled = false
            requestAudioCapture()
        }

        content.addView(
            startButton,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(54)
            )
        )

        content.addView(space(10))

        stopButton = button("BERHENTI", Color.rgb(160, 55, 65))
        stopButton.setOnClickListener {
            stopCapture()
        }

        content.addView(
            stopButton,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(50)
            )
        )

        content.addView(space(12))

        val transcriptButton = button(
            "HASIL TERJEMAHAN",
            Color.rgb(30, 115, 95)
        )

        transcriptButton.setOnClickListener {
            startActivity(Intent(this, TranscriptActivity::class.java))
        }

        content.addView(
            transcriptButton,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(52)
            )
        )

        content.addView(space(25))
        content.addView(label("JENDELA SUBTITLE MENGAMBANG", 15f, white, true))
        content.addView(space(8))

        content.addView(label(
            "Uji tampilan subtitle yang dapat dipindahkan dan ditampilkan di atas aplikasi lain.",
            13f,
            muted,
            false
        ))

        content.addView(space(14))

        val overlayTestButton = button(
            "UJI JENDELA MENGAMBANG",
            blue
        )

        overlayTestButton.setOnClickListener {
            testFloatingSubtitle()
        }

        content.addView(
            overlayTestButton,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(52)
            )
        )

        content.addView(space(9))

        val updateOverlayButton = button(
            "PERBARUI CONTOH SUBTITLE",
            Color.rgb(35, 105, 145)
        )

        updateOverlayButton.setOnClickListener {
            updateFloatingSubtitle()
        }

        content.addView(
            updateOverlayButton,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(48)
            )
        )

        content.addView(space(9))

        val hideOverlayButton = button(
            "SEMBUNYIKAN SUBTITLE",
            Color.rgb(105, 75, 95)
        )

        hideOverlayButton.setOnClickListener {
            hideFloatingSubtitle()
        }

        content.addView(
            hideOverlayButton,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(48)
            )
        )

        content.addView(space(25))
        content.addView(label("FITUR PENERJEMAH", 15f, white, true))
        content.addView(space(12))

        content.addView(feature(
            "01",
            "Audio Capture",
            "Menangkap audio aplikasi yang mengizinkan playback capture."
        ))

        content.addView(space(9))

        content.addView(feature(
            "02",
            "Speech Recognition",
            "Tahap berikutnya: mengenali ucapan dan bahasa."
        ))

        content.addView(space(9))

        content.addView(feature(
            "03",
            "Translation & Subtitle",
            "Tahap berikutnya: menerjemahkan dan menampilkan subtitle."
        ))

        content.addView(space(30))

        val footer = label(
            "Dibuat : Tumpal Tambunan",
            12f,
            muted,
            true
        )

        footer.gravity = Gravity.CENTER
        footer.setPadding(0, dp(10), 0, dp(10))
        content.addView(footer)

        scroll.addView(content)
        root.addView(scroll)
        setContentView(root)

        handler.post(refresh)
    }

    private fun testFloatingSubtitle() {

        if (!Settings.canDrawOverlays(this)) {
            statusText.text = "MEMERLUKAN IZIN OVERLAY"

            val permissionIntent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )

            startActivity(permissionIntent)
            return
        }

        val intent = Intent(
            this,
            FloatingSubtitleService::class.java
        ).apply {
            action = FloatingSubtitleService.ACTION_SHOW
            putExtra(
                FloatingSubtitleService.EXTRA_TEXT,
                "Halo! Ini adalah contoh subtitle LIVE TRANSLATOR."
            )
        }

        startService(intent)
    }

    private fun updateFloatingSubtitle() {

        if (!Settings.canDrawOverlays(this)) {
            testFloatingSubtitle()
            return
        }

        val intent = Intent(
            this,
            FloatingSubtitleService::class.java
        ).apply {
            action = FloatingSubtitleService.ACTION_UPDATE
            putExtra(
                FloatingSubtitleService.EXTRA_TEXT,
                "Subtitle berhasil diperbarui. Jendela ini dapat dipindahkan."
            )
        }

        startService(intent)
    }

    private fun hideFloatingSubtitle() {

        val intent = Intent(
            this,
            FloatingSubtitleService::class.java
        ).apply {
            action = FloatingSubtitleService.ACTION_HIDE
        }

        startService(intent)
    }

    override fun onResume() {
        super.onResume()

        if (awaitingOverlayPermission) {
            awaitingOverlayPermission = false

            if (Settings.canDrawOverlays(this)) {
                statusText.text = "IZIN OVERLAY DIBERIKAN"
                requestAudioCapture()
            } else {
                statusText.text = "IZIN OVERLAY BELUM DIBERIKAN"
            }
        }
    }

    private fun requestAudioCapture() {

        if (!Settings.canDrawOverlays(this)) {
            awaitingOverlayPermission = true
            statusText.text = "MEMERLUKAN IZIN OVERLAY"

            val permissionIntent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )

            startActivity(permissionIntent)
            return
        }

        if (
            Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED &&
            !notificationPermissionHandled
        ) {
            notificationPermissionHandled = true

            requestPermissions(
                arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                101
            )
            return
        }

        if (Build.VERSION.SDK_INT < 29) {
            statusText.text = "MEMERLUKAN ANDROID 10+"
            return
        }

        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(
                arrayOf(Manifest.permission.RECORD_AUDIO),
                100
            )
            return
        }

        val manager = getSystemService(
            MEDIA_PROJECTION_SERVICE
        ) as MediaProjectionManager

        startActivityForResult(
            manager.createScreenCaptureIntent(),
            REQUEST_CAPTURE
        )
    }

    @Deprecated("Use platform activity result callback")
    override fun onActivityResult(
        requestCode: Int,
        resultCode: Int,
        data: Intent?
    ) {
        super.onActivityResult(requestCode, resultCode, data)

        if (requestCode != REQUEST_CAPTURE) return

        if (resultCode == RESULT_OK && data != null) {

            val serviceIntent = Intent(
                this,
                AudioCaptureService::class.java
            ).apply {
                action = AudioCaptureService.ACTION_START

                putExtra(
                    AudioCaptureService.EXTRA_RESULT_CODE,
                    resultCode
                )

                putExtra(
                    AudioCaptureService.EXTRA_DATA,
                    data
                )
            }

            if (Build.VERSION.SDK_INT >= 26) {
                startForegroundService(serviceIntent)
            } else {
                startService(serviceIntent)
            }

            statusText.text = "MEMULAI AUDIO CAPTURE"

        } else {
            statusText.text = "IZIN AUDIO DIBATALKAN"
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(
            requestCode,
            permissions,
            grantResults
        )

        when (requestCode) {
            101 -> {
                if (
                    grantResults.isNotEmpty() &&
                    grantResults[0] == PackageManager.PERMISSION_GRANTED
                ) {
                    statusText.text = "IZIN NOTIFIKASI DIBERIKAN"
                } else {
                    statusText.text =
                        "NOTIFIKASI DITOLAK - AUDIO TETAP DAPAT DIMULAI"
                }

                // Lanjutkan alur meskipun izin notifikasi ditolak.
                requestAudioCapture()
            }

            100 -> {
                if (
                    grantResults.isNotEmpty() &&
                    grantResults[0] == PackageManager.PERMISSION_GRANTED
                ) {
                    requestAudioCapture()
                } else {
                    statusText.text = "IZIN MIKROFON DITOLAK"
                }
            }
        }
    }

    private fun stopCapture() {

        val intent = Intent(
            this,
            AudioCaptureService::class.java
        ).apply {
            action = AudioCaptureService.ACTION_STOP
        }

        startService(intent)
        statusText.text = "MENGHENTIKAN AUDIO"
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

        row.addView(
            badge,
            LinearLayout.LayoutParams(dp(43), dp(43))
        )

        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(13), 0, 0, 0)
        }

        texts.addView(label(title, 16f, white, true))
        texts.addView(space(5))
        texts.addView(label(description, 12f, muted, false))

        row.addView(
            texts,
            LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f
            )
        )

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

    private fun button(
        textValue: String,
        color: Int
    ): Button {

        return Button(this).apply {
            text = textValue
            textSize = 13f
            isAllCaps = false
            setTextColor(white)
            background = rounded(color, 16)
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
        return (
            value * resources.displayMetrics.density
        ).toInt()
    }

    override fun onDestroy() {
        handler.removeCallbacks(refresh)
        super.onDestroy()
    }
}
