package com.beta.wetypecursorfix

import android.animation.ValueAnimator
import android.app.Dialog
import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import java.util.Locale
import kotlin.math.roundToInt

object SettingsUi {

    private class ThemePalette(context: Context) {
        val isDark: Boolean = (context.resources.configuration.uiMode and
            Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

        val pageBg: Int = if (isDark) Color.parseColor("#111111") else Color.parseColor("#F7F7F7")
        val navBarBg: Int = if (isDark) Color.parseColor("#111111") else Color.parseColor("#F7F7F7")
        val cardBg: Int = if (isDark) Color.parseColor("#1E1E1E") else Color.parseColor("#FFFFFF")
        val cardPressedBg: Int = if (isDark) Color.parseColor("#2A2A2A") else Color.parseColor("#F2F2F2")
        val divider: Int = if (isDark) Color.parseColor("#2C2C2C") else Color.parseColor("#EFEFEF")
        val textPrimary: Int = if (isDark) Color.parseColor("#E6E6E6") else Color.parseColor("#191919")
        val textSecondary: Int = if (isDark) Color.parseColor("#8E8E93") else Color.parseColor("#888888")
        val textSection: Int = if (isDark) Color.parseColor("#7E7E84") else Color.parseColor("#888888")
        val accent: Int = Color.parseColor("#23C891")
        val accentSoftBg: Int = if (isDark) Color.parseColor("#18332A") else Color.parseColor("#EBF9F4")
        val accentText: Int = if (isDark) Color.parseColor("#2ED19A") else Color.parseColor("#19A978")
        val danger: Int = Color.parseColor("#FA5151")
        val trackOff: Int = if (isDark) Color.parseColor("#3A3A3C") else Color.parseColor("#E5E5E5")
        val sliderTrackBg: Int = if (isDark) Color.parseColor("#333336") else Color.parseColor("#EAEAEA")
        val thumbStroke: Int = if (isDark) Color.parseColor("#44FFFFFF") else Color.parseColor("#22000000")
        val dialogBg: Int = if (isDark) Color.parseColor("#232323") else Color.parseColor("#FFFFFF")
        val bannerText: Int = if (isDark) Color.parseColor("#8EE0C4") else Color.parseColor("#1A9B6E")
    }

    private interface DependencyItem {
        fun setItemEnabled(enabled: Boolean)
    }

    fun buildSettingsView(
        context: Context,
        prefs: SharedPreferences,
        subtitle: String,
        onChanged: () -> Unit
    ): View {
        val palette = ThemePalette(context)
        val refreshers = mutableListOf<() -> Unit>()
        val varSpeedDeps = mutableListOf<DependencyItem>()
        val vibrateDeps = mutableListOf<DependencyItem>()

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(palette.pageBg)
            setPadding(dp(context, 16), dp(context, 8), dp(context, 16), dp(context, 28))
        }

