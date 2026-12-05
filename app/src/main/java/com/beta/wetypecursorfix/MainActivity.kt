package com.beta.wetypecursorfix

import android.app.Activity
import android.content.Context
import android.os.Bundle

class MainActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "WeType Cursor Fix"

        val prefs = getSharedPreferences(ModuleConfig.PREF_FILE, Context.MODE_PRIVATE)
        ModuleConfig.broadcastToTarget(this, prefs)

        val view = SettingsUi.buildSettingsView(
            context = this,
            prefs = prefs,
            subtitle = "调整滑块后会立即同步到微信输入法（也可在微信输入法设置页右下角入口直接打开）。",
            onChanged = { ModuleConfig.broadcastToTarget(this, prefs) }
        )
        setContentView(view)
    }
}
