package com.beta.wetypecursorfix

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences

object ModuleConfig {
    const val TARGET_PKG = "com.tencent.wetype"
    const val PREF_FILE = "wetype_cursor_settings"
    const val ACTION_UPDATE_CONFIG = "com.beta.wetypecursorfix.UPDATE_CONFIG"
    const val ACTION_OPEN_SETTINGS = "com.beta.wetypecursorfix.OPEN_SETTINGS"

    const val KEY_TRIGGER_MM = "trigger_mm"
    const val KEY_STEP_SLOW_MM = "step_slow_mm"
    const val KEY_STEP_FAST_MM = "step_fast_mm"
    const val KEY_VEL_SLOW_MM_S = "vel_slow_mm_s"
    const val KEY_VEL_FAST_MM_S = "vel_fast_mm_s"
    const val KEY_VERT_TRIGGER_MM = "vert_trigger_mm"
    const val KEY_VERT_STEP_MM = "vert_step_mm"
    const val KEY_EDGE_MARGIN_MM = "edge_margin_mm"
    const val KEY_VARIABLE_SPEED = "variable_speed"
    const val KEY_CLEAR_REMAINDER = "clear_remainder"
    const val KEY_VIBRATE_ON_MOVE = "vibrate_on_move"
    const val KEY_VIBRATE_MS = "vibrate_ms"

    const val DEFAULT_TRIGGER_MM = 9.0f
    const val DEFAULT_STEP_SLOW_MM = 3.5f
    const val DEFAULT_STEP_FAST_MM = 0.8f
    const val DEFAULT_VEL_SLOW_MM_S = 30.0f
    const val DEFAULT_VEL_FAST_MM_S = 140.0f
    const val DEFAULT_VERT_TRIGGER_MM = 8.0f
    const val DEFAULT_VERT_STEP_MM = 4.5f
    const val DEFAULT_EDGE_MARGIN_MM = 7.0f
    const val DEFAULT_VARIABLE_SPEED = true
    const val DEFAULT_CLEAR_REMAINDER = true
    const val DEFAULT_VIBRATE_ON_MOVE = true
    const val DEFAULT_VIBRATE_MS = 10.0f

    data class Snapshot(
        val triggerMm: Float = DEFAULT_TRIGGER_MM,
        val stepSlowMm: Float = DEFAULT_STEP_SLOW_MM,
        val stepFastMm: Float = DEFAULT_STEP_FAST_MM,
        val velSlowMmS: Float = DEFAULT_VEL_SLOW_MM_S,
        val velFastMmS: Float = DEFAULT_VEL_FAST_MM_S,
        val vertTriggerMm: Float = DEFAULT_VERT_TRIGGER_MM,
        val vertStepMm: Float = DEFAULT_VERT_STEP_MM,
        val edgeMarginMm: Float = DEFAULT_EDGE_MARGIN_MM,
        val variableSpeed: Boolean = DEFAULT_VARIABLE_SPEED,
        val clearRemainder: Boolean = DEFAULT_CLEAR_REMAINDER,
        val vibrateOnMove: Boolean = DEFAULT_VIBRATE_ON_MOVE,
        val vibrateMs: Long = DEFAULT_VIBRATE_MS.toLong()
    )

    @Volatile
    private var cachedSnapshot: Snapshot = Snapshot()

    fun current(): Snapshot = cachedSnapshot

    fun loadFromPrefs(prefs: SharedPreferences): Snapshot {
        val slow = prefs.getFloat(KEY_STEP_SLOW_MM, DEFAULT_STEP_SLOW_MM).coerceIn(1.0f, 10.0f)
        val fast = prefs.getFloat(KEY_STEP_FAST_MM, DEFAULT_STEP_FAST_MM).coerceIn(0.3f, slow)
        val vSlow = prefs.getFloat(KEY_VEL_SLOW_MM_S, DEFAULT_VEL_SLOW_MM_S).coerceIn(5.0f, 150.0f)
        val vFast = prefs.getFloat(KEY_VEL_FAST_MM_S, DEFAULT_VEL_FAST_MM_S).coerceIn(vSlow + 15.0f, 500.0f)
        val snap = Snapshot(
            triggerMm = prefs.getFloat(KEY_TRIGGER_MM, DEFAULT_TRIGGER_MM).coerceIn(2.0f, 25.0f),
            stepSlowMm = slow,
            stepFastMm = fast,
            velSlowMmS = vSlow,
            velFastMmS = vFast,
            vertTriggerMm = prefs.getFloat(KEY_VERT_TRIGGER_MM, DEFAULT_VERT_TRIGGER_MM).coerceIn(2.0f, 25.0f),
            vertStepMm = prefs.getFloat(KEY_VERT_STEP_MM, DEFAULT_VERT_STEP_MM).coerceIn(1.5f, 15.0f),
            edgeMarginMm = prefs.getFloat(KEY_EDGE_MARGIN_MM, DEFAULT_EDGE_MARGIN_MM).coerceIn(1.0f, 20.0f),
            variableSpeed = prefs.getBoolean(KEY_VARIABLE_SPEED, DEFAULT_VARIABLE_SPEED),
            clearRemainder = prefs.getBoolean(KEY_CLEAR_REMAINDER, DEFAULT_CLEAR_REMAINDER),
            vibrateOnMove = prefs.getBoolean(KEY_VIBRATE_ON_MOVE, DEFAULT_VIBRATE_ON_MOVE),
            vibrateMs = prefs.getFloat(KEY_VIBRATE_MS, DEFAULT_VIBRATE_MS).toLong().coerceIn(5L, 50L)
        )
        cachedSnapshot = snap
        return snap
    }

