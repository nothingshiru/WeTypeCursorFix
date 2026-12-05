package com.beta.wetypecursorfix

import de.robv.android.xposed.XSharedPreferences

object ModuleConfig {
    const val MODULE_PKG = "com.beta.wetypecursorfix"
    const val PREF_FILE = "wetype_cursor_settings"

    const val KEY_TRIGGER_MM = "trigger_mm"
    const val KEY_STEP_SLOW_MM = "step_slow_mm"
    const val KEY_STEP_FAST_MM = "step_fast_mm"
    const val KEY_VEL_SLOW_MM_S = "vel_slow_mm_s"
    const val KEY_VEL_FAST_MM_S = "vel_fast_mm_s"
    const val KEY_EDGE_MARGIN_MM = "edge_margin_mm"
    const val KEY_VARIABLE_SPEED = "variable_speed"
    const val KEY_CLEAR_REMAINDER = "clear_remainder"
    const val KEY_VIBRATE_ON_MOVE = "vibrate_on_move"
    const val KEY_VIBRATE_MS = "vibrate_ms"

    const val DEFAULT_TRIGGER_MM = 11.0f
    const val DEFAULT_STEP_SLOW_MM = 3.5f
    const val DEFAULT_STEP_FAST_MM = 0.8f
    const val DEFAULT_VEL_SLOW_MM_S = 35.0f
    const val DEFAULT_VEL_FAST_MM_S = 140.0f
    const val DEFAULT_EDGE_MARGIN_MM = 7.0f
    const val DEFAULT_VARIABLE_SPEED = true
    const val DEFAULT_CLEAR_REMAINDER = true
    const val DEFAULT_VIBRATE_ON_MOVE = true
    const val DEFAULT_VIBRATE_MS = 12.0f

    data class Snapshot(
        val triggerMm: Float,
        val stepSlowMm: Float,
        val stepFastMm: Float,
        val velSlowMmS: Float,
        val velFastMmS: Float,
        val edgeMarginMm: Float,
        val variableSpeed: Boolean,
        val clearRemainder: Boolean,
        val vibrateOnMove: Boolean,
        val vibrateMs: Long
    )

    private var xPrefs: XSharedPreferences? = null
    private var lastReloadMs = 0L

    @Synchronized
    fun getSnapshot(): Snapshot {
        val prefs = xPrefs ?: XSharedPreferences(MODULE_PKG, PREF_FILE).also {
            it.makeWorldReadable()
            xPrefs = it
        }
        val now = System.currentTimeMillis()
        if (now - lastReloadMs > 800L) {
            lastReloadMs = now
            if (prefs.hasFileChanged()) {
                prefs.reload()
            }
        }
        val slow = prefs.getFloat(KEY_STEP_SLOW_MM, DEFAULT_STEP_SLOW_MM).coerceIn(1.0f, 10.0f)
        val fast = prefs.getFloat(KEY_STEP_FAST_MM, DEFAULT_STEP_FAST_MM).coerceIn(0.3f, slow)
        val vSlow = prefs.getFloat(KEY_VEL_SLOW_MM_S, DEFAULT_VEL_SLOW_MM_S).coerceIn(5.0f, 150.0f)
        val vFast = prefs.getFloat(KEY_VEL_FAST_MM_S, DEFAULT_VEL_FAST_MM_S).coerceIn(vSlow + 15.0f, 500.0f)
        return Snapshot(
            triggerMm = prefs.getFloat(KEY_TRIGGER_MM, DEFAULT_TRIGGER_MM).coerceIn(2.0f, 25.0f),
            stepSlowMm = slow,
            stepFastMm = fast,
            velSlowMmS = vSlow,
            velFastMmS = vFast,
            edgeMarginMm = prefs.getFloat(KEY_EDGE_MARGIN_MM, DEFAULT_EDGE_MARGIN_MM).coerceIn(1.0f, 20.0f),
            variableSpeed = prefs.getBoolean(KEY_VARIABLE_SPEED, DEFAULT_VARIABLE_SPEED),
            clearRemainder = prefs.getBoolean(KEY_CLEAR_REMAINDER, DEFAULT_CLEAR_REMAINDER),
            vibrateOnMove = prefs.getBoolean(KEY_VIBRATE_ON_MOVE, DEFAULT_VIBRATE_ON_MOVE),
            vibrateMs = prefs.getFloat(KEY_VIBRATE_MS, DEFAULT_VIBRATE_MS).toLong().coerceIn(5L, 50L)
        )
    }
}
