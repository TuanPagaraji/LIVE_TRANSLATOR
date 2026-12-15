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

    private var stopRequestedByUser = false

    private val bg = Color.rgb(245, 248, 253)
    private val cardBg = Color.WHITE
    private val blue = Color.rgb(30, 105, 230)
    private val red = Color.rgb(220, 65, 75)
    private val green = Color.rgb(30, 145, 105)
    private val dark = Color.rgb(30, 45, 65)
    private val muted = Color.rgb(110, 125, 145)
    private val border = Color.rgb(225, 232, 242)

    private lateinit var statusText: TextView
    private lateinit var recordingStatusText: TextView
    private lateinit var detectedLanguageText: TextView
    private lateinit var levelText: TextView
    private lateinit var overlayStatusText: TextView
    private lateinit var captureButton: Button
    private lateinit var microphoneButton: Button
    private lateinit var internalAudioButton: Button

    private var selectedAudioSource =
        AudioCaptureService.SOURCE_INTERNAL

    private val handler = Handler(Looper.getMainLooper())

    private val REQUEST_CAPTURE = 200

    private var awaitingOverlayPermission = false
    private var notificationPermissionHandled = false

    private fun updateCaptureButton(
        recordingState: String,
        processingState: String
    ) {
        val canStart =
            recordingState == AudioCaptureService.RECORDING_IDLE ||
            recordingState == AudioCaptureService.RECORDING_STOPPED

        val isRecording =
            recordingState == AudioCaptureService.RECORDING_ACTIVE

        val waiting =
            canStart && processingState != AudioCaptureService.PROCESSING_IDLE

        captureButton.isEnabled = when {
            isRecording -> true
            canStart && !waiting -> true
            else -> false
        }

        captureButton.text = when {
            recordingState == AudioCaptureService.RECORDING_STARTING ->
                "MENYIAPKAN PEREKAMAN..."

            recordingState == AudioCaptureService.RECORDING_STOPPING ->
                "MENGHENTIKAN PEREKAMAN..."

            isRecording ->
                "■  BERHENTI MENANGKAP AUDIO"

            waiting ->
                "MEMPROSES AUDIO..."

            else ->
                "▶  MULAI MENANGKAP AUDIO"
        }

        captureButton.background = rounded(
            if (isRecording) red else blue,
            16
        )

        captureButton.alpha = if (captureButton.isEnabled) 1f else 0.6f
    }

    private val refresh = object : Runnable {
        override fun run() {
            val prefs = getSharedPreferences(
                AudioCaptureService.PREFS,
                MODE_PRIVATE
            )

            val currentStatus = prefs.getString(
                AudioCaptureService.KEY_STATUS,
                "SIAP"
            ) ?: "SIAP"

            val recordingState = prefs.getString(
                AudioCaptureService.KEY_RECORDING_STATE,
                AudioCaptureService.RECORDING_IDLE
            ) ?: AudioCaptureService.RECORDING_IDLE

            val processingState = prefs.getString(
                AudioCaptureService.KEY_PROCESSING_STATE,
                AudioCaptureService.PROCESSING_IDLE
            ) ?: AudioCaptureService.PROCESSING_IDLE

            statusText.text = currentStatus

            recordingStatusText.text = when (recordingState) {
                AudioCaptureService.RECORDING_STARTING ->
                    "MENYIAPKAN PEREKAMAN"

                AudioCaptureService.RECORDING_ACTIVE ->
                    "MEREKAM AUDIO"

                AudioCaptureService.RECORDING_STOPPING ->
                    "MENGHENTIKAN PEREKAMAN"

                AudioCaptureService.RECORDING_STOPPED ->
                    "RECORDING SELESAI"

                else ->
                    "SIAP MEREKAM"
            }

            recordingStatusText.setTextColor(
                when (recordingState) {
                    AudioCaptureService.RECORDING_ACTIVE ->
                        red

                    AudioCaptureService.RECORDING_STOPPING ->
                        Color.rgb(220, 145, 35)

                    else ->
                        green
                }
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

            updateCaptureButton(recordingState, processingState)

            val sourceButtonsEnabled =
                recordingState == AudioCaptureService.RECORDING_IDLE ||
                recordingState == AudioCaptureService.RECORDING_STOPPED

            microphoneButton.isEnabled = sourceButtonsEnabled
            internalAudioButton.isEnabled = sourceButtonsEnabled

            microphoneButton.alpha = if (sourceButtonsEnabled) 1f else 0.55f
            internalAudioButton.alpha = if (sourceButtonsEnabled) 1f else 0.55f

            handler.postDelayed(this, 500)
        }
    }

    private fun updateAudioSourceButtons() {
        val micSelected =
            selectedAudioSource == AudioCaptureService.SOURCE_MICROPHONE

        microphoneButton.background = rounded(
            if (micSelected) blue else cardBg,
            13
        )
        microphoneButton.setTextColor(
            if (micSelected) Color.WHITE else dark
        )

        internalAudioButton.background = rounded(
            if (!micSelected) blue else cardBg,
            13
        )
        internalAudioButton.setTextColor(
            if (!micSelected) Color.WHITE else dark
        )
    }

    private fun selectAudioSource(source: String) {
        selectedAudioSource = source

        getSharedPreferences(
            AudioCaptureService.PREFS,
            MODE_PRIVATE
        ).edit()
            .putString(
                AudioCaptureService.KEY_AUDIO_SOURCE,
                source
            )
            .apply()

        updateAudioSourceButtons()
    }

    private fun startMicrophoneCapture() {
        val serviceIntent = Intent(
            this,
            AudioCaptureService::class.java
        ).apply {
            action = AudioCaptureService.ACTION_START
            putExtra(
                AudioCaptureService.EXTRA_AUDIO_SOURCE,
                AudioCaptureService.SOURCE_MICROPHONE
            )
        }

        if (Build.VERSION.SDK_INT >= 26) {
            startForegroundService(serviceIntent)
        } else {
            startService(serviceIntent)
        }

        statusText.text = "MEMULAI CAPTURE MIKROFON"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        selectedAudioSource = getSharedPreferences(
            AudioCaptureService.PREFS,
            MODE_PRIVATE
        ).getString(
            AudioCaptureService.KEY_AUDIO_SOURCE,
            AudioCaptureService.SOURCE_INTERNAL
        ) ?: AudioCaptureService.SOURCE_INTERNAL

        window.statusBarColor = Color.rgb(245, 248, 253)
        window.navigationBarColor = Color.rgb(245, 248, 253)

        if (Build.VERSION.SDK_INT >= 23) {
            window.decorView.systemUiVisibility =
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or
                View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
        }

        val scroll = ScrollView(this)

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(24))
        }

        // HEADER
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(17), dp(17), dp(17), dp(17))
            background = rounded(blue, 20)
        }

        val logo = TextView(this).apply {
            text = "A 文"
            textSize = 21f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            background = rounded(Color.rgb(65, 135, 245), 15)
        }

        header.addView(logo, LinearLayout.LayoutParams(dp(53), dp(53)))

        val brand = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(13), 0, 0, 0)
        }

        brand.addView(label("LIVE TRANSLATOR", 19f, Color.WHITE, true))
        brand.addView(label("GLOBAL TALK", 11f, Color.rgb(220, 235, 255), true))

        header.addView(
            brand,
            LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f
            )
        )

        content.addView(header)
        content.addView(space(16))

        // SETTINGS
        val settingsButton = button(
            "⚙  PENGATURAN KONEKSI CLOUDFLARE",
            Color.rgb(230, 239, 253),
            blue
        )

        settingsButton.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        content.addView(
            settingsButton,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(48)
            )
        )

        content.addView(space(26))

        content.addView(label("PENERJEMAH VIDEO", 12f, blue, true))
        content.addView(space(7))
        content.addView(label("Pahami dunia", 29f, dark, true))
        content.addView(label("tanpa batas bahasa.", 29f, dark, true))
        content.addView(space(10))

        content.addView(label(
            "Tangkap suara video dan persiapkan terjemahan langsung dalam bahasa Indonesia.",
            14f,
            muted,
            false
        ))

        content.addView(space(22))

        // STATUS CARD
        val statusCard = card()

        statusCard.addView(label("STATUS PEREKAMAN", 12f, muted, true))
        statusCard.addView(space(7))

        recordingStatusText = label("SIAP MEREKAM", 19f, green, true)
        statusCard.addView(recordingStatusText)

        statusCard.addView(space(15))
        statusCard.addView(label("STATUS PEMROSESAN", 11f, muted, true))
        statusCard.addView(space(6))

        statusText = label("SIAP", 15f, dark, true)
        statusCard.addView(statusText)

        statusCard.addView(space(17))
        statusCard.addView(label("BAHASA VIDEO", 11f, muted, true))
        statusCard.addView(space(6))

        detectedLanguageText = label(
            "Belum ada bahasa terdeteksi",
            16f,
            dark,
            true
        )
        statusCard.addView(detectedLanguageText)

        statusCard.addView(space(13))

        levelText = label("Level Audio: 0%", 14f, dark, true)
        statusCard.addView(levelText)

        statusCard.addView(space(17))
        statusCard.addView(label("STATUS FLOATING SUBTITLE", 11f, muted, true))
        statusCard.addView(space(6))

        overlayStatusText = label("BELUM AKTIF", 14f, muted, true)
        statusCard.addView(overlayStatusText)

        content.addView(statusCard)
        content.addView(space(17))

        // PILIHAN SUMBER AUDIO
        content.addView(
            label("SUMBER AUDIO", 13f, dark, true)
        )
        content.addView(space(8))

        val sourceRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        microphoneButton = button(
            "🎤  MIKROFON",
            cardBg,
            dark
        )

        internalAudioButton = button(
            "🔊  AUDIO INTERNAL",
            cardBg,
            dark
        )

        microphoneButton.setOnClickListener {
            selectAudioSource(
                AudioCaptureService.SOURCE_MICROPHONE
            )
        }

        internalAudioButton.setOnClickListener {
            selectAudioSource(
                AudioCaptureService.SOURCE_INTERNAL
            )
        }

        sourceRow.addView(
            microphoneButton,
            LinearLayout.LayoutParams(
                0,
                dp(48),
                1f
            ).apply {
                marginEnd = dp(5)
            }
        )

        sourceRow.addView(
            internalAudioButton,
            LinearLayout.LayoutParams(
                0,
                dp(48),
                1f
            ).apply {
                marginStart = dp(5)
            }
        )

        content.addView(
            sourceRow,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(48)
            )
        )

        content.addView(space(12))
        updateAudioSourceButtons()

        // SATU TOMBOL MULAI / BERHENTI
        captureButton = button(
            "▶  MULAI MENANGKAP AUDIO",
            blue,
            Color.WHITE
        )

        captureButton.textSize = 14f

        captureButton.setOnClickListener {
            val prefs = getSharedPreferences(
                AudioCaptureService.PREFS,
                MODE_PRIVATE
            )

            val recordingState = prefs.getString(
                AudioCaptureService.KEY_RECORDING_STATE,
                AudioCaptureService.RECORDING_IDLE
            ) ?: AudioCaptureService.RECORDING_IDLE

            val processingState = prefs.getString(
                AudioCaptureService.KEY_PROCESSING_STATE,
                AudioCaptureService.PROCESSING_IDLE
            ) ?: AudioCaptureService.PROCESSING_IDLE

            when (recordingState) {
                AudioCaptureService.RECORDING_ACTIVE -> {
                    stopRequestedByUser = true
                    prefs.edit()
                        .putString(
                            AudioCaptureService.KEY_RECORDING_STATE,
                            AudioCaptureService.RECORDING_STOPPING
                        )
                        .apply()
                    updateCaptureButton(
                        AudioCaptureService.RECORDING_STOPPING,
                        processingState
                    )
                    stopCapture()
                }

                AudioCaptureService.RECORDING_STARTING,
                AudioCaptureService.RECORDING_STOPPING -> {
                    // Tunggu perubahan status dari service.
                }

                else -> {
                    val canStart =
                        recordingState == AudioCaptureService.RECORDING_IDLE ||
                        recordingState == AudioCaptureService.RECORDING_STOPPED

                    if (
                        canStart &&
                        processingState == AudioCaptureService.PROCESSING_IDLE
                    ) {
                        stopRequestedByUser = false
                        notificationPermissionHandled = false
                        requestAudioCapture()
                    }
                }
            }
        }

        content.addView(
            captureButton,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(58)
            )
        )

        content.addView(space(11))

        // TRANSCRIPT
        val transcriptButton = button(
            "▤  HASIL TERJEMAHAN",
            green,
            Color.WHITE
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

        content.addView(space(26))

        // FLOATING SUBTITLE
        content.addView(label("JENDELA SUBTITLE MENGAMBANG", 16f, dark, true))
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
            Color.rgb(230, 239, 253),
            blue
        )

        overlayTestButton.setOnClickListener {
            testFloatingSubtitle()
        }

        content.addView(
            overlayTestButton,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(49)
            )
        )

        content.addView(space(9))

        val updateOverlayButton = button(
            "PERBARUI CONTOH SUBTITLE",
            Color.rgb(230, 239, 253),
            blue
        )

        updateOverlayButton.setOnClickListener {
            updateFloatingSubtitle()
        }

        content.addView(
            updateOverlayButton,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(47)
            )
        )

        content.addView(space(9))

        val hideOverlayButton = button(
            "SEMBUNYIKAN SUBTITLE",
            Color.rgb(245, 235, 238),
            red
        )

        hideOverlayButton.setOnClickListener {
            hideFloatingSubtitle()
        }

        content.addView(
            hideOverlayButton,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(47)
            )
        )

        content.addView(space(26))

        // FEATURES
        content.addView(label("FITUR PENERJEMAH", 16f, dark, true))
        content.addView(space(12))

        content.addView(feature(
            "01",
            "Audio Capture",
            "Menangkap audio aplikasi yang mengizinkan playback capture."
        ))

        content.addView(space(10))

        content.addView(feature(
            "02",
            "Speech Recognition",
            "Mengenali ucapan dan bahasa dari audio yang ditangkap."
        ))

        content.addView(space(10))

        content.addView(feature(
            "03",
            "Translation & Subtitle",
            "Memproses terjemahan dan menampilkan subtitle."
        ))

        content.addView(space(25))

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

        if (
            selectedAudioSource != AudioCaptureService.SOURCE_MICROPHONE &&
            Build.VERSION.SDK_INT < 29
        ) {
            statusText.text = "AUDIO INTERNAL MEMERLUKAN ANDROID 10+"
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

        if (
            selectedAudioSource ==
            AudioCaptureService.SOURCE_MICROPHONE
        ) {
            startMicrophoneCapture()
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
                putExtra(
                    AudioCaptureService.EXTRA_AUDIO_SOURCE,
                    AudioCaptureService.SOURCE_INTERNAL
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
        statusText.text = "MENYELESAIKAN AUDIO TERAKHIR"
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
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(blue)
            typeface = Typeface.DEFAULT_BOLD
            background = rounded(Color.rgb(230, 239, 253), 13)
        }

        row.addView(
            badge,
            LinearLayout.LayoutParams(dp(43), dp(43))
        )

        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(13), 0, 0, 0)
        }

        texts.addView(label(title, 15f, dark, true))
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
            background = rounded(cardBg, 19)
            elevation = dp(2).toFloat()
        }
    }

    private fun button(
        textValue: String,
        backgroundColor: Int,
        textColor: Int
    ): Button {
        return Button(this).apply {
            text = textValue
            textSize = 12f
            isAllCaps = false
            setTextColor(textColor)
            typeface = Typeface.DEFAULT_BOLD
            background = rounded(backgroundColor, 15)
            stateListAnimator = null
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
        return (value * resources.displayMetrics.density).toInt()
    }

    override fun onDestroy() {
        handler.removeCallbacks(refresh)
        super.onDestroy()
    }
}
