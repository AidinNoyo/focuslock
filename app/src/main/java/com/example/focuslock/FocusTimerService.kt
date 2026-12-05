package com.example.focuslock

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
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
                StudyManager.finalizeActiveSession(this@FocusTimerService)
                try { WidgetActions.refreshAll(this@FocusTimerService) } catch (_: Exception) {}
                stopForegroundAndSelf()
                return
            }
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.notify(NOTIFICATION_ID, buildNotification())
            handler.postDelayed(this, 1000L)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                if (!FocusStateManager.isStopBlockedByStrict(this)) {
                    FocusStateManager.stopSession(this)
                    StudyManager.finalizeActiveSession(this)
                    try { WidgetActions.refreshAll(this) } catch (_: Exception) {}
                    stopForegroundAndSelf()
                    return START_NOT_STICKY
                }
            }
            ACTION_TOGGLE_BREAK -> {
                if (FocusStateManager.isRunning(this) && StudyManager.isStudyModeEnabled(this)) {
                    StudyManager.toggleBreak(this)
                    try { WidgetActions.refreshAll(this) } catch (_: Exception) {}
                }
            }
            ACTION_REFRESH -> {
                // Only refresh notification state below
            }
            else -> {
                StudyManager.beginActiveSessionIfIdle(this)
            }
        }

        if (!FocusStateManager.isRunning(this)) {
            StudyManager.finalizeActiveSession(this)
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
        } else {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.notify(NOTIFICATION_ID, notification)
        }

        return START_STICKY
    }

    private fun buildNotification(): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val fa = FocusStateManager.getLanguage(this) == "fa"
        val strings = AppStrings.get(if (fa) "fa" else "en")
        val mode = FocusStateManager.getMode(this)
        val studyEnabled = StudyManager.isStudyModeEnabled(this)
        val isBreak = studyEnabled && StudyManager.isBreakActive(this)
        val strictBlocked = FocusStateManager.isStopBlockedByStrict(this)

        val remainingMs = FocusStateManager.getRemainingMillis(this)
        val elapsedMs = FocusStateManager.getElapsedMillis(this)
        val totalMs = FocusStateManager.getTotalDurationMillis(this)

        val formattedTime = FocusStateManager.formatMillis(
            if (mode == FocusMode.TIMER) remainingMs else elapsedMs
        )

        val subjectName = try {
            StudyManager.getSelectedSubject(this)?.name
        } catch (_: Exception) {
            null
        }

        val notifTitle = subjectName ?: strings.notifTitle
        val notifBody = when {
            isBreak -> if (fa) "استراحت · $formattedTime" else "Break · $formattedTime"
            mode == FocusMode.TIMER -> strings.notifRemaining(formattedTime)
            else -> strings.notifElapsed(formattedTime)
        }

        val progressPct = if (mode == FocusMode.TIMER && totalMs > 0L) {
            (((totalMs - remainingMs).toFloat() / totalMs.toFloat()) * 100f).toInt().coerceIn(0, 100)
        } else {
            100
        }

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }

        val iconRes = try {
            resources.getIdentifier("ic_focus_notif", "drawable", packageName).takeIf { it != 0 }
                ?: android.R.drawable.ic_lock_idle_lock
        } catch (_: Exception) {
            android.R.drawable.ic_lock_idle_lock
        }

        builder
            .setContentTitle(notifTitle)
            .setContentText(notifBody)
            .setSmallIcon(iconRes)
            .setColor(Color.parseColor(if (isBreak) "#64748B" else if (strictBlocked) "#EF4444" else "#10B981"))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentIntent(pendingIntent)

        HyperIslandHelper.applyBuilderEnhancements(
            context = this,
            builder = builder,
            mode = mode,
            shortText = formattedTime,
            statusLabel = notifBody,
            progressPct = progressPct,
            isBreak = isBreak,
            strictBlocked = strictBlocked,
            studyModeEnabled = studyEnabled
        )

        val notification = builder.build()

        HyperIslandHelper.attachHyperOsExtras(
            context = this,
            notification = notification,
            mode = mode,
            subjectName = subjectName,
            isBreak = isBreak,
            strictBlocked = strictBlocked,
            studyModeEnabled = studyEnabled,
            remainingMs = remainingMs,
            elapsedMs = elapsedMs,
            totalMs = totalMs
        )

        return notification
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "FocusLock Live Timer",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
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
        const val CHANNEL_ID = "focus_lock_timer_live_v2"
        private const val NOTIFICATION_ID = 1001
        const val ACTION_STOP = "com.example.focuslock.STOP_SERVICE"
        const val ACTION_TOGGLE_BREAK = "com.example.focuslock.ACTION_TOGGLE_BREAK"
        const val ACTION_REFRESH = "com.example.focuslock.ACTION_REFRESH"
    }
}
