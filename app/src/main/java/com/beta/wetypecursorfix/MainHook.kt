package com.beta.wetypecursorfix

import android.app.AndroidAppHelper
import android.content.Context
import android.os.SystemClock
import android.util.TypedValue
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

        // Ergonomic physical constants (millimeters)
        private const val TRIGGER_MM = 11.0f
        private const val STEP_SLOW_MM = 3.5f
        private const val STEP_FAST_MM = 1.6f
        private const val VELOCITY_SLOW_MM_S = 45.0f
        private const val VELOCITY_FAST_MM_S = 180.0f
        private const val EDGE_MARGIN_MM = 7.0f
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
    private var lastMoveTimeMs = 0L

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        if (lpparam.packageName != TARGET_PKG) return

        val appClass = XposedHelpers.findClass("android.app.Application", lpparam.classLoader)
        XposedBridge.hookAllMethods(appClass, "onCreate", object : XC_MethodHook() {
            private var hooked = false
            override fun afterHookedMethod(param: MethodHookParam) {
                if (hooked) return
                val context = param.thisObject as? Context ?: return
                if (context.packageName != TARGET_PKG) return
                hooked = true
                runCatching {
                    initHooks(context, lpparam.classLoader, lpparam.appInfo.sourceDir)
                }.onFailure {
                    XposedBridge.log("$TAG: initHooks failed: ${it.stackTraceToString()}")
                }
            }
        })
    }

    private fun initHooks(context: Context, classLoader: ClassLoader, apkPath: String) {
        val targets = resolveTargets(context, apkPath) ?: run {
            XposedBridge.log("$TAG: failed to resolve target classes/methods")
            return
        }
        XposedBridge.log("$TAG: resolved targets: $targets")

        val utilsCls = XposedHelpers.findClass(targets.utilsClass, classLoader)
        val listenerCls = XposedHelpers.findClass(targets.listenerClass, classLoader)

        val lastXField: Field = listenerCls.getDeclaredField(targets.lastXField).apply { isAccessible = true }
        val remXField: Field = listenerCls.getDeclaredField(targets.remainderXField).apply { isAccessible = true }
        val anchorField: Field = listenerCls.getDeclaredField(targets.anchorViewField).apply { isAccessible = true }

        // 1. Hook trigger threshold Y0() -> fixed ~11mm
        XposedHelpers.findAndHookMethod(utilsCls, targets.triggerMethod, object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                val ctx = AndroidAppHelper.currentApplication() ?: context
                param.result = mmToPx(ctx, TRIGGER_MM).toInt().coerceAtLeast(1)
            }
        })

        // 2. Hook horizontal step Z0() -> variable-speed physical mm/char
        XposedHelpers.findAndHookMethod(utilsCls, targets.stepMethod, object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                val ctx = AndroidAppHelper.currentApplication() ?: context
                val stepMm = computeDynamicStepMm(smoothedVelocityMmS)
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
                    val dtMs = now - lastMoveTimeMs
                    if (lastMoveTimeMs > 0 && dtMs in 1..250) {
                        val ctx = AndroidAppHelper.currentApplication() ?: context
                        val pxPerMm = mmToPx(ctx, 1.0f).coerceAtLeast(1.0f)
                        val instantMmS = (abs(dx) / pxPerMm) / (dtMs / 1000.0f)
                        smoothedVelocityMmS = smoothedVelocityMmS * 0.6f + instantMmS * 0.4f
                    } else if (dtMs > 250) {
                        smoothedVelocityMmS = 0.0f
                    }
                    lastMoveTimeMs = now

                    // Clear accumulated remainder on direction reversal
                    if ((dx > 0 && remX < 0) || (dx < 0 && remX > 0)) {
                        remXField.setInt(null, 0)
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

                    val ctx = anchorView.context ?: context
                    val screenWidth = ctx.resources.displayMetrics.widthPixels
                    val edgeMargin = minOf(mmToPx(ctx, EDGE_MARGIN_MM), width * 0.10f)

                    param.args[0] = when {
                        rawX < left + edgeMargin -> 0
                        rawX > right - edgeMargin -> screenWidth
                        else -> screenWidth / 2
                    }
                }
            }
        )
    }

    private fun computeDynamicStepMm(velocityMmS: Float): Float {
        if (velocityMmS <= VELOCITY_SLOW_MM_S) return STEP_SLOW_MM
        if (velocityMmS >= VELOCITY_FAST_MM_S) return STEP_FAST_MM
        val t = (velocityMmS - VELOCITY_SLOW_MM_S) / (VELOCITY_FAST_MM_S - VELOCITY_SLOW_MM_S)
        return STEP_SLOW_MM + (STEP_FAST_MM - STEP_SLOW_MM) * t
    }

    private fun mmToPx(context: Context, mm: Float): Float {
        val dm = context.resources.displayMetrics
        // Guard against bogus xdpi reported by some devices; fallback to dp (~6.3 dp/mm)
        return if (dm.xdpi in 100.0f..800.0f) {
            TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_MM, mm, dm)
        } else {
            TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, mm * (160.0f / 25.4f), dm)
        }
    }

    private fun resolveTargets(context: Context, apkPath: String): ResolvedTargets? {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        @Suppress("DEPRECATION")
        val verCode = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode
        }.getOrDefault(-1L)

        if (verCode != -1L && prefs.getLong("ver", -2L) == verCode) {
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
                    usingNumbers(0.1f)
                }
            }.singleOrNull() ?: return null

            // In moveM (e.h), the first two int static fields of listenerCls accessed are lastX (g) and remainderX (j)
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

            prefs.edit()
                .putLong("ver", verCode)
                .putString("utilsClass", resolved.utilsClass)
                .putString("triggerMethod", resolved.triggerMethod)
                .putString("stepMethod", resolved.stepMethod)
                .putString("listenerClass", resolved.listenerClass)
                .putString("moveMethod", resolved.moveMethod)
                .putString("edgeMethod", resolved.edgeMethod)
                .putString("lastXField", resolved.lastXField)
                .putString("remainderXField", resolved.remainderXField)
                .putString("anchorViewField", resolved.anchorViewField)
                .apply()

            return resolved
        }
    }
}
