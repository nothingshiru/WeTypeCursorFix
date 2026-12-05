package com.beta.wetypecursorfix

import android.app.AndroidAppHelper
import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.TypedValue
import android.view.HapticFeedbackConstants
import android.view.View
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage
import org.luckypray.dexkit.DexKitBridge
import java.lang.reflect.Field
import kotlin.math.abs

class MainHook : IXposedHookLoadPackage {

    companion object {
        private const val TARGET_PKG = "com.tencent.wetype"
        private const val TAG = "WeTypeCursorFix"
        private const val PREF_NAME = "wetype_cursor_fix_dex_cache"
    }

    private data class ResolvedTargets(
        val utilsClass: String,
        val triggerMethod: String,
        val stepMethod: String,
        val listenerClass: String,
        val moveMethod: String,
        val edgeMethod: String,
        val lastXField: String,
        val remainderXField: String,
        val anchorViewField: String
    )

    @Volatile
    private var smoothedVelocityMmS = 0.0f

    @Volatile
    private var windowStartTimeMs = 0L

    @Volatile
    private var windowAccumDx = 0

    @Volatile
    private var lastMoveTimeMs = 0L

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        if (lpparam.packageName != TARGET_PKG) return
        XposedBridge.log("$TAG: handleLoadPackage pkg=${lpparam.packageName} proc=${lpparam.processName}")

        val ok = runCatching {
            initHooks(lpparam.classLoader, lpparam.appInfo.sourceDir)
            true
        }.onFailure {
            XposedBridge.log("$TAG: direct initHooks failed (${it.javaClass.simpleName}: ${it.message}), will retry on Instrumentation")
        }.getOrDefault(false)

