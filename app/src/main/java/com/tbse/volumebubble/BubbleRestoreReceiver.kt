package com.tbse.volumebubble

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class BubbleRestoreReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED,
            QUICKBOOT_POWERON, HTC_QUICKBOOT_POWERON -> {
                val enabled = BubblePreferences.open(context)
                    .getBoolean(BubblePreferences.ENABLED, false)
                if (BubblePreferences.shouldRestore(enabled, BubblePreferences.canDraw(context))) {
                    BubbleService.start(context)
                }
            }
        }
    }

    private companion object {
        // Fast-boot broadcasts sent instead of BOOT_COMPLETED by some older HTC and other OEM builds.
        const val QUICKBOOT_POWERON = "android.intent.action.QUICKBOOT_POWERON"
        const val HTC_QUICKBOOT_POWERON = "com.htc.intent.action.QUICKBOOT_POWERON"
    }
}
