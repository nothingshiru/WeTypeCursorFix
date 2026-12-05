package com.beta.wetypecursorfix

import android.app.Activity
import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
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
import android.widget.ScrollView
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface
import org.luckypray.dexkit.DexKitBridge
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.roundToInt

class MainHook : XposedModule() {

    companion object {
        private const val TARGET_PKG = ModuleConfig.TARGET_PKG
        private const val TAG = "WeTypeCursorFix"
        private const val DEX_CACHE_PREF = "wetype_cursor_fix_dex_cache_v4"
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
        val anchorViewField: String,
        val vibrateClass: String,
        val vibrateMethod: String,
        val imeServiceClass: String,
        val moveCursorMethod: String,
        val moveLineMethod: String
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
    private var smoothedVelocityMmS = 0.0f

    @Volatile
    private var windowStartTimeMs = 0L

    @Volatile
    private var windowAccumDx = 0

    @Volatile
    private var lastMoveTimeMs = 0L

    @Volatile
    private var lastVibrateTimeMs = 0L

    @Volatile
    private var weTypeVibrateMethod: Method? = null

    @Volatile
    private var weTypeVibrateInstanceField: Field? = null

    @Volatile
    private var weTypeVibrateInstance: Any? = null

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

        fun tryAttach(attempt: Int) {
            if (activity.isFinishing || activity.isDestroyed) return
            if (decor.findViewWithTag<View>(ENTRY_TAG) != null) return

            val scrollView = findFirstScrollView(decor)
            val contentGroup = scrollView?.getChildAt(0) as? ViewGroup
            if (scrollView == null || contentGroup == null || contentGroup.childCount == 0) {
                if (attempt < 25) {
                    decor.postDelayed({ tryAttach(attempt + 1) }, 120L)
                }
                return
            }

            val density = activity.resources.displayMetrics.density
            fun dp(v: Int): Int = (v * density).roundToInt()

            val entryCard = SettingsUi.buildNativeEntryCard(activity) {
                openEmbeddedSettings(activity)
            }.apply {
                tag = ENTRY_TAG
            }

            if (contentGroup is LinearLayout &&
                contentGroup.orientation == LinearLayout.VERTICAL &&
                !contentGroup.javaClass.name.contains("React", ignoreCase = true)
            ) {
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    leftMargin = dp(16)
                    rightMargin = dp(16)
                    topMargin = dp(12)
                    bottomMargin = dp(24)
                }
                contentGroup.addView(entryCard, lp)
                return
            }

            // React Native ReactViewGroup: append at the bottom without triggering Yoga/explicit MeasureSpec assertions
            contentGroup.clipChildren = false
            scrollView.clipChildren = false
            contentGroup.addView(entryCard)

            fun layoutEntryAtBottom() {
                val width = contentGroup.width
                if (width <= 0) return

                var contentBottom = 0
                for (i in 0 until contentGroup.childCount) {
                    val child = contentGroup.getChildAt(i)
                    if (child !== entryCard && child.visibility != View.GONE && child.bottom > contentBottom) {
                        contentBottom = child.bottom
                    }
                }
                if (contentBottom <= 0) return

                val hMargin = dp(16)
                val topGap = dp(12)
                val bottomGap = dp(28)
                val cardWidth = (width - hMargin * 2).coerceAtLeast(1)

                entryCard.measure(
                    View.MeasureSpec.makeMeasureSpec(cardWidth, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
                )
                val cardHeight = entryCard.measuredHeight
                val cardTop = contentBottom + topGap
                val cardBottom = cardTop + cardHeight
                val targetBottom = cardBottom + bottomGap

                if (entryCard.left != hMargin || entryCard.top != cardTop ||
                    entryCard.right != hMargin + cardWidth || entryCard.bottom != cardBottom
                ) {
                    entryCard.layout(hMargin, cardTop, hMargin + cardWidth, cardBottom)
                }
                if (contentGroup.bottom != targetBottom) {
                    contentGroup.bottom = targetBottom
                }
            }

            contentGroup.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                layoutEntryAtBottom()
            }
            contentGroup.post { layoutEntryAtBottom() }
        }