    fun applyIntent(context: Context, intent: Intent): Snapshot {
        val prefs = context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
        prefs.edit()
            .putFloat(KEY_TRIGGER_MM, intent.getFloatExtra(KEY_TRIGGER_MM, DEFAULT_TRIGGER_MM))
            .putFloat(KEY_STEP_SLOW_MM, intent.getFloatExtra(KEY_STEP_SLOW_MM, DEFAULT_STEP_SLOW_MM))
            .putFloat(KEY_STEP_FAST_MM, intent.getFloatExtra(KEY_STEP_FAST_MM, DEFAULT_STEP_FAST_MM))
            .putFloat(KEY_VEL_SLOW_MM_S, intent.getFloatExtra(KEY_VEL_SLOW_MM_S, DEFAULT_VEL_SLOW_MM_S))
            .putFloat(KEY_VEL_FAST_MM_S, intent.getFloatExtra(KEY_VEL_FAST_MM_S, DEFAULT_VEL_FAST_MM_S))
            .putFloat(KEY_VERT_TRIGGER_MM, intent.getFloatExtra(KEY_VERT_TRIGGER_MM, DEFAULT_VERT_TRIGGER_MM))
            .putFloat(KEY_VERT_STEP_MM, intent.getFloatExtra(KEY_VERT_STEP_MM, DEFAULT_VERT_STEP_MM))
            .putFloat(KEY_EDGE_MARGIN_MM, intent.getFloatExtra(KEY_EDGE_MARGIN_MM, DEFAULT_EDGE_MARGIN_MM))
            .putBoolean(KEY_VARIABLE_SPEED, intent.getBooleanExtra(KEY_VARIABLE_SPEED, DEFAULT_VARIABLE_SPEED))
            .putBoolean(KEY_CLEAR_REMAINDER, intent.getBooleanExtra(KEY_CLEAR_REMAINDER, DEFAULT_CLEAR_REMAINDER))
            .putBoolean(KEY_VIBRATE_ON_MOVE, intent.getBooleanExtra(KEY_VIBRATE_ON_MOVE, DEFAULT_VIBRATE_ON_MOVE))
            .putFloat(KEY_VIBRATE_MS, intent.getFloatExtra(KEY_VIBRATE_MS, DEFAULT_VIBRATE_MS))
            .apply()
        return loadFromPrefs(prefs)
    }

    fun broadcastToTarget(context: Context, prefs: SharedPreferences) {
        val intent = Intent(ACTION_UPDATE_CONFIG).apply {
            setPackage(TARGET_PKG)
            putExtra(KEY_TRIGGER_MM, prefs.getFloat(KEY_TRIGGER_MM, DEFAULT_TRIGGER_MM))
            putExtra(KEY_STEP_SLOW_MM, prefs.getFloat(KEY_STEP_SLOW_MM, DEFAULT_STEP_SLOW_MM))
            putExtra(KEY_STEP_FAST_MM, prefs.getFloat(KEY_STEP_FAST_MM, DEFAULT_STEP_FAST_MM))
            putExtra(KEY_VEL_SLOW_MM_S, prefs.getFloat(KEY_VEL_SLOW_MM_S, DEFAULT_VEL_SLOW_MM_S))
            putExtra(KEY_VEL_FAST_MM_S, prefs.getFloat(KEY_VEL_FAST_MM_S, DEFAULT_VEL_FAST_MM_S))
            putExtra(KEY_VERT_TRIGGER_MM, prefs.getFloat(KEY_VERT_TRIGGER_MM, DEFAULT_VERT_TRIGGER_MM))
            putExtra(KEY_VERT_STEP_MM, prefs.getFloat(KEY_VERT_STEP_MM, DEFAULT_VERT_STEP_MM))
            putExtra(KEY_EDGE_MARGIN_MM, prefs.getFloat(KEY_EDGE_MARGIN_MM, DEFAULT_EDGE_MARGIN_MM))
            putExtra(KEY_VARIABLE_SPEED, prefs.getBoolean(KEY_VARIABLE_SPEED, DEFAULT_VARIABLE_SPEED))
            putExtra(KEY_CLEAR_REMAINDER, prefs.getBoolean(KEY_CLEAR_REMAINDER, DEFAULT_CLEAR_REMAINDER))
            putExtra(KEY_VIBRATE_ON_MOVE, prefs.getBoolean(KEY_VIBRATE_ON_MOVE, DEFAULT_VIBRATE_ON_MOVE))
            putExtra(KEY_VIBRATE_MS, prefs.getFloat(KEY_VIBRATE_MS, DEFAULT_VIBRATE_MS))
        }
        context.sendBroadcast(intent)
    }
}
