package com.beta.wetypecursorfix

import android.app.Activity
import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface
import org.luckypray.dexkit.DexKitBridge
import java.lang.ref.WeakReference
import java.lang.reflect.Field
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

class MainHook : XposedModule() {

    companion object {
        private const val TARGET_PKG = ModuleConfig.TARGET_PKG
        private const val TAG = "WeTypeCursorFix"
        private const val DEX_CACHE_PREF = "wetype_cursor_fix_dex_cache_v2"
        private const val ENTRY_TAG = "wetype_cursor_fix_entry"

        private val SETTING_ACTIVITIES = setOf(
            "com.tencent.wetype.plugin.hld.reactnative.activity.ImeMainSettingActivity",
            "com.tencent.wetype.plugin.hld.ui.HldSettingsInputUI"
        )
    }

    private data class ResolvedTargets(
        val utilsClass: String,
        val triggerMethod: String,
        val stepMethod: String,
        val vertTriggerMethod: String,
        val dpConvertClass: String,
        val dpConvertMethod: String,
        val listenerClass: String,
        val moveMethod: String,
        val edgeMethod: String,
        val lastXField: String,
        val remainderXField: String,
        val lastYField: String,
        val remainderYField: String,
        val vertTimeField: String,
        val anchorViewField: String
    )

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var receiverRegistered = false

    @Volatile
    private var hooksInstalled = false

    @Volatile
    private var hookedApkPath: String = ""

    @Volatile
    private var hookedListenerCls: Class<*>? = null

    @Volatile
    private var pendingOpenDialog = false

    @Volatile
    private var currentSettingActivity: WeakReference<Activity>? = null

    @Volatile
    private var smoothedVelocityMmS = 0.0f

    @Volatile
    private var windowStartTimeMs = 0L

    @Volatile
    private var windowAccumDx = 0

    @Volatile
    private var lastMoveTimeMs = 0L

    @Volatile
    private var lastVibrateTimeMs = 0L

    private val inMoveMethod = ThreadLocal.withInitial { false }

    override fun onModuleLoaded(param: XposedModuleInterface.ModuleLoadedParam) {
        log(Log.INFO, TAG, "Modern API ${getApiVersion()} loaded in ${param.processName}")
    }

    override fun onPackageReady(param: XposedModuleInterface.PackageReadyParam) {
        if (param.packageName != TARGET_PKG) return
        log(Log.INFO, TAG, "onPackageReady: ${param.packageName}")

        hookApplicationLifecycle()
        hookSettingsActivities()

        hookedApkPath = param.applicationInfo.sourceDir
        runCatching {
            installTargetHooks(param.classLoader, hookedApkPath)
        }.onFailure {
            log(Log.ERROR, TAG, "installTargetHooks in onPackageReady failed", it)
        }
    }

    private fun hookApplicationLifecycle() {
        runCatching {
            val attachMethod = Application::class.java.getDeclaredMethod("attach", Context::class.java)
            hook(attachMethod).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { chain ->
                val result = chain.proceed()
                captureAppContext(chain.thisObject as? Context ?: chain.getArg(0) as? Context)
                result
            }
            val onCreateMethod = Application::class.java.getDeclaredMethod("onCreate")
            hook(onCreateMethod).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { chain ->
                val result = chain.proceed()
                captureAppContext(chain.thisObject as? Context)
                result
            }
        }.onFailure {
            log(Log.ERROR, TAG, "hookApplicationLifecycle failed", it)
        }
    }

