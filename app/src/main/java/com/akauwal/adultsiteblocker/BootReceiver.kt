package com.akauwal.adultsiteblocker

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log

class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return

        val preferences = context.getSharedPreferences(
            "ak_blocker_settings",
            Context.MODE_PRIVATE
        )

        val protectionEnabled = preferences.getBoolean(
            MainActivity.KEY_PROTECTION_ENABLED,
            false
        )

        if (!protectionEnabled) return

        Log.i("AKAdultBlocker", "Phone restarted. Restoring VPN protection.")

        val serviceIntent = Intent(
            context,
            AdultBlockerService::class.java
        ).apply {
            action = AdultBlockerService.ACTION_START
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(serviceIntent)
        } else {
            context.startService(serviceIntent)
        }
    }
}
