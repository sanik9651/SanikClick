package com.sanik.autoclicker

import android.app.*
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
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
import android.widget.*
import androidx.core.app.NotificationCompat
import kotlin.math.abs

class OverlayService : Service() {

    private lateinit var wm: WindowManager
    private var panelView: View? = null
    private var pickerView: View? = null
    private var pickerInfoText: TextView? = null
    private var pickerColorBox: View? = null
    private var startBtn: Button? = null

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var screenW = 1080
    private var screenH = 2400

    @Volatile
    private var lastBitmap: Bitmap? = null
    private val bitmapLock = Any()

    private var savedResultCode = Activity.RESULT_CANCELED
    private var savedResultData: Intent? = null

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

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val oldW = screenW
        val oldH = screenH
        updateScreenSize()
        if ((oldW != screenW || oldH != screenH) && mediaProjection != null) {
            mainHandler.postDelayed({
                try { recreateVirtualDisplay() } catch (_: Throwable) {}
            }, 600L)
        }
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
                savedResultCode = code
                savedResultData = data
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
                    releaseProjection()
                }
            }
        }, mainHandler)

        mediaProjection = projection
        recreateVirtualDisplay()
        Toast.makeText(this, "Панель готова (${screenW}x${screenH})", Toast.LENGTH_SHORT).show()
    }

    private fun recreateVirtualDisplay() {
        val projection = mediaProjection ?: return
        try {
            virtualDisplay?.release()
            imageReader?.close()
            imageReader = ImageReader.newInstance(screenW, screenH, PixelFormat.RGBA_8888, 2)
            virtualDisplay = projection.createVirtualDisplay(
                "SanikCapture",
                screenW, screenH, resources.displayMetrics.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                imageReader?.surface, null, mainHandler
            )
        } catch (e: Throwable) {
            Toast.makeText(this, "Перезахват: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    fun getPixelColor(x: Int, y: Int): Int {
        try {
            val img = imageReader?.acquireLatestImage()
            if (img != null) {
                try {
                    val plane = img.planes[0]
                    val buf = plane.buffer
                    val pixelStride = plane.pixelStride
                    val rowStride = plane.rowStride
                    val rowPadding = rowStride - pixelStride * img.width
                    val bmp = Bitmap.createBitmap(
                        img.width + rowPadding / pixelStride,
                        img.height,
                        Bitmap.Config.ARGB_8888
                    )
                    bmp.copyPixelsFromBuffer(buf)
                    synchronized(bitmapLock) {
                        lastBitmap?.recycle()
                        lastBitmap = bmp
                    }
                } finally {
                    img.close()
                }
            }
        } catch (_: Throwable) {
        }

        synchronized(bitmapLock) {
            val bmp = lastBitmap ?: return 0
            val cx = x.coerceIn(0, bmp.width - 1)
            val cy = y.coerceIn(0, bmp.height - 1)
            return bmp.getPixel(cx, cy)
        }
    }

    private fun roundedBg(colorHex: String, radiusDp: Float = 14f, strokeHex: String? = null): GradientDrawable {
        val dp = resources.displayMetrics.density
        return GradientDrawable().apply {
            setColor(Color.parseColor(colorHex))
            cornerRadius = radiusDp * dp
            if (strokeHex != null) {
                setStroke((1 * dp).toInt(), Color.parseColor(strokeHex))
            }
        }
    }

    private fun showPanel() {
        val dp = resources.displayMetrics.density
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedBg("#EE14171D", 16f, "#303642")
            setPadding((6 * dp).toInt(), (6 * dp).toInt(), (6 * dp).toInt(), (6 * dp).toInt())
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

        val btnLp = {
            LinearLayout.LayoutParams((42 * dp).toInt(), (38 * dp).toInt()).apply {
                setMargins((3 * dp).toInt(), 0, (3 * dp).toInt(), 0)
            }
        }

        startBtn = Button(this).apply {
            text = "▶"
            textSize = 15f
            setTextColor(Color.WHITE)
            background = roundedBg("#2E7D32", 10f)
            setPadding(0, 0, 0, 0)
            layoutParams = btnLp()
            setOnClickListener { toggleScript() }
        }

        val pickBtn = Button(this).apply {
            text = "🎯"
            textSize = 14f
            background = roundedBg("#262C36", 10f)
            setPadding(0, 0, 0, 0)
            layoutParams = btnLp()
            setOnClickListener { togglePicker() }
        }

        val closeBtn = Button(this).apply {
            text = "✕"
            textSize = 14f
            setTextColor(Color.parseColor("#D0D5DC"))
            background = roundedBg("#3A3F4B", 10f)
            setPadding(0, 0, 0, 0)
            layoutParams = btnLp()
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
            Toast.makeText(this, "Остановлено", Toast.LENGTH_SHORT).show()
            return
        }
        if (ClickAccessibilityService.instance == null) {
            Toast.makeText(this, "Включи Спец. возможности для SanikClick!", Toast.LENGTH_LONG).show()
            return
        }
        if (activeScript.isBlank()) {
            Toast.makeText(this, "Скрипт пустой! Открой приложение и нажми Запустить панель", Toast.LENGTH_LONG).show()
            return
        }
        startBtn?.text = "■"
        startBtn?.background = roundedBg("#C62828", 10f)
        Toast.makeText(this, "Скрипт запущен", Toast.LENGTH_SHORT).show()
        jsRunner.start(
            activeScript,
            onError = { err ->
                mainHandler.post {
                    Toast.makeText(this, "JS ошибка: $err", Toast.LENGTH_LONG).show()
                }
            },
            onStopped = {
                mainHandler.post {
                    startBtn?.text = "▶"
                    startBtn?.background = roundedBg("#2E7D32", 10f)
                }
            }
        )
    }

    private fun removePicker() {
        pickerView?.let { try { wm.removeView(it) } catch (_: Throwable) {} }
        pickerView = null
        pickerInfoText = null
        pickerColorBox = null
    }

    private fun togglePicker() {
        if (pickerView != null) {
            removePicker()
            return
        }

        val dp = resources.displayMetrics.density
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }

        val cross = TextView(this).apply {
            text = "⊕"
            textSize = 26f
            setTextColor(Color.CYAN)
            gravity = Gravity.CENTER
        }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedBg("#EE14171D", 10f, "#3A4252")
            setPadding((8 * dp).toInt(), (4 * dp).toInt(), (6 * dp).toInt(), (4 * dp).toInt())
        }

        pickerColorBox = View(this).apply {
            layoutParams = LinearLayout.LayoutParams((16 * dp).toInt(), (16 * dp).toInt()).apply {
                marginEnd = (6 * dp).toInt()
            }
            background = roundedBg("#000000", 4f, "#FFFFFF")
        }

        pickerInfoText = TextView(this).apply {
            text = "0, 0 #000000"
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.WHITE)
            setPadding(0, 0, (6 * dp).toInt(), 0)
        }

        val copyBtn = Button(this).apply {
            text = "Копир."
            textSize = 11f
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = roundedBg("#1976D2", 8f)
            setPadding((8 * dp).toInt(), 0, (8 * dp).toInt(), 0)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, (28 * dp).toInt()
            ).apply { marginEnd = (4 * dp).toInt() }
        }

        val delBtn = Button(this).apply {
            text = "✕"
            textSize = 11f
            setTextColor(Color.WHITE)
            background = roundedBg("#B71C1C", 8f)
            setPadding(0, 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams((28 * dp).toInt(), (28 * dp).toInt())
            setOnClickListener { removePicker() }
        }

        card.addView(pickerColorBox)
        card.addView(pickerInfoText)
        card.addView(copyBtn)
        card.addView(delBtn)

        container.addView(cross)
        container.addView(card)

        val p = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = screenW / 2 - 120
            y = screenH / 2 - 60
        }

        val updateReadout: () -> Triple<Int, Int, String> = {
            val loc = IntArray(2)
            cross.getLocationOnScreen(loc)
            val cx = loc[0] + cross.width / 2
            val cy = loc[1] + cross.height / 2
            val c = getPixelColor(cx, cy)
            val hex = String.format("#%06X", 0xFFFFFF and c)
            pickerInfoText?.text = "$cx, $cy $hex"
            pickerColorBox?.background = roundedBg(hex, 4f, "#FFFFFF")
            Triple(cx, cy, hex)
        }

        copyBtn.setOnClickListener {
            val (cx, cy, hex) = updateReadout()
            val snippet = "{ x: $cx, y: $cy, color: \"$hex\" }"
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("point", snippet))
            Toast.makeText(this, "Скопировано: $snippet", Toast.LENGTH_SHORT).show()
        }

        var downX = 0f; var downY = 0f; var sx = 0; var sy = 0
        container.setOnTouchListener { _, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.rawX; downY = ev.rawY
                    sx = p.x; sy = p.y
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (ev.rawX - downX).toInt()
                    val dy = (ev.rawY - downY).toInt()
                    p.x = sx + dx
                    p.y = sy + dy
                    wm.updateViewLayout(container, p)
                    updateReadout()
                    true
                }
                MotionEvent.ACTION_UP -> {
                    updateReadout()
                    true
                }
                else -> false
            }
        }

        pickerView = container
        wm.addView(container, p)
        mainHandler.postDelayed({ if (pickerView != null) updateReadout() }, 150L)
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
        synchronized(bitmapLock) {
            lastBitmap?.recycle()
            lastBitmap = null
        }
        panelView?.let { try { wm.removeView(it) } catch (_: Throwable) {} }
        removePicker()
        super.onDestroy()
    }
}