    private fun hookSettingsActivities() {
        runCatching {
            val onPostCreate = Activity::class.java.getDeclaredMethod("onPostCreate", Bundle::class.java)
            hook(onPostCreate).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { chain ->
                val result = chain.proceed()
                val activity = chain.thisObject as? Activity
                if (activity != null && activity.javaClass.name in SETTING_ACTIVITIES) {
                    injectSettingsEntry(activity)
                }
                result
            }

            val onResume = Activity::class.java.getDeclaredMethod("onResume")
            hook(onResume).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { chain ->
                val result = chain.proceed()
                val activity = chain.thisObject as? Activity
                if (activity != null && activity.javaClass.name in SETTING_ACTIVITIES) {
                    currentSettingActivity = WeakReference(activity)
                    if (pendingOpenDialog) {
                        pendingOpenDialog = false
                        activity.window?.decorView?.post { openEmbeddedSettings(activity) }
                    }
                }
                result
            }

            val onPause = Activity::class.java.getDeclaredMethod("onPause")
            hook(onPause).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { chain ->
                val activity = chain.thisObject as? Activity
                if (activity != null && currentSettingActivity?.get() === activity) {
                    currentSettingActivity = null
                }
                chain.proceed()
            }
        }.onFailure {
            log(Log.ERROR, TAG, "hookSettingsActivities failed", it)
        }
    }

    private fun openEmbeddedSettings(activity: Activity) {
        if (activity.isFinishing || activity.isDestroyed) return
        val ctx = appContext ?: activity.applicationContext ?: activity
        val prefs = ctx.getSharedPreferences(ModuleConfig.PREF_FILE, Context.MODE_PRIVATE)
        SettingsUi.showEmbeddedDialog(activity, prefs) {
            ModuleConfig.loadFromPrefs(prefs)
        }
    }

