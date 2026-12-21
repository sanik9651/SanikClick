package com.sanik.autoclicker

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity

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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 28, 28, 28)
        }

        val btnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }

        val accBtn = Button(this).apply {
            text = "Спец. возм."
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        }
        val overlayBtn = Button(this).apply {
            text = "Поверх окон"
            setOnClickListener {
                startActivity(
                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
                )
            }
        }
        btnRow.addView(accBtn)
        btnRow.addView(overlayBtn)

        editor = EditText(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
            gravity = android.view.Gravity.TOP
            textSize = 13f
            setText(prefs.getString("default", DEFAULT_SCRIPT))
        }

        val runBtn = Button(this).apply {
            text = "СОХРАНИТЬ И ЗАПУСТИТЬ ПАНЕЛЬ"
            setOnClickListener {
                if (!Settings.canDrawOverlays(this@MainActivity)) {
                    Toast.makeText(this@MainActivity, "Сначала разреши Поверх окон", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                captureLauncher.launch(mpm.createScreenCaptureIntent())
            }
        }

        root.addView(btnRow)
        root.addView(editor)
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