        if (!ok) {
            val instCls = XposedHelpers.findClass("android.app.Instrumentation", lpparam.classLoader)
            XposedBridge.hookAllMethods(instCls, "callApplicationOnCreate", object : XC_MethodHook() {
                private var retried = false
                override fun afterHookedMethod(param: MethodHookParam) {
                    if (retried) return
                    retried = true
                    val app = param.args.firstOrNull() as? Context ?: return
                    runCatching {
                        initHooks(app.classLoader, lpparam.appInfo.sourceDir)
                    }.onFailure {
                        XposedBridge.log("$TAG: retry initHooks failed: ${it.stackTraceToString()}")
                    }
                }
            })
        }
    }

    private fun initHooks(classLoader: ClassLoader, apkPath: String) {
        val targets = resolveTargetsWithFallback(apkPath)
        XposedBridge.log("$TAG: using targets: $targets")

        val utilsCls = XposedHelpers.findClass(targets.utilsClass, classLoader)
        val listenerCls = XposedHelpers.findClass(targets.listenerClass, classLoader)

        val lastXField: Field = listenerCls.getDeclaredField(targets.lastXField).apply { isAccessible = true }
        val remXField: Field = listenerCls.getDeclaredField(targets.remainderXField).apply { isAccessible = true }
        val anchorField: Field = listenerCls.getDeclaredField(targets.anchorViewField).apply { isAccessible = true }

        // 1. Hook trigger threshold Y0() -> configurable physical mm
        XposedHelpers.findAndHookMethod(utilsCls, targets.triggerMethod, object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                val ctx = AndroidAppHelper.currentApplication() ?: return
                val cfg = ModuleConfig.getSnapshot()
                param.result = mmToPx(ctx, cfg.triggerMm).toInt().coerceAtLeast(1)
            }
        })

        // 2. Hook horizontal step Z0() -> configurable slow/fast physical mm/char
        XposedHelpers.findAndHookMethod(utilsCls, targets.stepMethod, object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                val ctx = AndroidAppHelper.currentApplication() ?: return
                val cfg = ModuleConfig.getSnapshot()
                val stepMm = computeDynamicStepMm(smoothedVelocityMmS, cfg)
                param.result = mmToPx(ctx, stepMm).toInt().coerceAtLeast(1)
            }
        })

        // 3. Hook e.h(int rawX, int, int rawY, int) -> track velocity & clear remainderX on reversal
        XposedHelpers.findAndHookMethod(
            listenerCls,
            targets.moveMethod,
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType,
            object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    val rawX = param.args[0] as Int
                    val lastX = lastXField.getInt(null)
                    val remX = remXField.getInt(null)
                    val dx = rawX - lastX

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
                            val ctx = AndroidAppHelper.currentApplication()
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

                    val cfg = ModuleConfig.getSnapshot()
                    if (cfg.clearRemainder && ((dx > 0 && remX < 0) || (dx < 0 && remX > 0))) {
                        remXField.setInt(null, 0)
                    }
                    param.setObjectExtra("preLastX", lastX)
                    param.setObjectExtra("preTotalDx", dx + remXField.getInt(null))
                }

                override fun afterHookedMethod(param: MethodHookParam) {
                    val cfg = ModuleConfig.getSnapshot()
                    if (!cfg.vibrateOnMove) return
                    val rawX = param.args[0] as Int
                    val preLastX = param.getObjectExtra("preLastX") as? Int ?: return
                    val preTotalDx = param.getObjectExtra("preTotalDx") as? Int ?: return
                    val postRemX = remXField.getInt(null)
                    val postLastX = lastXField.getInt(null)
                    if (preTotalDx != postRemX || (rawX != preLastX && postLastX == rawX && postRemX == 0 && preTotalDx == rawX - preLastX)) {
                        val anchorView = anchorField.get(null) as? View
                        val ctx = anchorView?.context ?: AndroidAppHelper.currentApplication()
                        if (ctx != null) {
                            triggerVibrate(ctx, anchorView, cfg.vibrateMs)
                        }
                    }
                }
            }
        )

        // 4. Hook e.q(int rawX) -> remap screen edge check to keyboard View bounds
        XposedHelpers.findAndHookMethod(
            listenerCls,
            targets.edgeMethod,
            Int::class.javaPrimitiveType,
            object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    val rawX = param.args[0] as Int
                    val anchorView = anchorField.get(null) as? View ?: return
                    val width = anchorView.width
                    if (width <= 0) return

                    val loc = IntArray(2)
                    anchorView.getLocationOnScreen(loc)
                    val left = loc[0]
                    val right = left + width

                    val ctx = anchorView.context ?: AndroidAppHelper.currentApplication() ?: return
                    val cfg = ModuleConfig.getSnapshot()
                    val screenWidth = ctx.resources.displayMetrics.widthPixels
                    val edgeMargin = minOf(mmToPx(ctx, cfg.edgeMarginMm), width * 0.15f)

                    param.args[0] = when {
                        rawX < left + edgeMargin -> 0
                        rawX > right - edgeMargin -> screenWidth
                        else -> screenWidth / 2
                    }
                }
            }
        )
        XposedBridge.log("$TAG: all 4 hooks installed successfully")
    }

    private fun computeDynamicStepMm(velocityMmS: Float, cfg: ModuleConfig.Snapshot): Float {
        if (!cfg.variableSpeed) return cfg.stepSlowMm
        if (velocityMmS <= cfg.velSlowMmS) return cfg.stepSlowMm
        if (velocityMmS >= cfg.velFastMmS) return cfg.stepFastMm
        val t = (velocityMmS - cfg.velSlowMmS) / (cfg.velFastMmS - cfg.velSlowMmS)
        // Ease-in curve so slow precision stays steady and fast swipes accelerate noticeably
        val curved = t * t
        return cfg.stepSlowMm + (cfg.stepFastMm - cfg.stepSlowMm) * curved
    }

    @Suppress("DEPRECATION")
    private fun triggerVibrate(context: Context, view: View?, durationMs: Long) {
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
            listenerClass = "com.tencent.wetype.plugin.hld.key.e",
            moveMethod = "h",
            edgeMethod = "q",
            lastXField = "g",
            remainderXField = "j",
            anchorViewField = "d"
        )
        return runCatching {
            resolveTargets(apkPath) ?: fallback402
        }.onFailure {
            XposedBridge.log("$TAG: DexKit resolve failed, using 4.0.2 fallback: ${it.message}")
        }.getOrDefault(fallback402)
    }

    private fun resolveTargets(apkPath: String): ResolvedTargets? {
        val ctx = AndroidAppHelper.currentApplication()
        val prefs = ctx?.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        @Suppress("DEPRECATION")
        val verCode = if (ctx != null) {
            runCatching {
                ctx.packageManager.getPackageInfo(ctx.packageName, 0).longVersionCode
            }.getOrDefault(-1L)
        } else -1L

        if (prefs != null && verCode != -1L && prefs.getLong("ver", -2L) == verCode) {
            val u = prefs.getString("utilsClass", null)
            val t = prefs.getString("triggerMethod", null)
            val s = prefs.getString("stepMethod", null)
            val l = prefs.getString("listenerClass", null)
            val m = prefs.getString("moveMethod", null)
            val e = prefs.getString("edgeMethod", null)
            val lx = prefs.getString("lastXField", null)
            val rx = prefs.getString("remainderXField", null)
            val av = prefs.getString("anchorViewField", null)
            if (u != null && t != null && s != null && l != null && m != null && e != null && lx != null && rx != null && av != null) {
                return ResolvedTargets(u, t, s, l, m, e, lx, rx, av)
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
            if (intFields.size < 2) return null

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
                listenerClass = listenerCls.name,
                moveMethod = moveM.name,
                edgeMethod = edgeM.name,
                lastXField = intFields[0].name,
                remainderXField = intFields[1].name,
                anchorViewField = anchorField.name
            )

            prefs?.edit()
                ?.putLong("ver", verCode)
                ?.putString("utilsClass", resolved.utilsClass)
                ?.putString("triggerMethod", resolved.triggerMethod)
                ?.putString("stepMethod", resolved.stepMethod)
                ?.putString("listenerClass", resolved.listenerClass)
                ?.putString("moveMethod", resolved.moveMethod)
                ?.putString("edgeMethod", resolved.edgeMethod)
                ?.putString("lastXField", resolved.lastXField)
                ?.putString("remainderXField", resolved.remainderXField)
                ?.putString("anchorViewField", resolved.anchorViewField)
                ?.apply()

            return resolved
        }
    }
}