        if (subtitle.isNotBlank()) {
            val banner = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = GradientDrawable().apply {
                    setColor(palette.accentSoftBg)
                    cornerRadius = dp(context, 10).toFloat()
                }
                setPadding(dp(context, 14), dp(context, 10), dp(context, 14), dp(context, 10))
            }
            val dot = View(context).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(palette.accent)
                }
            }
            banner.addView(dot, LinearLayout.LayoutParams(dp(context, 7), dp(context, 7)).apply {
                rightMargin = dp(context, 9)
            })
            banner.addView(TextView(context).apply {
                text = subtitle
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTextColor(palette.bannerText)
                setLineSpacing(dp(context, 2).toFloat(), 1.0f)
            })
            root.addView(banner, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(context, 14)
            })
        }

        // Group 1: Horizontal swipe
        addSectionTitle(context, root, palette, "水平滑动")
        val horizontalCard = createCardGroup(context, palette)
        root.addView(horizontalCard)

        addFloatSliderRow(
            context, horizontalCard, palette, prefs, refreshers, onChanged,
            title = "首次触发阈值",
            desc = "手指横向滑动超过该距离后开始移动光标",
            key = ModuleConfig.KEY_TRIGGER_MM,
            defaultVal = ModuleConfig.DEFAULT_TRIGGER_MM,
            min = 3.0f, max = 20.0f, step = 0.5f, unit = "mm"
        )
        addDivider(context, horizontalCard, palette)

        addFloatSliderRow(
            context, horizontalCard, palette, prefs, refreshers, onChanged,
            title = "慢速基础步长",
            desc = "慢速精细移动时，每移动 1 个字符的距离",
            key = ModuleConfig.KEY_STEP_SLOW_MM,
            defaultVal = ModuleConfig.DEFAULT_STEP_SLOW_MM,
            min = 1.5f, max = 8.0f, step = 0.1f, unit = "mm"
        )
        addDivider(context, horizontalCard, palette)

        addSwitchRow(
            context, horizontalCard, palette, prefs, refreshers,
            onChanged = {
                val enabled = prefs.getBoolean(ModuleConfig.KEY_VARIABLE_SPEED, ModuleConfig.DEFAULT_VARIABLE_SPEED)
                varSpeedDeps.forEach { it.setItemEnabled(enabled) }
                onChanged()
            },
            title = "开启水平变速滑动",
            desc = "快速滑动时自动减小步长，长文本跳转更顺滑",
            key = ModuleConfig.KEY_VARIABLE_SPEED,
            defaultVal = ModuleConfig.DEFAULT_VARIABLE_SPEED
        )
        addDivider(context, horizontalCard, palette)

        varSpeedDeps += addFloatSliderRow(
            context, horizontalCard, palette, prefs, refreshers, onChanged,
            title = "快速最小步长",
            desc = "达到上限速度时的最小单字符步长",
            key = ModuleConfig.KEY_STEP_FAST_MM,
            defaultVal = ModuleConfig.DEFAULT_STEP_FAST_MM,
            min = 0.4f, max = 5.0f, step = 0.1f, unit = "mm"
        )
        addDivider(context, horizontalCard, palette)

        varSpeedDeps += addFloatSliderRow(
            context, horizontalCard, palette, prefs, refreshers, onChanged,
            title = "变速起始速度",
            desc = "滑动速度高于此值时开始介入加速",
            key = ModuleConfig.KEY_VEL_SLOW_MM_S,
            defaultVal = ModuleConfig.DEFAULT_VEL_SLOW_MM_S,
            min = 10.0f, max = 100.0f, step = 5.0f, unit = "mm/s"
        )
        addDivider(context, horizontalCard, palette)

        varSpeedDeps += addFloatSliderRow(
            context, horizontalCard, palette, prefs, refreshers, onChanged,
            title = "变速上限速度",
            desc = "达到此速度后步长降至最小设定值",
            key = ModuleConfig.KEY_VEL_FAST_MM_S,
            defaultVal = ModuleConfig.DEFAULT_VEL_FAST_MM_S,
            min = 60.0f, max = 300.0f, step = 10.0f, unit = "mm/s"
        )

        // Group 2: Vertical & Edge
        addSectionTitle(context, root, palette, "垂直与边缘控制")
        val verticalCard = createCardGroup(context, palette)
        root.addView(verticalCard)

        addFloatSliderRow(
            context, verticalCard, palette, prefs, refreshers, onChanged,
            title = "垂直首次触发阈值",
            desc = "纵向滑动超过该距离后开始切换行",
            key = ModuleConfig.KEY_VERT_TRIGGER_MM,
            defaultVal = ModuleConfig.DEFAULT_VERT_TRIGGER_MM,
            min = 3.0f, max = 20.0f, step = 0.5f, unit = "mm"
        )
        addDivider(context, verticalCard, palette)

        addFloatSliderRow(
            context, verticalCard, palette, prefs, refreshers, onChanged,
            title = "垂直移动步长",
            desc = "上下滑动时每切换 1 行的距离",
            key = ModuleConfig.KEY_VERT_STEP_MM,
            defaultVal = ModuleConfig.DEFAULT_VERT_STEP_MM,
            min = 2.0f, max = 12.0f, step = 0.5f, unit = "mm"
        )
        addDivider(context, verticalCard, palette)

        addSwitchRow(
            context, verticalCard, palette, prefs, refreshers, onChanged,
            title = "换向时清零累计余数",
            desc = "反向滑动立即响应，避免粘滞感",
            key = ModuleConfig.KEY_CLEAR_REMAINDER,
            defaultVal = ModuleConfig.DEFAULT_CLEAR_REMAINDER
        )
        addDivider(context, verticalCard, palette)

        addFloatSliderRow(
            context, verticalCard, palette, prefs, refreshers, onChanged,
            title = "键盘边缘连跳宽度",
            desc = "手指滑入键盘左右边缘区域时持续连续移动",
            key = ModuleConfig.KEY_EDGE_MARGIN_MM,
            defaultVal = ModuleConfig.DEFAULT_EDGE_MARGIN_MM,
            min = 2.0f, max = 15.0f, step = 0.5f, unit = "mm"
        )

        // Group 3: Haptic feedback
        addSectionTitle(context, root, palette, "触感反馈")
        val hapticCard = createCardGroup(context, palette)
        root.addView(hapticCard)

        addSwitchRow(
            context, hapticCard, palette, prefs, refreshers,
            onChanged = {
                val enabled = prefs.getBoolean(ModuleConfig.KEY_VIBRATE_ON_MOVE, ModuleConfig.DEFAULT_VIBRATE_ON_MOVE)
                vibrateDeps.forEach { it.setItemEnabled(enabled) }
                onChanged()
            },
            title = "移动光标时振动",
            desc = "光标每移动一格触发一次轻触震动",
            key = ModuleConfig.KEY_VIBRATE_ON_MOVE,
            defaultVal = ModuleConfig.DEFAULT_VIBRATE_ON_MOVE
        )
        addDivider(context, hapticCard, palette)

        vibrateDeps += addFloatSliderRow(
            context, hapticCard, palette, prefs, refreshers, onChanged,
            title = "振动时长",
            desc = null,
            key = ModuleConfig.KEY_VIBRATE_MS,
            defaultVal = ModuleConfig.DEFAULT_VIBRATE_MS,
            min = 5.0f, max = 40.0f, step = 1.0f, unit = "ms"
        )
        addDivider(context, hapticCard, palette)

        addActionRow(
            context = context,
            parent = hapticCard,
            palette = palette,
            title = "测试振动效果",
            valueText = "轻触试振",
            valueColor = palette.accentText
        ) {
            triggerTestVibration(context, prefs)
        }

        // Group 4: Reset
        val resetCard = createCardGroup(context, palette)
        root.addView(resetCard, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dp(context, 20)
        })

        addCenterActionRow(
            context = context,
            parent = resetCard,
            palette = palette,
            title = "恢复默认参数",
            textColor = palette.danger
        ) {
            showWeTypeConfirmDialog(
                context = context,
                palette = palette,
                title = "恢复默认参数",
                message = "确定将所有光标滑动与触感参数恢复为出厂默认值吗？",
                confirmText = "恢复默认",
                confirmColor = palette.danger
            ) {
                prefs.edit().clear().apply()
                refreshers.forEach { it() }
                val varEnabled = prefs.getBoolean(ModuleConfig.KEY_VARIABLE_SPEED, ModuleConfig.DEFAULT_VARIABLE_SPEED)
                varSpeedDeps.forEach { it.setItemEnabled(varEnabled) }
                val vibEnabled = prefs.getBoolean(ModuleConfig.KEY_VIBRATE_ON_MOVE, ModuleConfig.DEFAULT_VIBRATE_ON_MOVE)
                vibrateDeps.forEach { it.setItemEnabled(vibEnabled) }
                onChanged()
                Toast.makeText(context, "已恢复默认参数", Toast.LENGTH_SHORT).show()
            }
        }

        // Sync initial dependent states
        val initialVarEnabled = prefs.getBoolean(ModuleConfig.KEY_VARIABLE_SPEED, ModuleConfig.DEFAULT_VARIABLE_SPEED)
        varSpeedDeps.forEach { it.setItemEnabled(initialVarEnabled) }
        val initialVibEnabled = prefs.getBoolean(ModuleConfig.KEY_VIBRATE_ON_MOVE, ModuleConfig.DEFAULT_VIBRATE_ON_MOVE)
        vibrateDeps.forEach { it.setItemEnabled(initialVibEnabled) }

        return ScrollView(context).apply {
            setBackgroundColor(palette.pageBg)
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_ALWAYS
            addView(root)
        }
    }

    fun showEmbeddedDialog(context: Context, prefs: SharedPreferences, onChanged: () -> Unit) {
        val palette = ThemePalette(context)
        val dialog = Dialog(context, android.R.style.Theme_DeviceDefault_NoActionBar)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(palette.pageBg)
            fitsSystemWindows = true
        }

        // Native WeType-style top navigation bar
        val navBar = FrameLayout(context).apply {
            setBackgroundColor(palette.navBarBg)
            setPadding(dp(context, 8), dp(context, 4), dp(context, 12), dp(context, 4))
        }

        val backBtn = BackArrowView(context, palette.textPrimary).apply {
            contentDescription = "返回"
            background = createRippleLikeBg(context, Color.TRANSPARENT, palette.cardPressedBg, dp(context, 20).toFloat())
            setOnClickListener { dialog.dismiss() }
        }
        navBar.addView(backBtn, FrameLayout.LayoutParams(dp(context, 40), dp(context, 40), Gravity.START or Gravity.CENTER_VERTICAL))

        val titleView = TextView(context).apply {
            text = "光标滑动调节"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(palette.textPrimary)
            gravity = Gravity.CENTER
        }
        navBar.addView(titleView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER
        ))

        val doneBtn = TextView(context).apply {
            text = "完成"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(palette.accentText)
            setPadding(dp(context, 12), dp(context, 6), dp(context, 12), dp(context, 6))
            background = createRippleLikeBg(context, Color.TRANSPARENT, palette.cardPressedBg, dp(context, 8).toFloat())
            setOnClickListener { dialog.dismiss() }
        }
        navBar.addView(doneBtn, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.END or Gravity.CENTER_VERTICAL
        ))

        container.addView(navBar, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(context, 52)
        ))

        // Subtle nav divider
        container.addView(View(context).apply {
            setBackgroundColor(palette.divider)
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1))

        val settingsContent = buildSettingsView(
            context = context,
            prefs = prefs,
            subtitle = "参数已内置于微信输入法，调整后实时生效",
            onChanged = onChanged
        )
        container.addView(settingsContent, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            0,
            1f
        ))

        dialog.setContentView(container)
        dialog.window?.apply {
            setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
            setWindowAnimations(android.R.style.Animation_Activity)
            addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
            statusBarColor = palette.navBarBg
            navigationBarColor = palette.pageBg
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                @Suppress("DEPRECATION")
                var flags = decorView.systemUiVisibility
                @Suppress("DEPRECATION")
                flags = if (palette.isDark) {
                    flags and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv()
                } else {
                    flags or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                }
                @Suppress("DEPRECATION")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    flags = if (palette.isDark) {
                        flags and View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR.inv()
                    } else {
                        flags or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
                    }
                }
                @Suppress("DEPRECATION")
                decorView.systemUiVisibility = flags
            }
        }
        dialog.show()
    }

    private fun triggerTestVibration(context: Context, prefs: SharedPreferences) {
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

    private fun showWeTypeConfirmDialog(
        context: Context,
        palette: ThemePalette,
        title: String,
        message: String,
        confirmText: String,
        confirmColor: Int,
        onConfirm: () -> Unit
    ) {
        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(palette.dialogBg)
                cornerRadius = dp(context, 14).toFloat()
            }
        }

        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(context, 24), dp(context, 24), dp(context, 24), dp(context, 20))
        }
        body.addView(TextView(context).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(palette.textPrimary)
            gravity = Gravity.CENTER
        })
        body.addView(TextView(context).apply {
            text = message
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(palette.textSecondary)
            gravity = Gravity.CENTER
            setLineSpacing(dp(context, 3).toFloat(), 1.0f)
            setPadding(0, dp(context, 10), 0, 0)
        })
        card.addView(body)

        card.addView(View(context).apply {
            setBackgroundColor(palette.divider)
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1))

        val btnRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val cancelBtn = TextView(context).apply {
            text = "取消"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setTextColor(palette.textPrimary)
            gravity = Gravity.CENTER
            background = createRippleLikeBg(context, Color.TRANSPARENT, palette.cardPressedBg, 0f)
            setOnClickListener { dialog.dismiss() }
        }
        val confirmBtn = TextView(context).apply {
            text = confirmText
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(confirmColor)
            gravity = Gravity.CENTER
            background = createRippleLikeBg(context, Color.TRANSPARENT, palette.cardPressedBg, 0f)
            setOnClickListener {
                dialog.dismiss()
                onConfirm()
            }
        }
        btnRow.addView(cancelBtn, LinearLayout.LayoutParams(0, dp(context, 50), 1f))
        btnRow.addView(View(context).apply {
            setBackgroundColor(palette.divider)
        }, LinearLayout.LayoutParams(1, dp(context, 50)))
        btnRow.addView(confirmBtn, LinearLayout.LayoutParams(0, dp(context, 50), 1f))
        card.addView(btnRow)

        dialog.setContentView(card)
        dialog.window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            val width = (context.resources.displayMetrics.widthPixels * 0.82f).roundToInt()
            setLayout(width, WindowManager.LayoutParams.WRAP_CONTENT)
        }
        dialog.show()
    }

    private fun addSectionTitle(
        context: Context,
        parent: LinearLayout,
        palette: ThemePalette,
        title: String
    ) {
        parent.addView(TextView(context).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(palette.textSection)
            setPadding(dp(context, 4), dp(context, 14), dp(context, 4), dp(context, 8))
        })
    }

    private fun createCardGroup(context: Context, palette: ThemePalette): LinearLayout {
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            clipToOutline = true
            background = GradientDrawable().apply {
                setColor(palette.cardBg)
                cornerRadius = dp(context, 12).toFloat()
            }
        }
    }

    private fun addDivider(context: Context, parent: LinearLayout, palette: ThemePalette) {
        val divider = View(context).apply {
            setBackgroundColor(palette.divider)
        }
        val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply {
            leftMargin = dp(context, 16)
            rightMargin = dp(context, 16)
        }
        parent.addView(divider, lp)
    }

    private fun addFloatSliderRow(
        context: Context,
        parent: LinearLayout,
        palette: ThemePalette,
        prefs: SharedPreferences,
        refreshers: MutableList<() -> Unit>,
        onChanged: () -> Unit,
        title: String,
        desc: String?,
        key: String,
        defaultVal: Float,
        min: Float,
        max: Float,
        step: Float,
        unit: String
    ): DependencyItem {
        val steps = ((max - min) / step).roundToInt()
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 16), dp(context, 13), dp(context, 16), dp(context, 10))
        }

        val topRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val titleView = TextView(context).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            setTextColor(palette.textPrimary)
        }
        val valueView = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(palette.accentText)
            gravity = Gravity.END
        }
        topRow.addView(titleView, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        topRow.addView(valueView, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { leftMargin = dp(context, 8) })
        row.addView(topRow)

        if (!desc.isNullOrEmpty()) {
            row.addView(TextView(context).apply {
                text = desc
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTextColor(palette.textSecondary)
                setPadding(0, dp(context, 2), 0, 0)
            })
        }

        val seekBar = SeekBar(context).apply {
            this.max = steps
            splitTrack = false
            progressDrawable = createSliderTrackDrawable(context, palette)
            thumb = createSliderThumbDrawable(context, palette)
            thumbOffset = dp(context, 10)
            setPadding(dp(context, 10), dp(context, 10), dp(context, 10), dp(context, 4))
        }

        fun updateValueText(v: Float) {
            val formatted = if (step >= 1.0f) "${v.roundToInt()}" else String.format(Locale.US, "%.1f", v)
            valueView.text = "$formatted $unit"
        }

        fun syncFromPrefs() {
            val cur = prefs.getFloat(key, defaultVal).coerceIn(min, max)
            val progress = ((cur - min) / step).roundToInt().coerceIn(0, steps)
            seekBar.progress = progress
            updateValueText(min + progress * step)
        }

        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                val value = min + progress * step
                updateValueText(value)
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
        row.addView(seekBar, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(context, 4) })

        parent.addView(row)

        return object : DependencyItem {
            override fun setItemEnabled(enabled: Boolean) {
                seekBar.isEnabled = enabled
                row.alpha = if (enabled) 1.0f else 0.42f
            }
        }
    }

    private fun addSwitchRow(
        context: Context,
        parent: LinearLayout,
        palette: ThemePalette,
        prefs: SharedPreferences,
        refreshers: MutableList<() -> Unit>,
        onChanged: () -> Unit,
        title: String,
        desc: String?,
        key: String,
        defaultVal: Boolean
    ) {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = createRippleLikeBg(context, Color.TRANSPARENT, palette.cardPressedBg, 0f)
            setPadding(dp(context, 16), dp(context, 13), dp(context, 16), dp(context, 13))
        }

        val textCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        textCol.addView(TextView(context).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            setTextColor(palette.textPrimary)
        })
        if (!desc.isNullOrEmpty()) {
            textCol.addView(TextView(context).apply {
                text = desc
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTextColor(palette.textSecondary)
                setPadding(0, dp(context, 2), 0, 0)
            })
        }
        row.addView(textCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            rightMargin = dp(context, 12)
        })

        val switchView = WeChatSwitch(context, palette)
        row.addView(switchView, LinearLayout.LayoutParams(dp(context, 48), dp(context, 28)))

        fun syncFromPrefs() {
            switchView.setChecked(prefs.getBoolean(key, defaultVal), animate = false)
        }

        val toggleAction = {
            val next = !switchView.isChecked
            switchView.setChecked(next, animate = true)
            prefs.edit().putBoolean(key, next).apply()
            onChanged()
        }
        row.setOnClickListener { toggleAction() }
        switchView.setOnClickListener { toggleAction() }

        syncFromPrefs()
        refreshers.add(::syncFromPrefs)
        parent.addView(row)
    }

    private fun addActionRow(
        context: Context,
        parent: LinearLayout,
        palette: ThemePalette,
        title: String,
        valueText: String,
        valueColor: Int,
        onClick: () -> Unit
    ) {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = createRippleLikeBg(context, Color.TRANSPARENT, palette.cardPressedBg, 0f)
            setPadding(dp(context, 16), dp(context, 15), dp(context, 16), dp(context, 15))
            setOnClickListener { onClick() }
        }
        row.addView(TextView(context).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            setTextColor(palette.textPrimary)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(TextView(context).apply {
            text = "$valueText  ›"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(valueColor)
        })
        parent.addView(row)
    }

    private fun addCenterActionRow(
        context: Context,
        parent: LinearLayout,
        palette: ThemePalette,
        title: String,
        textColor: Int,
        onClick: () -> Unit
    ) {
        val row = TextView(context).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(textColor)
            gravity = Gravity.CENTER
            background = createRippleLikeBg(context, Color.TRANSPARENT, palette.cardPressedBg, 0f)
            setPadding(dp(context, 16), dp(context, 15), dp(context, 16), dp(context, 15))
            setOnClickListener { onClick() }
        }
        parent.addView(row, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))
    }

    private fun createSliderTrackDrawable(context: Context, palette: ThemePalette): LayerDrawable {
        val heightPx = dp(context, 4)
        val radiusPx = dp(context, 2).toFloat()
        val bg = GradientDrawable().apply {
            setColor(palette.sliderTrackBg)
            cornerRadius = radiusPx
            setSize(-1, heightPx)
        }
        val progress = GradientDrawable().apply {
            setColor(palette.accent)
            cornerRadius = radiusPx
            setSize(-1, heightPx)
        }
        val clip = android.graphics.drawable.ClipDrawable(progress, Gravity.START, android.graphics.drawable.ClipDrawable.HORIZONTAL)
        val layer = LayerDrawable(arrayOf(bg, clip))
        layer.setId(0, android.R.id.background)
        layer.setId(1, android.R.id.progress)
        return layer
    }

    private fun createSliderThumbDrawable(context: Context, palette: ThemePalette): GradientDrawable {
        val size = dp(context, 20)
        return GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.WHITE)
            setStroke(dp(context, 1), palette.thumbStroke)
            setSize(size, size)
        }
    }

    private fun createRippleLikeBg(
        context: Context,
        normalColor: Int,
        pressedColor: Int,
        radiusPx: Float
    ): StateListDrawable {
        val pressed = GradientDrawable().apply {
            setColor(pressedColor)
            cornerRadius = radiusPx
        }
        val normal = GradientDrawable().apply {
            setColor(normalColor)
            cornerRadius = radiusPx
        }
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), pressed)
            addState(intArrayOf(), normal)
        }
    }

    private class WeChatSwitch(
        context: Context,
        private val palette: ThemePalette
    ) : View(context) {
        var isChecked: Boolean = false
            private set

        private var thumbFraction: Float = 0f
        private var animator: ValueAnimator? = null
        private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            setShadowLayer(dp(context, 2).toFloat(), 0f, dp(context, 1).toFloat(), Color.parseColor("#28000000"))
        }
        private val trackRect = RectF()

        init {
            setLayerType(LAYER_TYPE_SOFTWARE, null)
        }

        fun setChecked(checked: Boolean, animate: Boolean) {
            if (isChecked == checked && !animate) {
                thumbFraction = if (checked) 1f else 0f
                invalidate()
                return
            }
            isChecked = checked
            animator?.cancel()
            val target = if (checked) 1f else 0f
            if (!animate) {
                thumbFraction = target
                invalidate()
                return
            }
            animator = ValueAnimator.ofFloat(thumbFraction, target).apply {
                duration = 180L
                interpolator = DecelerateInterpolator()
                addUpdateListener {
                    thumbFraction = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            val radius = h / 2f
            trackRect.set(0f, 0f, w, h)
            trackPaint.color = blendColor(palette.trackOff, palette.accent, thumbFraction)
            canvas.drawRoundRect(trackRect, radius, radius, trackPaint)

            val padding = dp(context, 3).toFloat()
            val thumbRadius = (h - padding * 2f) / 2f
            val startX = padding + thumbRadius
            val endX = w - padding - thumbRadius
            val cx = startX + (endX - startX) * thumbFraction
            val cy = h / 2f
            canvas.drawCircle(cx, cy, thumbRadius, thumbPaint)
        }

        private fun blendColor(from: Int, to: Int, ratio: Float): Int {
            val r = ratio.coerceIn(0f, 1f)
            val a = (Color.alpha(from) + (Color.alpha(to) - Color.alpha(from)) * r).roundToInt()
            val red = (Color.red(from) + (Color.red(to) - Color.red(from)) * r).roundToInt()
            val green = (Color.green(from) + (Color.green(to) - Color.green(from)) * r).roundToInt()
            val blue = (Color.blue(from) + (Color.blue(to) - Color.blue(from)) * r).roundToInt()
            return Color.argb(a, red, green, blue)
        }
    }

    private class BackArrowView(context: Context, strokeColor: Int) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = strokeColor
            style = Paint.Style.STROKE
            strokeWidth = dp(context, 2).toFloat()
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width / 2f
            val cy = height / 2f
            val size = dp(context, 6).toFloat()
            canvas.drawLine(cx + size * 0.4f, cy - size, cx - size * 0.6f, cy, paint)
            canvas.drawLine(cx - size * 0.6f, cy, cx + size * 0.4f, cy + size, paint)
        }
    }

    private fun dp(context: Context, v: Int): Int =
        (v * context.resources.displayMetrics.density).roundToInt()
}
