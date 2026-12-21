package com.sanik.autoclicker

import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import app.cash.quickjs.QuickJs
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

class JsRunner(
    private val service: OverlayService
) {
    @Volatile
    var running = false
        private set

    private var worker: Thread? = null

    interface NativeBridge {
        fun click(x: Double, y: Double)
        fun swipe(x1: Double, y1: Double, x2: Double, y2: Double, ms: Double)
        fun sleep(ms: Double)
        fun getPixel(x: Double, y: Double): String
        fun checkAreaChanged(
            x: Double,
            y: Double,
            w: Double,
            h: Double,
            bgHex: String,
            diffLimit: Double,
            minHits: Double
        ): Boolean
        fun isRunning(): Boolean
        fun log(msg: String)
    }

    fun start(script: String, onError: (String) -> Unit, onStopped: () -> Unit) {
        if (running) return
        running = true

        worker = Thread {
            val qjs = QuickJs.create()
            try {
                qjs.set("Native", NativeBridge::class.java, object : NativeBridge {
                    override fun click(x: Double, y: Double) {
                        ClickAccessibilityService.instance?.tap(x.toFloat(), y.toFloat())
                    }

                    override fun swipe(x1: Double, y1: Double, x2: Double, y2: Double, ms: Double) {
                        ClickAccessibilityService.instance?.swipe(
                            x1.toFloat(), y1.toFloat(), x2.toFloat(), y2.toFloat(), ms.toLong()
                        )
                    }

                    override fun sleep(ms: Double) {
                        if (!running) return
                        try {
                            Thread.sleep(ms.toLong())
                        } catch (_: InterruptedException) {
                        }
                    }

                    override fun getPixel(x: Double, y: Double): String {
                        val c = service.getPixelColor(x.roundToInt(), y.roundToInt())
                        return String.format("#%06X", 0xFFFFFF and c)
                    }

                    override fun checkAreaChanged(
                        x: Double,
                        y: Double,
                        w: Double,
                        h: Double,
                        bgHex: String,
                        diffLimit: Double,
                        minHits: Double
                    ): Boolean {
                        val bg = Color.parseColor(bgHex)
                        val bgR = Color.red(bg)
                        val bgG = Color.green(bg)
                        val bgB = Color.blue(bg)
                        val need = minHits.toInt()
                        val limit = diffLimit.toInt()
                        var hits = 0
                        var validSamples = 0

                        for (gy in 0 until 3) {
                            val py = (y + (h * (gy * 2 + 1)) / 6.0).roundToInt()
                            for (gx in 0 until 3) {
                                val px = (x + (w * (gx * 2 + 1)) / 6.0).roundToInt()
                                val c = service.getPixelColor(px, py)
                                if (c == 0) continue
                                validSamples++
                                val d = max(
                                    abs(Color.red(c) - bgR),
                                    max(abs(Color.green(c) - bgG), abs(Color.blue(c) - bgB))
                                )
                                if (d > limit) {
                                    hits++
                                    if (hits >= need) return true
                                }
                            }
                        }
                        if (validSamples == 0) return false
                        return false
                    }

                    override fun isRunning(): Boolean = running

                    override fun log(msg: String) {
                        Handler(Looper.getMainLooper()).post {
                            Toast.makeText(service, msg, Toast.LENGTH_SHORT).show()
                        }
                    }
                })

                val prelude = """
                    const click = (x, y) => Native.click(x, y);
                    const swipe = (x1, y1, x2, y2, ms) => Native.swipe(x1, y1, x2, y2, ms);
                    const sleep = (ms) => Native.sleep(ms);
                    const getPixel = (x, y) => Native.getPixel(x, y);
                    const checkAreaChanged = (x, y, w, h, bgHex, diffLimit, minHits) =>
                        Native.checkAreaChanged(x, y, w, h, bgHex, diffLimit, minHits);
                    const isRunning = () => Native.isRunning();
                    const log = (m) => Native.log(String(m));
                """.trimIndent()

                qjs.evaluate(prelude + "\n" + script)
            } catch (e: Throwable) {
                onError(e.message ?: e.toString())
            } finally {
                running = false
                try { qjs.close() } catch (_: Throwable) {}
                onStopped()
            }
        }
        worker?.start()
    }

    fun stop() {
        running = false
        worker?.interrupt()
    }
}
