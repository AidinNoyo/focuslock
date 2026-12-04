package com.example.focuslock

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper

class FocusTimerService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private var isTicking = false

    private val ticker = object : Runnable {
        override fun run() {
            if (!FocusStateManager.isRunning(this@FocusTimerService)) {
                stopForegroundAndSelf()
                return
            }
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.notify(NOTIFICATION_ID, buildNotification())
            handler.postDelayed(this, 1000L)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action?.contains("STOP", true) == true) StudyManager.finalizeActiveSession(this) else StudyManager.beginActiveSessionIfIdle(this)
        if (intent?.action == ACTION_STOP) {
            FocusStateManager.stopSession(this)
            stopForegroundAndSelf()
            return START_NOT_STICKY
        }

        createNotificationChannel()
        val notification = buildNotification()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        if (!isTicking) {
            isTicking = true
            handler.post(ticker)
        }

        return START_STICKY
    }

    private fun buildNotification(): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val strings = AppStrings.get(FocusStateManager.getLanguage(this))
        val mode = FocusStateManager.getMode(this)
        val timeText = if (mode == FocusMode.TIMER) {
            strings.notifRemaining(FocusStateManager.formatMillis(FocusStateManager.getRemainingMillis(this)))
        } else {
            strings.notifElapsed(FocusStateManager.formatMillis(FocusStateManager.getElapsedMillis(this)))
        }

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }

        return builder
            .setContentTitle(strings.notifTitle)
            .setContentText(timeText)
            .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(pendingIntent)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "FocusLock Active Timer",
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }

    private fun stopForegroundAndSelf() {
        handler.removeCallbacks(ticker)
        isTicking = false
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        StudyManager.finalizeActiveSession(this)
        handler.removeCallbacks(ticker)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val CHANNEL_ID = "focus_lock_timer_channel"
        private const val NOTIFICATION_ID = 1001
        const val ACTION_STOP = "com.example.focuslock.STOP_SERVICE"
    }
}
