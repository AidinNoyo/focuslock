package com.example.focuslock

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class FocusActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        when (action) {
            FocusTimerService.ACTION_TOGGLE_BREAK -> {
                if (FocusStateManager.isRunning(context) && StudyManager.isStudyModeEnabled(context)) {
                    FocusTimerService.ensureForegroundVisible(context, FocusTimerService.ACTION_TOGGLE_BREAK)
                }
            }
            FocusTimerService.ACTION_STOP -> {
                if (!FocusStateManager.isStopBlockedByStrict(context)) {
                    FocusStateManager.stopSession(context)
                    StudyManager.finalizeActiveSession(context)
                    try { WidgetActions.refreshAll(context) } catch (_: Exception) {}
                    try {
                        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                        nm.cancel(1001)
                    } catch (_: Throwable) {}
                    try {
                        context.startService(Intent(context, FocusTimerService::class.java).setAction(FocusTimerService.ACTION_STOP))
                    } catch (_: Exception) {}
                }
            }
        }
    }
}
