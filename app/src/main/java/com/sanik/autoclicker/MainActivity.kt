package com.sanik.autoclicker

import android.app.Activity
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

class MainActivity : AppCompatActivity() {

    private lateinit var editor: EditText
    private val prefs by lazy { getSharedPreferences("sanik_scripts", Context.MODE_PRIVATE) }

    private val captureLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { res ->
        if (res.resultCode == Activity.RESULT_OK && res.data != null) {
            OverlayService.activeScript = editor.text.toString()
            prefs.edit().putString("default", OverlayService.activeScript).apply()
            val intent = Intent(this, OverlayService::class.java).apply {
                action = OverlayService.ACTION_START
                putExtra(OverlayService.EXTRA_RESULT_CODE, res.resultCode)
                putExtra(OverlayService.EXTRA_RESULT_DATA, res.data)
            }
            startForegroundService(intent)
            moveTaskToBack(true)
        } else {
            Toast.makeText(this, "Захват экрана отменён", Toast.LENGTH_SHORT).show()
        }
    }

    private fun cardBg(hex: String, radiusDp: Float = 14f): GradientDrawable =
        GradientDrawable().apply {
            setColor(Color.parseColor(hex))
            cornerRadius = radiusDp * resources.displayMetrics.density
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dp = resources.displayMetrics.density

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0F1115"))
            setPadding((16 * dp).toInt(), (16 * dp).toInt(), (16 * dp).toInt(), (16 * dp).toInt())
        }

        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(
                (16 * dp).toInt(),
                bars.top + (12 * dp).toInt(),
                (16 * dp).toInt(),
                bars.bottom + (12 * dp).toInt()
            )
            insets
        }

        val title = TextView(this).apply {
            text = "SanikClick"
            textSize = 22f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setPadding(0, 0, 0, (10 * dp).toInt())
        }

        val permRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, (8 * dp).toInt())
        }

        val accBtn = Button(this).apply {
            text = "Спец. возм."
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = cardBg("#232732", 12f)
            layoutParams = LinearLayout.LayoutParams(0, (42 * dp).toInt(), 1f).apply {
                marginEnd = (5 * dp).toInt()
            }
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        }

        val overlayBtn = Button(this).apply {
            text = "Поверх окон"
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = cardBg("#232732", 12f)
            layoutParams = LinearLayout.LayoutParams(0, (42 * dp).toInt(), 1f).apply {
                marginStart = (5 * dp).toInt()
            }
            setOnClickListener {
                startActivity(
                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
                )
            }
        }
        permRow.addView(accBtn)
        permRow.addView(overlayBtn)

        val toolRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, (10 * dp).toInt())
        }

        val pasteBtn = Button(this).apply {
            text = "Вставить"
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = cardBg("#1E293B", 10f)
            layoutParams = LinearLayout.LayoutParams(0, (38 * dp).toInt(), 1f).apply {
                marginEnd = (5 * dp).toInt()
            }
            setOnClickListener {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val clip = cm.primaryClip?.getItemAt(0)?.text?.toString()
                if (!clip.isNullOrEmpty()) {
                    editor.text.insert(editor.selectionStart.coerceAtLeast(0), clip)
                }
            }
        }

        val resetBtn = Button(this).apply {
            text = "Шаблон"
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = cardBg("#1E293B", 10f)
            layoutParams = LinearLayout.LayoutParams(0, (38 * dp).toInt(), 1f).apply {
                marginStart = (5 * dp).toInt()
            }
            setOnClickListener {
                editor.setText(DEFAULT_SCRIPT)
            }
        }
        toolRow.addView(pasteBtn)
        toolRow.addView(resetBtn)

        val editorBox = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            ).apply { bottomMargin = (12 * dp).toInt() }
            background = cardBg("#181B22", 14f)
            setPadding((12 * dp).toInt(), (10 * dp).toInt(), (12 * dp).toInt(), (10 * dp).toInt())
        }

        editor = EditText(this).apply {
            background = null
            gravity = Gravity.TOP or Gravity.START
            textSize = 13f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.parseColor("#E6EDF3"))
            setText(prefs.getString("default", DEFAULT_SCRIPT))
        }
        editorBox.addView(editor)

        val runBtn = Button(this).apply {
            text = "ЗАПУСТИТЬ ПАНЕЛЬ"
            isAllCaps = false
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            background = cardBg("#2E7D32", 14f)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, (52 * dp).toInt()
            )
            setOnClickListener {
                if (!Settings.canDrawOverlays(this@MainActivity)) {
                    Toast.makeText(this@MainActivity, "Сначала разреши Поверх окон", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                captureLauncher.launch(mpm.createScreenCaptureIntent())
            }
        }

        root.addView(title)
        root.addView(permRow)
        root.addView(toolRow)
        root.addView(editorBox)
        root.addView(runBtn)
        setContentView(root)
    }

    companion object {
        private val DEFAULT_SCRIPT = """
            const refresh = { x: 724, y: 403 };
            const buy = { x: 2222, y: 504 };
            const confirm = { x: 1191, y: 796 };
            const bgColor = "#C9D0A8";
            const stepY = 120;

            while (isRunning()) {
                let bought = false;

                for (let i = 0; i < 3; i++) {
                    if (checkAreaChanged(1494, 487 + i * stepY, 55, 35, bgColor, 35, 3)) {
                        click(buy.x, buy.y + i * stepY);
                        sleep(65);
                        click(confirm.x, confirm.y);
                        sleep(1200);
                        bought = true;
                        break;
                    }
                }

                if (!bought) {
                    click(refresh.x, refresh.y);
                    sleep(420);
                }
            }
        """.trimIndent()
    }
}