        decor.post { tryAttach(0) }
    }

    private fun findFirstScrollView(root: ViewGroup): ScrollView? {
        for (i in 0 until root.childCount) {
            val child = root.getChildAt(i)
            if (child is ScrollView) return child
            if (child is ViewGroup) {
                val found = findFirstScrollView(child)
                if (found != null) return found
            }
        }
        return null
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
                            if (intent.action == ModuleConfig.ACTION_UPDATE_CONFIG) {
                                ModuleConfig.applyIntent(context, intent)
                                log(Log.INFO, TAG, "Config updated via broadcast: ${ModuleConfig.current()}")
                            }
                        }
                    }
                    val filter = IntentFilter().apply {
                        addAction(ModuleConfig.ACTION_UPDATE_CONFIG)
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
        val moveCursorM = classLoader.loadClass(targets.imeServiceClass)
            .getDeclaredMethod(targets.moveCursorMethod, Int::class.javaPrimitiveType)
            .apply { isAccessible = true }
        val moveLineM = classLoader.loadClass(targets.imeServiceClass)
            .getDeclaredMethod(targets.moveLineMethod, Int::class.javaPrimitiveType)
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

        runCatching {
            val vibrateCls = classLoader.loadClass(targets.vibrateClass)
            val vibrateM = vibrateCls.getDeclaredMethod(targets.vibrateMethod, View::class.java).apply {
                isAccessible = true
            }
            val instanceField = if (Modifier.isStatic(vibrateM.modifiers)) {
                null
            } else {
                vibrateCls.declaredFields
                    .firstOrNull { Modifier.isStatic(it.modifiers) && it.type == vibrateCls }
                    ?.apply { isAccessible = true }
            }
            weTypeVibrateMethod = vibrateM
            weTypeVibrateInstanceField = instanceField
            weTypeVibrateInstance = null
        }.onFailure {
            weTypeVibrateMethod = null
            weTypeVibrateInstanceField = null
            weTypeVibrateInstance = null
            log(Log.WARN, TAG, "Failed to resolve WeType vibrate method, will use fallback: ${it.message}")
        }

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
            if ((dx > 0 && remX < 0) || (dx < 0 && remX > 0)) {
                remXField.setInt(null, 0)
            }
            if ((dy > 0 && remY < 0) || (dy < 0 && remY > 0)) {
                remYField.setInt(null, 0)
            }

            // Remove 100ms vertical cooldown by clearing lastVertMoveTime (e.i) before e.h()
            vertTimeField.setLong(null, 0L)

            inMoveMethod.set(true)
            try {
                chain.proceed()
            } finally {
                inMoveMethod.set(false)
            }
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

        // 7. Actual horizontal cursor movement WxHldService.b0(offset) (covers swipe & edge auto-repeat)
        hook(moveCursorM).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { chain ->
            val offset = chain.getArg(0) as Int
            val result = chain.proceed()
            if (offset != 0) {
                val anchorView = anchorField.get(null) as? View
                if (anchorView != null) {
                    val ctx = anchorView.context ?: appContext
                    if (ctx != null) {
                        triggerVibrate(ctx, anchorView)
                    }
                }
            }
            result
        }

        // 8. Actual vertical cursor movement WxHldService.j0(lineNum)
        hook(moveLineM).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { chain ->
            val lineNum = chain.getArg(0) as Int
            val result = chain.proceed()
            if (lineNum != 0) {
                val anchorView = anchorField.get(null) as? View
                if (anchorView != null) {
                    val ctx = anchorView.context ?: appContext
                    if (ctx != null) {
                        triggerVibrate(ctx, anchorView)
                    }
                }
            }
            result
        }

        hookedListenerCls = listenerCls
        hooksInstalled = true
        log(Log.INFO, TAG, "All 8 hooks installed successfully on $classLoader")
    }

    /**
     * Maps finger velocity to physical step size using a logarithmic speed ratio
     * and quintic smoothstep in sensitivity (chars/mm) space for C1-continuous gain.
     */
    private fun computeDynamicStepMm(velocityMmS: Float, cfg: ModuleConfig.Snapshot): Float {
        if (!cfg.variableSpeed) return cfg.stepSlowMm
        if (velocityMmS <= cfg.velSlowMmS) return cfg.stepSlowMm
        if (velocityMmS >= cfg.velFastMmS) return cfg.stepFastMm
        val logRatio = (ln((velocityMmS / cfg.velSlowMmS).toDouble()) /
            ln((cfg.velFastMmS / cfg.velSlowMmS).toDouble())).coerceIn(0.0, 1.0)
        // Quintic smoothstep: zero slope at both ends avoids sudden take-off or hard-wall cap
        val weight = logRatio * logRatio * logRatio * (10.0 + logRatio * (-15.0 + 6.0 * logRatio))
        val sensSlow = 1.0 / cfg.stepSlowMm
        val sensFast = 1.0 / cfg.stepFastMm
        val sens = sensSlow + (sensFast - sensSlow) * weight
        return (1.0 / sens).toFloat().coerceIn(cfg.stepFastMm, cfg.stepSlowMm)
    }

    @Suppress("DEPRECATION")
    private fun triggerVibrate(context: Context, view: View?) {
        val now = SystemClock.uptimeMillis()
        if (now - lastVibrateTimeMs < 6L) return
        lastVibrateTimeMs = now

        val vibrateM = weTypeVibrateMethod
        if (view != null && vibrateM != null) {
            val invoked = runCatching {
                val instance = if (Modifier.isStatic(vibrateM.modifiers)) {
                    null
                } else {
                    weTypeVibrateInstance ?: weTypeVibrateInstanceField?.get(null)?.also {
                        weTypeVibrateInstance = it
                    }
                }
                if (instance != null || Modifier.isStatic(vibrateM.modifiers)) {
                    if (!view.isHapticFeedbackEnabled) {
                        view.isHapticFeedbackEnabled = true
                    }
                    vibrateM.invoke(instance, view)
                    true
                } else {
                    false
                }
            }.onFailure {
                log(Log.WARN, TAG, "WeType vibrate invoke failed: ${it.message}")
            }.getOrDefault(false)
            if (invoked) return
        }

        runCatching {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            if (vibrator != null && vibrator.hasVibrator()) {
                vibrator.vibrate(VibrationEffect.createOneShot(10L, VibrationEffect.DEFAULT_AMPLITUDE))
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
            anchorViewField = "d",
            vibrateClass = "com.tencent.wetype.plugin.hld.utils.h1",
            vibrateMethod = "n3",
            imeServiceClass = "com.tencent.wetype.plugin.hld.WxHldService",
            moveCursorMethod = "b0",
            moveLineMethod = "j0"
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
            val vc = prefs.getString("vibrateClass", null)
            val vm = prefs.getString("vibrateMethod", null)
            val isc = prefs.getString("imeServiceClass", null)
            val mcm = prefs.getString("moveCursorMethod", null)
            val mlm = prefs.getString("moveLineMethod", null)
            if (u != null && t != null && s != null && vt != null && dc != null && dm != null &&
                l != null && m != null && e != null && lx != null && rx != null && ly != null && ry != null &&
                vtf != null && av != null && vc != null && vm != null && isc != null && mcm != null && mlm != null
            ) {
                return ResolvedTargets(u, t, s, vt, dc, dm, l, m, e, lx, rx, ly, ry, vtf, av, vc, vm, isc, mcm, mlm)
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

            val vibrateM = bridge.findMethod {
                matcher {
                    usingStrings("ime_enable_vibrate_adjust_type", "ime_vibrate_level_setting")
                    paramTypes("android.view.View")
                    returnType("void")
                }
            }.singleOrNull() ?: return null

            val moveCursorM = bridge.findMethod {
                matcher {
                    usingStrings("moveCursor cursorIndex=")
                    paramTypes("int")
                    returnType("void")
                }
            }.singleOrNull() ?: return null

            val moveLineM = bridge.findMethod {
                matcher {
                    usingStrings("moveLine lineNum=")
                    paramTypes("int")
                    returnType("void")
                }
            }.singleOrNull() ?: return null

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
                anchorViewField = anchorField.name,
                vibrateClass = vibrateM.declaredClassName,
                vibrateMethod = vibrateM.name,
                imeServiceClass = moveCursorM.declaredClassName,
                moveCursorMethod = moveCursorM.name,
                moveLineMethod = moveLineM.name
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
                ?.putString("vibrateClass", resolved.vibrateClass)
                ?.putString("vibrateMethod", resolved.vibrateMethod)
                ?.putString("imeServiceClass", resolved.imeServiceClass)
                ?.putString("moveCursorMethod", resolved.moveCursorMethod)
                ?.putString("moveLineMethod", resolved.moveLineMethod)
                ?.apply()

            return resolved
        }
    }
}
