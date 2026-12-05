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
    private var lastSignature = ""
    private var lastNotifyMs = 0L

    private val ticker = object : Runnable {
        override fun run() {
            if (!FocusStateManager.isRunning(this@FocusTimerService)) {
                StudyManager.finalizeActiveSession(this@FocusTimerService)
                try { WidgetActions.refreshAll(this@FocusTimerService) } catch (_: Exception) {}
                stopForegroundAndSelf()
                return
            }
            syncNotificationState(forceFloatIfAppearing = true)
            handler.postDelayed(this, 1000L)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val startedAsFgs = intent?.getBooleanExtra(EXTRA_STARTED_AS_FGS, false) == true

        when (intent?.action) {
            ACTION_STOP -> {
                if (!FocusStateManager.isStopBlockedByStrict(this)) {
                    FocusStateManager.stopSession(this)
                    StudyManager.finalizeActiveSession(this)
                    try { WidgetActions.refreshAll(this) } catch (_: Exception) {}
                    if (startedAsFgs && Build.VERSION.SDK_INT >= 26) {
                        createNotificationChannel()
                        startForegroundCompat(buildNotification(shouldFloat = false))
                    }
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
            ACTION_REFRESH, ACTION_SYNC_VISIBILITY -> {
                // Sync visibility and content below
            }
            else -> {
                StudyManager.beginActiveSessionIfIdle(this)
            }
        }

        if (!FocusStateManager.isRunning(this)) {
            StudyManager.finalizeActiveSession(this)
            if (startedAsFgs && Build.VERSION.SDK_INT >= 26) {
                createNotificationChannel()
                startForegroundCompat(buildNotification(shouldFloat = false))
            }
            stopForegroundAndSelf()
            return START_NOT_STICKY
        }

        createNotificationChannel()

        val insideApp = FocusAppLifecycle.isInsideApp(this)
        if (insideApp) {
            if (startedAsFgs && Build.VERSION.SDK_INT >= 26) {
                startForegroundCompat(buildNotification(shouldFloat = false))
            }
            hideNotificationOnly()
        } else {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val missing = !isShowingNotification || !isNotificationInTray(nm)
            val notification = buildNotification(shouldFloat = missing)
            startForegroundCompat(notification)
            if (!missing) {
                nm.notify(NOTIFICATION_ID, notification)
            }
            isShowingNotification = true
            lastSignature = currentSignature()
            lastNotifyMs = System.currentTimeMillis()
        }

        if (!isTicking) {
            isTicking = true
            handler.postDelayed(ticker, 1000L)
        }

        return START_STICKY
    }

    private fun syncNotificationState(forceFloatIfAppearing: Boolean) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val insideApp = FocusAppLifecycle.isInsideApp(this)

        if (insideApp) {
            if (isShowingNotification || isNotificationInTray(nm)) {
                hideNotificationOnly()
            }
            return
        }

        val now = System.currentTimeMillis()
        val sig = currentSignature()
        val inTray = isNotificationInTray(nm)
        val appearing = !isShowingNotification || !inTray
        val stateChanged = sig != lastSignature
        val periodicRefresh = (now - lastNotifyMs) >= 15_000L

        if (appearing || stateChanged || periodicRefresh) {
            createNotificationChannel()
            val shouldFloat = appearing && forceFloatIfAppearing
            val notif = buildNotification(shouldFloat = shouldFloat)
            if (appearing) {
                startForegroundCompat(notif)
            } else {
                nm.notify(NOTIFICATION_ID, notif)
            }
            isShowingNotification = true
            lastSignature = sig
            lastNotifyMs = now
        }
    }

    private fun currentSignature(): String {
        val mode = FocusStateManager.getMode(this)
        val studyEnabled = StudyManager.isStudyModeEnabled(this)
        val isBreak = studyEnabled && StudyManager.isBreakActive(this)
        val strictBlocked = FocusStateManager.isStopBlockedByStrict(this)
        val subjectName = try { StudyManager.getSelectedSubject(this)?.name ?: "" } catch (_: Exception) { "" }
        val endMs = FocusStateManager.getEndTimeMillis(this)
        val startMs = FocusStateManager.getStartTimeMillis(this)
        return "${mode.name}|$studyEnabled|$isBreak|$strictBlocked|$subjectName|$startMs|$endMs"
    }

    private fun isNotificationInTray(nm: NotificationManager): Boolean {
        return try {
            nm.activeNotifications.any { it.id == NOTIFICATION_ID }
        } catch (_: Throwable) {
            isShowingNotification
        }
    }

    private fun startForegroundCompat(notification: Notification) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (_: Throwable) {
            try {
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.notify(NOTIFICATION_ID, notification)
            } catch (_: Throwable) {}
        }
    }

    private fun hideNotificationOnly() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
        } catch (_: Throwable) {}
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(NOTIFICATION_ID)
        } catch (_: Throwable) {}
        isShowingNotification = false
        lastSignature = ""
    }

    private fun buildNotification(shouldFloat: Boolean): Notification {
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
        val now = System.currentTimeMillis()
        val startMs = FocusStateManager.getStartTimeMillis(this).let { if (it > 0L) it else now - elapsedMs }
        val endMs = FocusStateManager.getEndTimeMillis(this).let { if (it > now) it else now + remainingMs }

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
            isBreak -> if (fa) "در حال استراحت (برنامه‌ها قفل)" else "On Break (Apps Locked)"
            mode == FocusMode.TIMER -> if (fa) "تمرکز فعال" else "Focus active"
            else -> if (fa) "کرونومتر فعال" else "Stopwatch active"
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
            .setOnlyAlertOnce(!shouldFloat)
            .setShowWhen(true)
            .setWhen(if (mode == FocusMode.TIMER) endMs else startMs)
            .setUsesChronometer(true)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentIntent(pendingIntent)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            builder.setChronometerCountDown(mode == FocusMode.TIMER)
        }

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
            totalMs = totalMs,
            shouldFloat = shouldFloat
        )

        return notification
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "FocusLock Live Timer",
                NotificationManager.IMPORTANCE_HIGH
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
        hideNotificationOnly()
        stopSelf()
    }

    override fun onDestroy() {
        isTicking = false
        isShowingNotification = false
        StudyManager.finalizeActiveSession(this)
        handler.removeCallbacks(ticker)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val CHANNEL_ID = "focus_lock_timer_live_v3"
        private const val NOTIFICATION_ID = 1001
        const val ACTION_STOP = "com.example.focuslock.STOP_SERVICE"
        const val ACTION_TOGGLE_BREAK = "com.example.focuslock.ACTION_TOGGLE_BREAK"
        const val ACTION_REFRESH = "com.example.focuslock.ACTION_REFRESH"
        const val ACTION_SYNC_VISIBILITY = "com.example.focuslock.ACTION_SYNC_VISIBILITY"
        private const val EXTRA_STARTED_AS_FGS = "extra_started_as_fgs"

        @Volatile
        private var isShowingNotification = false

        fun isNotificationShowing(context: Context): Boolean {
            if (!isShowingNotification) return false
            return try {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.activeNotifications.any { it.id == NOTIFICATION_ID }
            } catch (_: Throwable) {
                isShowingNotification
            }
        }

        fun startForSession(context: Context) {
            if (FocusAppLifecycle.isInsideApp(context)) {
                try {
                    context.startService(Intent(context, FocusTimerService::class.java))
                } catch (_: Throwable) {
                    ensureForegroundVisible(context, action = null)
                }
            } else {
                ensureForegroundVisible(context, action = null)
            }
        }

        fun syncVisibility(context: Context) {
            if (!FocusStateManager.isRunning(context)) return
            if (FocusAppLifecycle.isInsideApp(context)) {
                try {
                    context.startService(
                        Intent(context, FocusTimerService::class.java).setAction(ACTION_SYNC_VISIBILITY)
                    )
                } catch (_: Throwable) {}
            } else {
                ensureForegroundVisible(context)
            }
        }

        fun ensureForegroundVisible(context: Context, action: String? = ACTION_SYNC_VISIBILITY) {
            if (!FocusStateManager.isRunning(context)) return
            val i = Intent(context, FocusTimerService::class.java).apply {
                if (action != null) this.action = action
                putExtra(EXTRA_STARTED_AS_FGS, true)
            }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(i)
                } else {
                    context.startService(i)
                }
            } catch (_: Throwable) {
                try {
                    i.putExtra(EXTRA_STARTED_AS_FGS, false)
                    context.startService(i)
                } catch (_: Throwable) {}
            }
        }
    }
}
