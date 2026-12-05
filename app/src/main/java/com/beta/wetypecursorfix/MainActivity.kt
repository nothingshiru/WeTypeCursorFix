package com.beta.wetypecursorfix

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import kotlin.math.roundToInt

class MainActivity : Activity() {

    private lateinit var prefs: SharedPreferences
    private var worldReadableOk = false
    private val refreshers = mutableListOf<() -> Unit>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        @Suppress("DEPRECATION")
        prefs = try {
            worldReadableOk = true
            getSharedPreferences(ModuleConfig.PREF_FILE, Context.MODE_WORLD_READABLE)
        } catch (_: SecurityException) {
            worldReadableOk = false
            getSharedPreferences(ModuleConfig.PREF_FILE, Context.MODE_PRIVATE)
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(32))
        }

        root.addView(TextView(this).apply {
            text = "微信输入法滑动光标调节"
            textSize = 20f
            setTextColor(Color.BLACK)
        })

        root.addView(TextView(this).apply {
            text = if (worldReadableOk) {
                "LSPosed New XSharedPreferences 已就绪，调整后在微信输入法中实时生效。"
            } else {
                "提示：请在 LSPosed 中启用本模块（否则无法跨进程读取配置）。"
            }
            textSize = 13f
            setTextColor(if (worldReadableOk) Color.parseColor("#2E7D32") else Color.parseColor("#C62828"))
            setPadding(0, dp(6), 0, dp(16))
        })

        addFloatSlider(
            root,
            title = "首次触发阈值",
            key = ModuleConfig.KEY_TRIGGER_MM,
            defaultVal = ModuleConfig.DEFAULT_TRIGGER_MM,
            min = 3.0f,
            max = 20.0f,
            step = 0.5f,
            unit = "mm"
        )

        addFloatSlider(
            root,
            title = "慢速基础步长（每移动1字）",
            key = ModuleConfig.KEY_STEP_SLOW_MM,
            defaultVal = ModuleConfig.DEFAULT_STEP_SLOW_MM,
            min = 1.5f,
            max = 8.0f,
            step = 0.1f,
            unit = "mm"
        )

        addSwitch(
            root,
            title = "开启变速滑动",
            key = ModuleConfig.KEY_VARIABLE_SPEED,
            defaultVal = ModuleConfig.DEFAULT_VARIABLE_SPEED
        )

        addFloatSlider(
            root,
            title = "快速最小步长（高速时）",
            key = ModuleConfig.KEY_STEP_FAST_MM,
            defaultVal = ModuleConfig.DEFAULT_STEP_FAST_MM,
            min = 0.4f,
            max = 5.0f,
            step = 0.1f,
            unit = "mm"
        )

        addFloatSlider(
            root,
            title = "变速起始速度",
            key = ModuleConfig.KEY_VEL_SLOW_MM_S,
            defaultVal = ModuleConfig.DEFAULT_VEL_SLOW_MM_S,
            min = 10.0f,
            max = 100.0f,
            step = 5.0f,
            unit = "mm/s"
        )

        addFloatSlider(
            root,
            title = "变速上限速度",
            key = ModuleConfig.KEY_VEL_FAST_MM_S,
            defaultVal = ModuleConfig.DEFAULT_VEL_FAST_MM_S,
            min = 60.0f,
            max = 300.0f,
            step = 10.0f,
            unit = "mm/s"
        )

        addSwitch(
            root,
            title = "换向时清零累计余数",
            key = ModuleConfig.KEY_CLEAR_REMAINDER,
            defaultVal = ModuleConfig.DEFAULT_CLEAR_REMAINDER
        )

        addFloatSlider(
            root,
            title = "键盘边缘连跳触发宽度",
            key = ModuleConfig.KEY_EDGE_MARGIN_MM,
            defaultVal = ModuleConfig.DEFAULT_EDGE_MARGIN_MM,
            min = 2.0f,
            max = 15.0f,
            step = 0.5f,
            unit = "mm"
        )

        addSwitch(
            root,
            title = "每次移动光标时振动",
            key = ModuleConfig.KEY_VIBRATE_ON_MOVE,
            defaultVal = ModuleConfig.DEFAULT_VIBRATE_ON_MOVE
        )

        addFloatSlider(
            root,
            title = "振动时长",
            key = ModuleConfig.KEY_VIBRATE_MS,
            defaultVal = ModuleConfig.DEFAULT_VIBRATE_MS,
            min = 5.0f,
            max = 40.0f,
            step = 1.0f,
            unit = "ms"
        )

        val testVibBtn = Button(this).apply {
            text = "测试振动"
            setOnClickListener {
                runCatching {
                    val ms = prefs.getFloat(ModuleConfig.KEY_VIBRATE_MS, ModuleConfig.DEFAULT_VIBRATE_MS).toLong().coerceIn(5L, 50L)
                    val vibrator = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                        getSystemService(android.os.VibratorManager::class.java)?.defaultVibrator
                    } else {
                        @Suppress("DEPRECATION")
                        getSystemService(Context.VIBRATOR_SERVICE) as? android.os.Vibrator
                    }
                    if (vibrator != null && vibrator.hasVibrator()) {
                        vibrator.vibrate(android.os.VibrationEffect.createOneShot(ms, android.os.VibrationEffect.DEFAULT_AMPLITUDE))
                    } else {
                        android.widget.Toast.makeText(this@MainActivity, "设备无振动器或未授权", android.widget.Toast.LENGTH_SHORT).show()
                    }
                }.onFailure {
                    android.widget.Toast.makeText(this@MainActivity, "振动失败: ${it.message}", android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }
        val testLp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(16) }
        root.addView(testVibBtn, testLp)

        val resetBtn = Button(this).apply {
            text = "恢复默认参数"
            setOnClickListener {
                prefs.edit().clear().apply()
                refreshers.forEach { it() }
            }
        }
        val btnLp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(20) }
        root.addView(resetBtn, btnLp)

        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun addFloatSlider(
        parent: LinearLayout,
        title: String,
        key: String,
        defaultVal: Float,
        min: Float,
        max: Float,
        step: Float,
        unit: String
    ) {
        val steps = ((max - min) / step).roundToInt()
        val label = TextView(this).apply {
            textSize = 15f
            setTextColor(Color.DKGRAY)
            setPadding(0, dp(12), 0, dp(4))
        }
        val seekBar = SeekBar(this).apply {
            this.max = steps
        }

        fun updateText(v: Float) {
            val formatted = if (step >= 1.0f) "${v.roundToInt()}" else String.format("%.1f", v)
            label.text = "$title：$formatted $unit"
        }

        fun syncFromPrefs() {
            val cur = prefs.getFloat(key, defaultVal).coerceIn(min, max)
            val progress = ((cur - min) / step).roundToInt().coerceIn(0, steps)
            seekBar.progress = progress
            updateText(min + progress * step)
        }

        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                val value = min + progress * step
                updateText(value)
                if (fromUser) {
                    prefs.edit().putFloat(key, value).apply()
                }
            }

            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        syncFromPrefs()
        refreshers.add(::syncFromPrefs)
        parent.addView(label)
        parent.addView(seekBar)
    }

    private fun addSwitch(
        parent: LinearLayout,
        title: String,
        key: String,
        defaultVal: Boolean
    ) {
        val sw = Switch(this).apply {
            text = title
            textSize = 15f
            setTextColor(Color.DKGRAY)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(14), 0, dp(6))
        }
        fun syncFromPrefs() {
            sw.setOnCheckedChangeListener(null)
            sw.isChecked = prefs.getBoolean(key, defaultVal)
            sw.setOnCheckedChangeListener { _, isChecked ->
                prefs.edit().putBoolean(key, isChecked).apply()
            }
        }
        syncFromPrefs()
        refreshers.add(::syncFromPrefs)
        parent.addView(sw)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).roundToInt()
}
