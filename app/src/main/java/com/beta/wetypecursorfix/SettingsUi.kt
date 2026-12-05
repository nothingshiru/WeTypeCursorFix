package com.beta.wetypecursorfix

import android.app.AlertDialog
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import kotlin.math.roundToInt

object SettingsUi {

    fun buildSettingsView(
        context: Context,
        prefs: SharedPreferences,
        subtitle: String,
        onChanged: () -> Unit
    ): View {
        val refreshers = mutableListOf<() -> Unit>()
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 20), dp(context, 16), dp(context, 20), dp(context, 24))
        }

        root.addView(TextView(context).apply {
            text = subtitle
            textSize = 13f
            setTextColor(Color.parseColor("#2E7D32"))
            setPadding(0, 0, 0, dp(context, 12))
        })

        addFloatSlider(
            context, root, prefs, refreshers, onChanged,
            title = "水平首次触发阈值",
            key = ModuleConfig.KEY_TRIGGER_MM,
            defaultVal = ModuleConfig.DEFAULT_TRIGGER_MM,
            min = 3.0f, max = 20.0f, step = 0.5f, unit = "mm"
        )

        addFloatSlider(
            context, root, prefs, refreshers, onChanged,
            title = "慢速基础步长（每移动1字）",
            key = ModuleConfig.KEY_STEP_SLOW_MM,
            defaultVal = ModuleConfig.DEFAULT_STEP_SLOW_MM,
            min = 1.5f, max = 8.0f, step = 0.1f, unit = "mm"
        )

        addSwitch(
            context, root, prefs, refreshers, onChanged,
            title = "开启水平变速滑动",
            key = ModuleConfig.KEY_VARIABLE_SPEED,
            defaultVal = ModuleConfig.DEFAULT_VARIABLE_SPEED
        )

        addFloatSlider(
            context, root, prefs, refreshers, onChanged,
            title = "快速最小步长（高速时）",
            key = ModuleConfig.KEY_STEP_FAST_MM,
            defaultVal = ModuleConfig.DEFAULT_STEP_FAST_MM,
            min = 0.4f, max = 5.0f, step = 0.1f, unit = "mm"
        )

        addFloatSlider(
            context, root, prefs, refreshers, onChanged,
            title = "变速起始速度",
            key = ModuleConfig.KEY_VEL_SLOW_MM_S,
            defaultVal = ModuleConfig.DEFAULT_VEL_SLOW_MM_S,
            min = 10.0f, max = 100.0f, step = 5.0f, unit = "mm/s"
        )

        addFloatSlider(
            context, root, prefs, refreshers, onChanged,
            title = "变速上限速度",
            key = ModuleConfig.KEY_VEL_FAST_MM_S,
            defaultVal = ModuleConfig.DEFAULT_VEL_FAST_MM_S,
            min = 60.0f, max = 300.0f, step = 10.0f, unit = "mm/s"
        )

        addFloatSlider(
            context, root, prefs, refreshers, onChanged,
            title = "垂直首次触发阈值",
            key = ModuleConfig.KEY_VERT_TRIGGER_MM,
            defaultVal = ModuleConfig.DEFAULT_VERT_TRIGGER_MM,
            min = 3.0f, max = 20.0f, step = 0.5f, unit = "mm"
        )

        addFloatSlider(
            context, root, prefs, refreshers, onChanged,
            title = "垂直移动步长（每换1行）",
            key = ModuleConfig.KEY_VERT_STEP_MM,
            defaultVal = ModuleConfig.DEFAULT_VERT_STEP_MM,
            min = 2.0f, max = 12.0f, step = 0.5f, unit = "mm"
        )

        addSwitch(
            context, root, prefs, refreshers, onChanged,
            title = "换向时清零累计余数",
            key = ModuleConfig.KEY_CLEAR_REMAINDER,
            defaultVal = ModuleConfig.DEFAULT_CLEAR_REMAINDER
        )

        addFloatSlider(
            context, root, prefs, refreshers, onChanged,
            title = "键盘边缘连跳触发宽度",
            key = ModuleConfig.KEY_EDGE_MARGIN_MM,
            defaultVal = ModuleConfig.DEFAULT_EDGE_MARGIN_MM,
            min = 2.0f, max = 15.0f, step = 0.5f, unit = "mm"
        )

        addSwitch(
            context, root, prefs, refreshers, onChanged,
            title = "每次移动光标时振动",
            key = ModuleConfig.KEY_VIBRATE_ON_MOVE,
            defaultVal = ModuleConfig.DEFAULT_VIBRATE_ON_MOVE
        )

        addFloatSlider(
            context, root, prefs, refreshers, onChanged,
            title = "振动时长",
            key = ModuleConfig.KEY_VIBRATE_MS,
            defaultVal = ModuleConfig.DEFAULT_VIBRATE_MS,
            min = 5.0f, max = 40.0f, step = 1.0f, unit = "ms"
        )

        val testVibBtn = Button(context).apply {
            text = "测试振动"
            setOnClickListener {
                runCatching {
                    val ms = prefs.getFloat(ModuleConfig.KEY_VIBRATE_MS, ModuleConfig.DEFAULT_VIBRATE_MS)
                        .toLong().coerceIn(5L, 50L)
                    val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        context.getSystemService(VibratorManager::class.java)?.defaultVibrator
                    } else {
                        @Suppress("DEPRECATION")
                        context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                    }
                    if (vibrator != null && vibrator.hasVibrator()) {
                        vibrator.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
                    } else {
                        Toast.makeText(context, "设备无振动器或未授权", Toast.LENGTH_SHORT).show()
                    }
                }.onFailure {
                    Toast.makeText(context, "振动失败: ${it.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
        val testLp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(context, 14) }
        root.addView(testVibBtn, testLp)

        val resetBtn = Button(context).apply {
            text = "恢复默认参数"
            setOnClickListener {
                prefs.edit().clear().apply()
                refreshers.forEach { it() }
                onChanged()
                Toast.makeText(context, "已恢复默认参数", Toast.LENGTH_SHORT).show()
            }
        }
        val btnLp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(context, 10) }
        root.addView(resetBtn, btnLp)

        return ScrollView(context).apply { addView(root) }
    }

    fun showEmbeddedDialog(context: Context, prefs: SharedPreferences, onChanged: () -> Unit) {
        val content = buildSettingsView(
            context = context,
            prefs = prefs,
            subtitle = "已内置于微信输入法设置，调整后立即生效。",
            onChanged = onChanged
        )
        AlertDialog.Builder(context)
            .setTitle("光标滑动调节")
            .setView(content)
            .setPositiveButton("完成", null)
            .show()
    }

    private fun addFloatSlider(
        context: Context,
        parent: LinearLayout,
        prefs: SharedPreferences,
        refreshers: MutableList<() -> Unit>,
        onChanged: () -> Unit,
        title: String,
        key: String,
        defaultVal: Float,
        min: Float,
        max: Float,
        step: Float,
        unit: String
    ) {
        val steps = ((max - min) / step).roundToInt()
        val label = TextView(context).apply {
            textSize = 14f
            setTextColor(Color.DKGRAY)
            setPadding(0, dp(context, 10), 0, dp(context, 4))
        }
        val seekBar = SeekBar(context).apply {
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
                    onChanged()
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
        context: Context,
        parent: LinearLayout,
        prefs: SharedPreferences,
        refreshers: MutableList<() -> Unit>,
        onChanged: () -> Unit,
        title: String,
        key: String,
        defaultVal: Boolean
    ) {
        val sw = Switch(context).apply {
            text = title
            textSize = 14f
            setTextColor(Color.DKGRAY)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(context, 12), 0, dp(context, 6))
        }
        fun syncFromPrefs() {
            sw.setOnCheckedChangeListener(null)
            sw.isChecked = prefs.getBoolean(key, defaultVal)
            sw.setOnCheckedChangeListener { _, isChecked ->
                prefs.edit().putBoolean(key, isChecked).apply()
                onChanged()
            }
        }
        syncFromPrefs()
        refreshers.add(::syncFromPrefs)
        parent.addView(sw)
    }

    private fun dp(context: Context, v: Int): Int =
        (v * context.resources.displayMetrics.density).roundToInt()
}
