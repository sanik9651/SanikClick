package com.sanik.autoclicker

import android.app.*
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.DisplayMetrics
import android.view.*
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import kotlin.math.abs

class OverlayService : Service() {

    private lateinit var wm: WindowManager
    private var panelView: View? = null
    private var pickerView: View? = null
    private var startBtn: Button? = null

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var screenW = 1080
    private var screenH = 2400

    private val jsRunner = JsRunner(this)
    private val mainHandler = Handler(Looper.getMainLooper())

    companion object {
        const val ACTION_START = "ACTION_START"
        const val EXTRA_RESULT_CODE = "resultCode"
        const val EXTRA_RESULT_DATA = "resultData"
        var activeScript: String = ""
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        createNotificationChannel()
        updateScreenSize()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_START) {
            val notification = buildNotification()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    1,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                )
            } else {
                startForeground(1, notification)
            }

            val code = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
            val data: Intent? = if (Build.VERSION.SDK_INT >= 33) {
                intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(EXTRA_RESULT_DATA)
            }

            if (code == Activity.RESULT_OK && data != null) {
                try {
                    initProjection(code, data)
                    if (panelView == null) {
                        showPanel()
                    }
                } catch (e: Throwable) {
                    Toast.makeText(this, "Ошибка запуска: ${e.message}", Toast.LENGTH_LONG).show()
                    stopSelf()
                }
            } else {
                Toast.makeText(this, "Нет разрешения на захват экрана", Toast.LENGTH_SHORT).show()
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun updateScreenSize() {
        val dm = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(dm)
        screenW = dm.widthPixels
        screenH = dm.heightPixels
    }

    private fun initProjection(code: Int, data: Intent) {
        releaseProjection()
        updateScreenSize()
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = mpm.getMediaProjection(code, data)
            ?: throw IllegalStateException("MediaProjection == null")

        projection.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                mainHandler.post {
                    jsRunner.stop()
                    stopSelf()
                }
            }
        }, mainHandler)

        mediaProjection = projection
        imageReader = ImageReader.newInstance(screenW, screenH, PixelFormat.RGBA_8888, 2)
        virtualDisplay = projection.createVirtualDisplay(
            "SanikCapture",
            screenW, screenH, resources.displayMetrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader?.surface, null, mainHandler
        )
        Toast.makeText(this, "Панель готова", Toast.LENGTH_SHORT).show()
    }

    fun getPixelColor(x: Int, y: Int): Int {
        val img = imageReader?.acquireLatestImage() ?: return 0
        return try {
            val plane = img.planes[0]
            val buf = plane.buffer
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val cx = x.coerceIn(0, img.width - 1)
            val cy = y.coerceIn(0, img.height - 1)
            val offset = cy * rowStride + cx * pixelStride
            val r = buf.get(offset).toInt() and 0xFF
            val g = buf.get(offset + 1).toInt() and 0xFF
            val b = buf.get(offset + 2).toInt() and 0xFF
            Color.rgb(r, g, b)
        } catch (_: Throwable) {
            0
        } finally {
            img.close()
        }
    }

    private fun roundedBg(colorHex: String, radiusDp: Float = 14f): GradientDrawable {
        val r = radiusDp * resources.displayMetrics.density
        return GradientDrawable().apply {
            setColor(Color.parseColor(colorHex))
            cornerRadius = r
        }
    }

    private fun showPanel() {
        val dp = resources.displayMetrics.density
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedBg("#E616181D", 16f)
            setPadding((8 * dp).toInt(), (6 * dp).toInt(), (8 * dp).toInt(), (6 * dp).toInt())
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (24 * dp).toInt()
            y = (160 * dp).toInt()
        }

        val btnMargin = LinearLayout.LayoutParams(
            (46 * dp).toInt(), (40 * dp).toInt()
        ).apply { setMargins((4 * dp).toInt(), 0, (4 * dp).toInt(), 0) }

        startBtn = Button(this).apply {
            text = "▶"
            textSize = 15f
            setTextColor(Color.WHITE)
            background = roundedBg("#2E7D32", 10f)
            setPadding(0, 0, 0, 0)
            layoutParams = btnMargin
            setOnClickListener { toggleScript() }
        }

        val pickBtn = Button(this).apply {
            text = "🎯"
            textSize = 15f
            background = roundedBg("#2B303B", 10f)
            setPadding(0, 0, 0, 0)
            layoutParams = btnMargin
            setOnClickListener { togglePicker() }
        }

        val closeBtn = Button(this).apply {
            text = "✕"
            textSize = 14f
            setTextColor(Color.parseColor("#E0E0E0"))
            background = roundedBg("#3A3F4B", 10f)
            setPadding(0, 0, 0, 0)
            layoutParams = btnMargin
            setOnClickListener { stopSelf() }
        }

        layout.addView(startBtn)
        layout.addView(pickBtn)
        layout.addView(closeBtn)

        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0
        layout.setOnTouchListener { _, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.rawX; downY = ev.rawY
                    startX = params.x; startY = params.y
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (ev.rawX - downX).toInt()
                    val dy = (ev.rawY - downY).toInt()
                    if (abs(dx) > 5 || abs(dy) > 5) {
                        params.x = startX + dx
                        params.y = startY + dy
                        wm.updateViewLayout(layout, params)
                    }
                    true
                }
                else -> false
            }
        }

        panelView = layout
        wm.addView(layout, params)
    }

    private fun toggleScript() {
        if (jsRunner.running) {
            jsRunner.stop()
            startBtn?.text = "▶"
            startBtn?.background = roundedBg("#2E7D32", 10f)
            return
        }
        if (ClickAccessibilityService.instance == null) {
            Toast.makeText(this, "Включи Спец. возможности для SanikClick", Toast.LENGTH_LONG).show()
            return
        }
        startBtn?.text = "■"
        startBtn?.background = roundedBg("#C62828", 10f)
        jsRunner.start(
            activeScript,
            onError = { err ->
                mainHandler.post { Toast.makeText(this, "JS ошибка: $err", Toast.LENGTH_LONG).show() }
            },
            onStopped = {
                mainHandler.post {
                    startBtn?.text = "▶"
                    startBtn?.background = roundedBg("#2E7D32", 10f)
                }
            }
        )
    }

    private fun togglePicker() {
        if (pickerView != null) {
            wm.removeView(pickerView)
            pickerView = null
            return
        }

        val info = TextView(this).apply {
            text = "⊕"
            textSize = 28f
            setTextColor(Color.CYAN)
            setPadding(16, 16, 16, 16)
        }

        val p = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = screenW / 2
            y = screenH / 2
        }

        var downX = 0f; var downY = 0f; var sx = 0; var sy = 0
        var moved = false
        info.setOnTouchListener { _, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.rawX; downY = ev.rawY
                    sx = p.x; sy = p.y
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (ev.rawX - downX).toInt()
                    val dy = (ev.rawY - downY).toInt()
                    if (abs(dx) > 6 || abs(dy) > 6) {
                        moved = true
                        p.x = sx + dx
                        p.y = sy + dy
                        wm.updateViewLayout(info, p)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        val loc = IntArray(2)
                        info.getLocationOnScreen(loc)
                        val cx = loc[0] + info.width / 2
                        val cy = loc[1] + info.height / 2
                        val hex = String.format("#%06X", 0xFFFFFF and getPixelColor(cx, cy))
                        val snippet = "{ x: $cx, y: $cy, color: \"$hex\" }"
                        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("point", snippet))
                        Toast.makeText(this, "Скопировано: $snippet", Toast.LENGTH_LONG).show()
                    }
                    true
                }
                else -> false
            }
        }

        pickerView = info
        wm.addView(info, p)
    }

    private fun createNotificationChannel() {
        val ch = NotificationChannel("sanik_ch", "SanikClick", NotificationManager.IMPORTANCE_LOW)
        (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(ch)
    }

    private fun buildNotification(): Notification =
        NotificationCompat.Builder(this, "sanik_ch")
            .setContentTitle("SanikClick активен")
            .setContentText("Плавающая панель поверх экрана")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .build()

    private fun releaseProjection() {
        virtualDisplay?.release(); virtualDisplay = null
        imageReader?.close(); imageReader = null
        mediaProjection?.stop(); mediaProjection = null
    }

    override fun onDestroy() {
        jsRunner.stop()
        releaseProjection()
        panelView?.let { try { wm.removeView(it) } catch (_: Throwable) {} }
        pickerView?.let { try { wm.removeView(it) } catch (_: Throwable) {} }
        super.onDestroy()
    }
}
