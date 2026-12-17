package org.crabplay.server

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val prefs = context.getSharedPreferences("preferences", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("startOnBoot", false)) return
        if (!prefs.getString("remote", "").isNullOrEmpty()) return
        // The common start path also checks the user's install flag and the signed APK.
        CrabService.start(context)
    }
}
