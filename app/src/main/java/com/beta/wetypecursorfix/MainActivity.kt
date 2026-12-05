package com.beta.wetypecursorfix

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast

/**
 * Invisible bridge activity launched from LSPosed Manager's module settings icon.
 * Sends an open-settings signal to WeType and brings WeType's settings UI to front.
 */
class MainActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        sendBroadcast(Intent(ModuleConfig.ACTION_OPEN_SETTINGS).setPackage(ModuleConfig.TARGET_PKG))

        val launchIntent = packageManager.getLaunchIntentForPackage(ModuleConfig.TARGET_PKG)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        if (launchIntent != null) {
            runCatching { startActivity(launchIntent) }
                .onFailure { showFallbackToast() }
        } else {
            showFallbackToast()
        }

        finish()
        overridePendingTransition(0, 0)
    }

    private fun showFallbackToast() {
        Toast.makeText(
            this,
            "请打开微信输入法设置页，点击右下角“光标调节”",
            Toast.LENGTH_SHORT
        ).show()
    }
}
