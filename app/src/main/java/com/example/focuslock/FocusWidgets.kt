package com.example.focuslock

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.RemoteViews
import android.widget.Toast

object WidgetActions {
    const val ACTION_START_STOP = "com.example.focuslock.widget.START_STOP"
    const val ACTION_OPEN_APP = "com.example.focuslock.widget.OPEN_APP"
    const val ACTION_START_MIN = "com.example.focuslock.widget.START_MIN"
    const val EXTRA_MINUTES = "minutes"

    fun refreshAll(ctx: Context) {
        val mgr = AppWidgetManager.getInstance(ctx)
        listOf(
            FocusControlWidget::class.java,
            FocusStatsWidget::class.java,
            PomodoroWidget::class.java
        ).forEach { cls ->
            val ids = mgr.getAppWidgetIds(ComponentName(ctx, cls))
            if (ids.isNotEmpty()) {
                val i = Intent(ctx, cls).setAction(AppWidgetManager.ACTION_APPWIDGET_UPDATE)
                i.putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
                ctx.sendBroadcast(i)
            }
        }
    }

    fun startTimerFromWidget(ctx: Context, minutes: Int): Boolean {
        if (FocusStateManager.isRunning(ctx)) return false
        val fa = FocusStateManager.getLanguage(ctx) == "fa"
        if (!FocusStateManager.isAccessibilityEnabled(ctx)) {
            Toast.makeText(
                ctx,
                if (fa) "ابتدا سرویس دسترسی (Accessibility) را فعال کنید" else "Enable Accessibility Service first",
                Toast.LENGTH_SHORT
            ).show()
            ctx.startActivity(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return false
        }
        if (FocusStateManager.getBlockedPackages(ctx).isEmpty()) {
            Toast.makeText(
                ctx,
                if (fa) "ابتدا حداقل یک برنامه برای مسدودسازی انتخاب کنید" else "Select at least one app to block first",
                Toast.LENGTH_SHORT
            ).show()
            ctx.startActivity(Intent(ctx, AppsPickerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return false
        }

        FocusStateManager.startTimer(ctx, minutes, FocusStateManager.isStrictModeEnabled(ctx))
        return try {
            val i = Intent(ctx, FocusTimerService::class.java)
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
            try { StudyManager.beginActiveSessionIfIdle(ctx) } catch (_: Exception) {}
            true
        } catch (_: Exception) {
            FocusStateManager.stopSession(ctx)
            Toast.makeText(
                ctx,
                if (fa) "برای شروع تایمر وارد برنامه شوید" else "Open FocusLock to start timer",
                Toast.LENGTH_SHORT
            ).show()
            ctx.startActivity(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            false
        }
    }
}

private fun flags(): Int {
    var f = PendingIntent.FLAG_UPDATE_CURRENT
    if (Build.VERSION.SDK_INT >= 23) f = f or PendingIntent.FLAG_IMMUTABLE
    return f
}

class FocusControlWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        appWidgetIds.forEach { id ->
            appWidgetManager.updateAppWidget(id, build(context))
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            WidgetActions.ACTION_START_STOP -> {
                toggleSession(context)
                WidgetActions.refreshAll(context)
            }
            AppWidgetManager.ACTION_APPWIDGET_UPDATE -> {
                val ids = intent.getIntArrayExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS)
                if (ids != null) onUpdate(context, AppWidgetManager.getInstance(context), ids)
            }
        }
    }

    companion object {
        fun build(ctx: Context): RemoteViews {
            val fa = FocusStateManager.getLanguage(ctx) == "fa"
            val running = FocusStateManager.isRunning(ctx)
            val rv = RemoteViews(ctx.packageName, R.layout.widget_focus_control)
            rv.setTextViewText(R.id.tvWidgetTitle, "FocusLock")

            if (running) {
                val mode = FocusStateManager.getMode(ctx)
                val ms = if (mode == FocusMode.TIMER) {
                    FocusStateManager.getRemainingMillis(ctx)
                } else {
                    FocusStateManager.getElapsedMillis(ctx)
                }
                rv.setTextViewText(R.id.tvWidgetClock, FocusStateManager.formatMillis(ms))
                rv.setTextViewText(R.id.tvWidgetStatus, if (fa) "در حال فوکوس" else "Focusing")
                rv.setTextViewText(R.id.btnWidgetStartStop, if (fa) "توقف" else "Stop")
            } else {
                val mins = 25
                rv.setTextViewText(R.id.tvWidgetClock, String.format("%02d:00", mins))
                rv.setTextViewText(R.id.tvWidgetStatus, if (fa) "آماده · ۲۵ دقیقه" else "Ready · 25 min")
                rv.setTextViewText(R.id.btnWidgetStartStop, if (fa) "شروع" else "Start")
            }

            rv.setTextViewText(R.id.btnWidgetOpen, if (fa) "باز کردن" else "Open")

            val stopStart = Intent(ctx, FocusControlWidget::class.java).setAction(WidgetActions.ACTION_START_STOP)
            rv.setOnClickPendingIntent(
                R.id.btnWidgetStartStop,
                PendingIntent.getBroadcast(ctx, 11, stopStart, flags())
            )
            val openApp = Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            rv.setOnClickPendingIntent(
                R.id.btnWidgetOpen,
                PendingIntent.getActivity(ctx, 12, openApp, flags())
            )
            rv.setOnClickPendingIntent(
                R.id.widgetRoot,
                PendingIntent.getActivity(ctx, 13, openApp, flags())
            )
            return rv
        }

        private fun toggleSession(ctx: Context) {
            if (FocusStateManager.isRunning(ctx)) {
                if (FocusStateManager.isStopBlockedByStrict(ctx)) {
                    val fa = FocusStateManager.getLanguage(ctx) == "fa"
                    Toast.makeText(
                        ctx,
                        if (fa) "حالت سخت‌گیرانه فعال است" else "Strict Mode is active",
                        Toast.LENGTH_SHORT
                    ).show()
                    return
                }
                FocusStateManager.stopSession(ctx)
                try {
                    ctx.startService(Intent(ctx, FocusTimerService::class.java).setAction(FocusTimerService.ACTION_STOP))
                } catch (_: Exception) {}
                try { StudyManager.finalizeActiveSession(ctx) } catch (_: Exception) {}
            } else {
                WidgetActions.startTimerFromWidget(ctx, 25)
            }
        }
    }
}

class FocusStatsWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        appWidgetIds.forEach { id ->
            appWidgetManager.updateAppWidget(id, build(context))
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == AppWidgetManager.ACTION_APPWIDGET_UPDATE) {
            val ids = intent.getIntArrayExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS)
            if (ids != null) onUpdate(context, AppWidgetManager.getInstance(context), ids)
        }
    }

    companion object {
        fun build(ctx: Context): RemoteViews {
            val fa = FocusStateManager.getLanguage(ctx) == "fa"
            val rv = RemoteViews(ctx.packageName, R.layout.widget_focus_stats)
            rv.setTextViewText(R.id.tvStatsTitle, if (fa) "امروز" else "Today")
            rv.setTextViewText(R.id.tvStatsFocusLabel, if (fa) "فوکوس" else "Focus")
            rv.setTextViewText(R.id.tvStatsStudyLabel, if (fa) "مطالعه" else "Study")

            val focusSec = try {
                FocusStateManager.getTodayFocusSeconds(ctx).toLong()
            } catch (_: Exception) {
                0L
            }
            val focusMs = focusSec * 1000L
            val studyMs = try { StudyManager.getTodayStudyMillis(ctx) } catch (_: Exception) { 0L }

            rv.setTextViewText(R.id.tvStatsFocusValue, formatShort(focusMs, fa))
            rv.setTextViewText(R.id.tvStatsStudyValue, formatShort(studyMs, fa))

            val subj = try {
                val id = StudyManager.getSelectedSubjectId(ctx)
                StudyManager.getSubjects(ctx).firstOrNull { it.id == id }?.name
            } catch (_: Exception) { null }
            rv.setTextViewText(
                R.id.tvStatsSubject,
                when {
                    FocusStateManager.isRunning(ctx) && subj != null ->
                        (if (fa) "درس: " else "Subject: ") + subj
                    subj != null -> (if (fa) "انتخاب‌شده: " else "Selected: ") + subj
                    else -> if (fa) "بدون درس انتخابی" else "No subject selected"
                }
            )

            val open = Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            rv.setOnClickPendingIntent(R.id.widgetStatsRoot, PendingIntent.getActivity(ctx, 21, open, flags()))
            return rv
        }

        private fun formatShort(ms: Long, fa: Boolean): String {
            val m = (ms / 60000L).toInt()
            return if (m >= 60) {
                val h = m / 60
                val mm = m % 60
                if (fa) "${h}س ${mm}د" else "${h}h ${mm}m"
            } else {
                if (fa) "${m}د" else "${m}m"
            }
        }
    }
}

class PomodoroWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        appWidgetIds.forEach { id ->
            appWidgetManager.updateAppWidget(id, build(context))
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            WidgetActions.ACTION_START_MIN -> {
                val min = intent.getIntExtra(WidgetActions.EXTRA_MINUTES, 25).coerceIn(1, 180)
                WidgetActions.startTimerFromWidget(context, min)
                WidgetActions.refreshAll(context)
            }
            AppWidgetManager.ACTION_APPWIDGET_UPDATE -> {
                val ids = intent.getIntArrayExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS)
                if (ids != null) onUpdate(context, AppWidgetManager.getInstance(context), ids)
            }
        }
    }

    companion object {
        fun build(ctx: Context): RemoteViews {
            val fa = FocusStateManager.getLanguage(ctx) == "fa"
            val rv = RemoteViews(ctx.packageName, R.layout.widget_pomodoro)
            rv.setTextViewText(R.id.tvPomoTitle, if (fa) "فوکوس سریع" else "Quick Focus")
            rv.setTextViewText(
                R.id.tvPomoHint,
                if (FocusStateManager.isRunning(ctx)) {
                    if (fa) "جلسه فعال است" else "Session running"
                } else {
                    if (fa) "برای شروع لمس کنید" else "Tap to start timer"
                }
            )
            fun pi(req: Int, min: Int): PendingIntent {
                val i = Intent(ctx, PomodoroWidget::class.java)
                    .setAction(WidgetActions.ACTION_START_MIN)
                    .putExtra(WidgetActions.EXTRA_MINUTES, min)
                return PendingIntent.getBroadcast(ctx, req, i, flags())
            }
            rv.setOnClickPendingIntent(R.id.btnPomo15, pi(31, 15))
            rv.setOnClickPendingIntent(R.id.btnPomo25, pi(32, 25))
            rv.setOnClickPendingIntent(R.id.btnPomo45, pi(33, 45))
            val open = Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            rv.setOnClickPendingIntent(R.id.widgetPomoRoot, PendingIntent.getActivity(ctx, 34, open, flags()))
            return rv
        }
    }
}