    private fun injectSettingsEntry(activity: Activity) {
        val decor = activity.window?.decorView as? ViewGroup ?: return
        if (decor.findViewWithTag<View>(ENTRY_TAG) != null) return

        val density = activity.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).roundToInt()
        val isDark = (activity.resources.configuration.uiMode and
            Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

        val bgColor = if (isDark) Color.parseColor("#E6232323") else Color.parseColor("#F2FFFFFF")
        val strokeColor = if (isDark) Color.parseColor("#33FFFFFF") else Color.parseColor("#18000000")
        val textColor = if (isDark) Color.parseColor("#E6E6E6") else Color.parseColor("#191919")
        val accentColor = Color.parseColor("#23C891")

        val entryView = LinearLayout(activity).apply {
            tag = ENTRY_TAG
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(14), dp(8))
            elevation = dp(4).toFloat()
            background = GradientDrawable().apply {
                setColor(bgColor)
                cornerRadius = dp(18).toFloat()
                setStroke(1, strokeColor)
            }
            addView(View(activity).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(accentColor)
                }
            }, LinearLayout.LayoutParams(dp(7), dp(7)).apply {
                rightMargin = dp(7)
            })
            addView(TextView(activity).apply {
                text = "光标调节"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTextColor(textColor)
            })
            setOnClickListener {
                openEmbeddedSettings(activity)
            }
        }

        val lp = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.END
        ).apply {
            rightMargin = dp(16)
            bottomMargin = dp(28)
        }
        decor.addView(entryView, lp)
    }

    private fun captureAppContext(ctx: Context?) {
        if (ctx == null) return
        val app = ctx.applicationContext ?: ctx
        appContext = app
        ModuleConfig.loadFromPrefs(app.getSharedPreferences(ModuleConfig.PREF_FILE, Context.MODE_PRIVATE))

        val curCl = app.classLoader
        if (curCl != null && hookedApkPath.isNotEmpty()) {
            runCatching {
                val targets = resolveTargetsWithFallback(hookedApkPath)
                val currentListenerCls = curCl.loadClass(targets.listenerClass)
                if (!hooksInstalled || currentListenerCls !== hookedListenerCls) {
                    log(Log.INFO, TAG, "Re-installing hooks on post-attach ClassLoader: $curCl")
                    hooksInstalled = false
                    installTargetHooks(curCl, hookedApkPath)
                }
            }
        }

        if (!receiverRegistered) {
            synchronized(this) {
                if (!receiverRegistered) {
                    val receiver = object : BroadcastReceiver() {
                        override fun onReceive(context: Context, intent: Intent) {
                            when (intent.action) {
                                ModuleConfig.ACTION_UPDATE_CONFIG -> {
                                    ModuleConfig.applyIntent(context, intent)
                                    log(Log.INFO, TAG, "Config updated via broadcast: ${ModuleConfig.current()}")
                                }
                                ModuleConfig.ACTION_OPEN_SETTINGS -> {
                                    val active = currentSettingActivity?.get()
                                    if (active != null && !active.isFinishing && !active.isDestroyed) {
                                        pendingOpenDialog = false
                                        active.window?.decorView?.post { openEmbeddedSettings(active) }
                                    } else {
                                        pendingOpenDialog = true
                                    }
                                }
                            }
                        }
                    }
                    val filter = IntentFilter().apply {
                        addAction(ModuleConfig.ACTION_UPDATE_CONFIG)
                        addAction(ModuleConfig.ACTION_OPEN_SETTINGS)
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        app.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
                    } else {
                        @Suppress("UnspecifiedRegisterReceiverFlag")
                        app.registerReceiver(receiver, filter)
                    }
                    receiverRegistered = true
                }
            }
        }
    }

    @Synchronized
    private fun installTargetHooks(classLoader: ClassLoader, apkPath: String) {
        if (hooksInstalled) return
        val targets = resolveTargetsWithFallback(apkPath)
        log(Log.INFO, TAG, "Resolved targets: $targets")

        val utilsCls = classLoader.loadClass(targets.utilsClass)
        val dpConvertCls = classLoader.loadClass(targets.dpConvertClass)
        val listenerCls = classLoader.loadClass(targets.listenerClass)

        val triggerM = utilsCls.getDeclaredMethod(targets.triggerMethod).apply { isAccessible = true }
        val stepM = utilsCls.getDeclaredMethod(targets.stepMethod).apply { isAccessible = true }
        val vertTriggerM = utilsCls.getDeclaredMethod(targets.vertTriggerMethod).apply { isAccessible = true }
        val dpConvertM = dpConvertCls.getDeclaredMethod(targets.dpConvertMethod, Int::class.javaPrimitiveType)
            .apply { isAccessible = true }
        val moveM = listenerCls.getDeclaredMethod(
            targets.moveMethod,
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType
        ).apply { isAccessible = true }
        val edgeM = listenerCls.getDeclaredMethod(
            targets.edgeMethod,
            Int::class.javaPrimitiveType
        ).apply { isAccessible = true }

        val lastXField: Field = listenerCls.getDeclaredField(targets.lastXField).apply { isAccessible = true }
        val remXField: Field = listenerCls.getDeclaredField(targets.remainderXField).apply { isAccessible = true }
        val lastYField: Field = listenerCls.getDeclaredField(targets.lastYField).apply { isAccessible = true }
        val remYField: Field = listenerCls.getDeclaredField(targets.remainderYField).apply { isAccessible = true }
        val vertTimeField: Field = listenerCls.getDeclaredField(targets.vertTimeField).apply { isAccessible = true }
        val anchorField: Field = listenerCls.getDeclaredField(targets.anchorViewField).apply { isAccessible = true }

        // 1. Horizontal trigger threshold Y0()
        hook(triggerM).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { chain ->
            val ctx = appContext ?: return@intercept chain.proceed()
            val cfg = ModuleConfig.current()
            mmToPx(ctx, cfg.triggerMm).toInt().coerceAtLeast(1)
        }

        // 2. Horizontal step size Z0()
        hook(stepM).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { chain ->
            val ctx = appContext ?: return@intercept chain.proceed()
            val cfg = ModuleConfig.current()
            val stepMm = computeDynamicStepMm(smoothedVelocityMmS, cfg)
            mmToPx(ctx, stepMm).toInt().coerceAtLeast(1)
        }

        // 3. Vertical trigger threshold X0()
        hook(vertTriggerM).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { chain ->
            val ctx = appContext ?: return@intercept chain.proceed()
            val cfg = ModuleConfig.current()
            mmToPx(ctx, cfg.vertTriggerMm).toInt().coerceAtLeast(1)
        }

        // 4. Vertical line step override (only active while inside e.h())
        hook(dpConvertM).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { chain ->
            if (inMoveMethod.get() == true) {
                val ctx = appContext
                if (ctx != null) {
                    val cfg = ModuleConfig.current()
                    // e.h() multiplies this return value by 1.3; divide by 1.3 so final threshold == vertStepMm
                    return@intercept (mmToPx(ctx, cfg.vertStepMm) / 1.3f).toInt().coerceAtLeast(1)
                }
            }
            chain.proceed()
        }

        // 5. Move handler e.h(rawX, ..., rawY, ...)
        hook(moveM).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { chain ->
            val rawX = chain.getArg(0) as Int
            val rawY = chain.getArg(2) as Int
            val lastX = lastXField.getInt(null)
            val remX = remXField.getInt(null)
            val lastY = lastYField.getInt(null)
            val remY = remYField.getInt(null)
            val dx = rawX - lastX
            val dy = rawY - lastY

            val now = SystemClock.uptimeMillis()
            val dtSinceLast = now - lastMoveTimeMs
            if (lastMoveTimeMs == 0L || dtSinceLast > 150L) {
                smoothedVelocityMmS = 0.0f
                windowStartTimeMs = now
                windowAccumDx = abs(dx)
            } else {
                windowAccumDx += abs(dx)
                val windowDt = now - windowStartTimeMs
                if (windowDt >= 8L) {
                    val ctx = appContext
                    if (ctx != null) {
                        val pxPerMm = mmToPx(ctx, 1.0f).coerceAtLeast(1.0f)
                        val instantMmS = (windowAccumDx / pxPerMm) / (windowDt / 1000.0f)
                        smoothedVelocityMmS = if (instantMmS >= smoothedVelocityMmS) {
                            smoothedVelocityMmS * 0.2f + instantMmS * 0.8f
                        } else {
                            smoothedVelocityMmS * 0.7f + instantMmS * 0.3f
                        }
                    }
                    windowStartTimeMs = now
                    windowAccumDx = 0
                }
            }
            lastMoveTimeMs = now

            val cfg = ModuleConfig.current()
            if (cfg.clearRemainder) {
                if ((dx > 0 && remX < 0) || (dx < 0 && remX > 0)) {
                    remXField.setInt(null, 0)
                }
                if ((dy > 0 && remY < 0) || (dy < 0 && remY > 0)) {
                    remYField.setInt(null, 0)
                }
            }

            // Remove 100ms vertical cooldown by clearing lastVertMoveTime (e.i) before e.h()
            vertTimeField.setLong(null, 0L)

            val preTotalDx = dx + remXField.getInt(null)

            inMoveMethod.set(true)
            val result = try {
                chain.proceed()
            } finally {
                inMoveMethod.set(false)
            }

            if (cfg.vibrateOnMove) {
                val postRemX = remXField.getInt(null)
                val postLastX = lastXField.getInt(null)
                val movedHoriz = preTotalDx != postRemX ||
                    (rawX != lastX && postLastX == rawX && postRemX == 0 && preTotalDx == rawX - lastX)
                val movedVert = vertTimeField.getLong(null) != 0L
                if (movedHoriz || movedVert) {
                    val anchorView = anchorField.get(null) as? View
                    val ctx = anchorView?.context ?: appContext
                    if (ctx != null) {
                        triggerVibrate(ctx, anchorView, cfg.vibrateMs)
                    }
                }
            }
            result
        }

        // 6. Edge auto-repeat e.q(rawX)
        hook(edgeM).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { chain ->
            val rawX = chain.getArg(0) as Int
            val anchorView = anchorField.get(null) as? View ?: return@intercept chain.proceed()
            val width = anchorView.width
            if (width <= 0) return@intercept chain.proceed()

            val loc = IntArray(2)
            anchorView.getLocationOnScreen(loc)
            val left = loc[0]
            val right = left + width

            val ctx = anchorView.context ?: appContext ?: return@intercept chain.proceed()
            val cfg = ModuleConfig.current()
            val screenWidth = ctx.resources.displayMetrics.widthPixels
            val edgeMargin = minOf(mmToPx(ctx, cfg.edgeMarginMm), width * 0.15f)

            val mappedX = when {
                rawX < left + edgeMargin -> 0
                rawX > right - edgeMargin -> screenWidth
                else -> screenWidth / 2
            }
            chain.proceed(arrayOf(mappedX))
        }

        hookedListenerCls = listenerCls
        hooksInstalled = true
        log(Log.INFO, TAG, "All 6 hooks installed successfully on $classLoader")
    }

    private fun computeDynamicStepMm(velocityMmS: Float, cfg: ModuleConfig.Snapshot): Float {
        if (!cfg.variableSpeed) return cfg.stepSlowMm
        if (velocityMmS <= cfg.velSlowMmS) return cfg.stepSlowMm
        if (velocityMmS >= cfg.velFastMmS) return cfg.stepFastMm
        val t = ((velocityMmS - cfg.velSlowMmS) / (cfg.velFastMmS - cfg.velSlowMmS)).toDouble()
        val curved = t.pow(1.5).toFloat()
        return cfg.stepSlowMm + (cfg.stepFastMm - cfg.stepSlowMm) * curved
    }

    @Suppress("DEPRECATION")
    private fun triggerVibrate(context: Context, view: View?, durationMs: Long) {
        val now = SystemClock.uptimeMillis()
        if (now - lastVibrateTimeMs < 18L) return
        lastVibrateTimeMs = now

        runCatching {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            if (vibrator != null && vibrator.hasVibrator()) {
                vibrator.vibrate(VibrationEffect.createOneShot(durationMs, VibrationEffect.DEFAULT_AMPLITUDE))
                return
            }
        }
        view?.performHapticFeedback(
            HapticFeedbackConstants.CLOCK_TICK,
            HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING
        )
    }

    private fun mmToPx(context: Context, mm: Float): Float {
        val dm = context.resources.displayMetrics
        return if (dm.xdpi in 100.0f..800.0f) {
            TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_MM, mm, dm)
        } else {
            TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, mm * (160.0f / 25.4f), dm)
        }
    }

    private fun resolveTargetsWithFallback(apkPath: String): ResolvedTargets {
        val fallback402 = ResolvedTargets(
            utilsClass = "com.tencent.wetype.plugin.hld.utils.l1",
            triggerMethod = "Y0",
            stepMethod = "Z0",
            vertTriggerMethod = "X0",
            dpConvertClass = "com.tencent.wetype.plugin.hld.utils.p1",
            dpConvertMethod = "g0",
            listenerClass = "com.tencent.wetype.plugin.hld.key.e",
            moveMethod = "h",
            edgeMethod = "q",
            lastXField = "g",
            remainderXField = "j",
            lastYField = "h",
            remainderYField = "k",
            vertTimeField = "i",
            anchorViewField = "d"
        )
        return runCatching {
            resolveTargets(apkPath) ?: fallback402
        }.onFailure {
            log(Log.WARN, TAG, "DexKit resolve failed, using 4.0.2 fallback: ${it.message}")
        }.getOrDefault(fallback402)
    }

    private fun resolveTargets(apkPath: String): ResolvedTargets? {
        val ctx = appContext
        val prefs = ctx?.getSharedPreferences(DEX_CACHE_PREF, Context.MODE_PRIVATE)
        val verCode = if (ctx != null) {
            runCatching {
                ctx.packageManager.getPackageInfo(ctx.packageName, 0).longVersionCode
            }.getOrDefault(-1L)
        } else -1L

        if (prefs != null && verCode != -1L && prefs.getLong("ver", -2L) == verCode) {
            val u = prefs.getString("utilsClass", null)
            val t = prefs.getString("triggerMethod", null)
            val s = prefs.getString("stepMethod", null)
            val vt = prefs.getString("vertTriggerMethod", null)
            val dc = prefs.getString("dpConvertClass", null)
            val dm = prefs.getString("dpConvertMethod", null)
            val l = prefs.getString("listenerClass", null)
            val m = prefs.getString("moveMethod", null)
            val e = prefs.getString("edgeMethod", null)
            val lx = prefs.getString("lastXField", null)
            val rx = prefs.getString("remainderXField", null)
            val ly = prefs.getString("lastYField", null)
            val ry = prefs.getString("remainderYField", null)
            val vtf = prefs.getString("vertTimeField", null)
            val av = prefs.getString("anchorViewField", null)
            if (u != null && t != null && s != null && vt != null && dc != null && dm != null &&
                l != null && m != null && e != null && lx != null && rx != null && ly != null && ry != null && vtf != null && av != null
            ) {
                return ResolvedTargets(u, t, s, vt, dc, dm, l, m, e, lx, rx, ly, ry, vtf, av)
            }
        }

        System.loadLibrary("dexkit")
        DexKitBridge.create(apkPath).use { bridge ->
            val triggerM = bridge.findMethod {
                matcher { usingStrings("getPercent20ScreenWidth ") }
            }.singleOrNull() ?: return null

            val stepM = bridge.findMethod {
                matcher { usingStrings("getPercent5ScreenWidth ") }
            }.singleOrNull() ?: return null

            val vertTriggerM = bridge.findMethod {
                matcher { usingStrings("getMoveMinYDistance ") }
            }.singleOrNull() ?: return null

            val dpConvertM = vertTriggerM.invokes
                .firstOrNull { it.paramCount == 1 && it.returnTypeName == "int" && it.paramTypeNames.firstOrNull() == "int" }
                ?: return null

            val listenerCls = bridge.findClass {
                matcher {
                    usingStrings("WxIme.ImeKeyboardMoveCursorListener")
                    addMethod {
                        paramTypes("int", "int", "int", "int")
                        returnType("void")
                    }
                }
            }.singleOrNull() ?: return null

            val moveM = listenerCls.findMethod {
                matcher {
                    paramTypes("int", "int", "int", "int")
                    returnType("void")
                }
            }.singleOrNull() ?: return null

            val edgeM = listenerCls.findMethod {
                matcher {
                    paramTypes("int")
                    returnType("boolean")
                }
            }.singleOrNull() ?: return null

            val intFields = moveM.usingFields
                .map { it.field }
                .filter { it.declaredClassName == listenerCls.name && it.typeName == "int" }
                .distinctBy { it.name }
            if (intFields.size < 4) return null

            val vertTimeF = moveM.usingFields
                .map { it.field }
                .firstOrNull { it.declaredClassName == listenerCls.name && it.typeName == "long" }
                ?: return null

            val resetM = listenerCls.findMethod {
                matcher { usingStrings("reset mAnchorView:") }
            }.singleOrNull() ?: return null
            val anchorField = resetM.usingFields
                .map { it.field }
                .firstOrNull { it.declaredClassName == listenerCls.name && it.typeName == "android.view.View" }
                ?: return null

            val resolved = ResolvedTargets(
                utilsClass = triggerM.declaredClassName,
                triggerMethod = triggerM.name,
                stepMethod = stepM.name,
                vertTriggerMethod = vertTriggerM.name,
                dpConvertClass = dpConvertM.declaredClassName,
                dpConvertMethod = dpConvertM.name,
                listenerClass = listenerCls.name,
                moveMethod = moveM.name,
                edgeMethod = edgeM.name,
                lastXField = intFields[0].name,
                remainderXField = intFields[1].name,
                lastYField = intFields[2].name,
                remainderYField = intFields[3].name,
                vertTimeField = vertTimeF.name,
                anchorViewField = anchorField.name
            )

            prefs?.edit()
                ?.putLong("ver", verCode)
                ?.putString("utilsClass", resolved.utilsClass)
                ?.putString("triggerMethod", resolved.triggerMethod)
                ?.putString("stepMethod", resolved.stepMethod)
                ?.putString("vertTriggerMethod", resolved.vertTriggerMethod)
                ?.putString("dpConvertClass", resolved.dpConvertClass)
                ?.putString("dpConvertMethod", resolved.dpConvertMethod)
                ?.putString("listenerClass", resolved.listenerClass)
                ?.putString("moveMethod", resolved.moveMethod)
                ?.putString("edgeMethod", resolved.edgeMethod)
                ?.putString("lastXField", resolved.lastXField)
                ?.putString("remainderXField", resolved.remainderXField)
                ?.putString("lastYField", resolved.lastYField)
                ?.putString("remainderYField", resolved.remainderYField)
                ?.putString("vertTimeField", resolved.vertTimeField)
                ?.putString("anchorViewField", resolved.anchorViewField)
                ?.apply()

            return resolved
        }
    }
}
