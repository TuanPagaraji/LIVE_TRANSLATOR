package com.livetranslator.app

import android.app.Service
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.util.Log

class FloatingSubtitleService : Service() {

    companion object {
        const val ACTION_SHOW = "com.livetranslator.SHOW_SUBTITLE"
        const val ACTION_UPDATE = "com.livetranslator.UPDATE_SUBTITLE"
        const val ACTION_HIDE = "com.livetranslator.HIDE_SUBTITLE"
        const val ACTION_STOP = "com.livetranslator.STOP_SUBTITLE"

        const val EXTRA_TEXT = "subtitle_text"

        const val PREFS = "floating_subtitle"
        const val KEY_STATUS = "overlay_status"

        private const val TAG = "LiveTranslatorOverlay"
    }

    private lateinit var windowManager: WindowManager

    private var overlayView: View? = null
    private var subtitleText: TextView? = null

    // Tetap tersembunyi setelah pengguna menekan tombol tutup.
    private var overlayHiddenByUser = false

    private var layoutParams: WindowManager.LayoutParams? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int
    ): Int {

        when (intent?.action) {

            ACTION_SHOW -> {
                val text = intent.getStringExtra(EXTRA_TEXT)
                    ?: "Menunggu hasil terjemahan..."

                overlayHiddenByUser = false
                setOverlayStatus("MENCOBA MENAMPILKAN SUBTITLE")
                showOverlay(text)
            }

            ACTION_UPDATE -> {
                val text = intent.getStringExtra(EXTRA_TEXT)
                    ?: return START_NOT_STICKY

                if (overlayHiddenByUser) {
                    setOverlayStatus("DISEMBUNYIKAN OLEH PENGGUNA")
                } else if (overlayView == null) {
                    setOverlayStatus("MENCOBA MENAMPILKAN SUBTITLE")
                    showOverlay(text)
                } else {
                    subtitleText?.text = text
                    setOverlayStatus("SUBTITLE AKTIF")
                }
            }

            ACTION_HIDE -> {
                overlayHiddenByUser = true
                removeOverlay()
                setOverlayStatus("SUBTITLE DISEMBUNYIKAN")
            }

            ACTION_STOP -> {
                overlayHiddenByUser = true
                removeOverlay()
                setOverlayStatus("SUBTITLE DIHENTIKAN")
                stopSelf()
            }

            else -> {
                stopSelf()
            }
        }

        return START_NOT_STICKY
    }

    private fun setOverlayStatus(value: String) {
        getSharedPreferences(PREFS, MODE_PRIVATE)
            .edit()
            .putString(KEY_STATUS, value)
            .apply()
    }

    private fun showOverlay(text: String) {

        if (!Settings.canDrawOverlays(this)) {
            setOverlayStatus("GAGAL: IZIN OVERLAY BELUM DIBERIKAN")
            Log.e(TAG, "Izin tampil di atas aplikasi belum diberikan")
            stopSelf()
            return
        }

        if (overlayView != null) {
            subtitleText?.text = text
            setOverlayStatus("SUBTITLE AKTIF")
            return
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(
                Color.argb(238, 12, 22, 40),
                15
            )
            setPadding(dp(13), dp(9), dp(13), dp(12))
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val title = TextView(this).apply {
            setText("LIVE TRANSLATOR")
            textSize = 11f
            setTextColor(Color.rgb(90, 175, 255))
            typeface = Typeface.DEFAULT_BOLD
        }

        header.addView(
            title,
            LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f
            )
        )

        val closeButton = TextView(this).apply {
            setText("✕")
            textSize = 17f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(dp(10), 0, dp(5), 0)
        }

        header.addView(closeButton)

        root.addView(header)

        val divider = View(this).apply {
            setBackgroundColor(Color.argb(70, 255, 255, 255))
        }

        root.addView(
            divider,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(1)
            ).apply {
                topMargin = dp(7)
                bottomMargin = dp(9)
            }
        )

        subtitleText = TextView(this).apply {
            this.text = text
            textSize = 17f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            maxLines = 8
            setLineSpacing(dp(3).toFloat(), 1f)
        }

        root.addView(
            subtitleText,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        val screenWidth = resources.displayMetrics.widthPixels
        val overlayWidth = (screenWidth - dp(20)).coerceAtLeast(dp(250))

        val params = WindowManager.LayoutParams(
            overlayWidth,
            WindowManager.LayoutParams.WRAP_CONTENT,
            if (Build.VERSION.SDK_INT >= 26) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE
            },
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(110)
        }

        closeButton.setOnClickListener {
            overlayHiddenByUser = true
            removeOverlay()
            setOverlayStatus("SUBTITLE DISEMBUNYIKAN")
            Log.i(TAG, "Floating subtitle disembunyikan oleh pengguna")
        }

        header.setOnTouchListener(object : View.OnTouchListener {

            private var initialX = 0
            private var initialY = 0
            private var initialTouchX = 0f
            private var initialTouchY = 0f

            override fun onTouch(
                view: View,
                event: MotionEvent
            ): Boolean {

                when (event.action) {

                    MotionEvent.ACTION_DOWN -> {
                        initialX = params.x
                        initialY = params.y
                        initialTouchX = event.rawX
                        initialTouchY = event.rawY
                        return true
                    }

                    MotionEvent.ACTION_MOVE -> {
                        params.x = initialX +
                            (event.rawX - initialTouchX).toInt()

                        params.y = initialY +
                            (event.rawY - initialTouchY).toInt()

                        try {
                            windowManager.updateViewLayout(root, params)
                        } catch (e: Exception) {
                            Log.e(TAG, "Gagal memindahkan overlay", e)
                        }

                        return true
                    }

                    MotionEvent.ACTION_UP -> return true
                }

                return false
            }
        })

        try {
            windowManager.addView(root, params)

            overlayView = root
            layoutParams = params

            setOverlayStatus("SUBTITLE BERHASIL DITAMPILKAN")
            Log.i(TAG, "Floating subtitle berhasil ditampilkan")

        } catch (e: Exception) {
            Log.e(TAG, "Gagal menampilkan floating subtitle", e)
            subtitleText = null
            overlayView = null
            setOverlayStatus("GAGAL MENAMPILKAN SUBTITLE: ${e.message}")
            stopSelf()
        }
    }

    private fun removeOverlay() {

        val view = overlayView

        if (view != null) {
            try {
                windowManager.removeView(view)
            } catch (e: Exception) {
                Log.w(TAG, "Overlay sudah tidak terpasang", e)
            }
        }

        overlayView = null
        subtitleText = null
        layoutParams = null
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
        // Perbarui status hanya jika jendela masih aktif.
        // Status tersembunyi dan pesan kesalahan tetap dipertahankan.
        if (overlayView != null) {
            setOverlayStatus("SUBTITLE DIHENTIKAN")
        }

        removeOverlay()
        super.onDestroy()
    }
}
