package com.example.focuslock

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build

class FocusActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        when (action) {
            FocusTimerService.ACTION_TOGGLE_BREAK,
            FocusTimerService.ACTION_STOP -> {
                val svc = Intent(context, FocusTimerService::class.java).setAction(action)
                try {
                    context.startService(svc)
                } catch (_: Exception) {
                    if (action != FocusTimerService.ACTION_STOP && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        try { context.startForegroundService(svc) } catch (_: Exception) {}
                    }
                }
            }
        }
    }
}
