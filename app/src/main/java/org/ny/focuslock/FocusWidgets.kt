package org.ny.focuslock

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.os.SystemClock
import android.view.View
import android.widget.RemoteViews
import java.util.Calendar
import java.util.Locale

object WidgetActions {
    const val ACTION_START_STOP = "org.ny.focuslock.widget.START_STOP"
    const val ACTION_START_STOPWATCH = "org.ny.focuslock.widget.START_STOPWATCH"
    const val ACTION_TOGGLE_BREAK = "org.ny.focuslock.widget.TOGGLE_BREAK"
    const val ACTION_ADD_5_MIN = "org.ny.focuslock.widget.ADD_5_MIN"
    const val ACTION_START_MIN = "org.ny.focuslock.widget.START_MIN"
    const val ACTION_SELECT_SUBJECT = "org.ny.focuslock.widget.SELECT_SUBJECT"
    const val EXTRA_MINUTES = "minutes"
    const val EXTRA_SUBJECT_ID = "subject_id"

    fun refreshAll(ctx: Context) {
        val mgr = AppWidgetManager.getInstance(ctx)
        listOf(
            FocusControlWidget::class.java,
            FocusStatsWidget::class.java,
            PomodoroWidget::class.java,
            StudySubjectsWidget::class.java,
            CompactLockWidget::class.java
        ).forEach { cls ->
            val ids = mgr.getAppWidgetIds(ComponentName(ctx, cls))
            if (ids.isNotEmpty()) {
                val i = Intent(ctx, cls).setAction(AppWidgetManager.ACTION_APPWIDGET_UPDATE)
                i.putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
                ctx.sendBroadcast(i)
            }
        }
    }

    internal fun ensureAuthOrOpenGate(ctx: Context): Boolean {
        if (AuthApi.isBanned(ctx)) {
            AuthApi.openBlockedScreen(ctx)
            return false
        }
        if (!AuthApi.isLoggedIn(ctx)) {
            try {
                ctx.startActivity(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
            } catch (_: Exception) {}
            return false
        }
        return true
    }

    fun startTimerSession(ctx: Context, minutes: Int): Boolean {
        if (!ensureAuthOrOpenGate(ctx)) return false
        if (FocusStateManager.isRunning(ctx)) return false
        if (!FocusStateManager.isAccessibilityEnabled(ctx) || FocusStateManager.getBlockedPackages(ctx).isEmpty()) {
            try {
                ctx.startActivity(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: Exception) {}
            return false
        }
        return try {
            FocusStateManager.startTimer(ctx, minutes, FocusStateManager.isStrictModeEnabled(ctx))
            StudyManager.beginActiveSessionIfIdle(ctx)
            FocusTimerService.startForSession(ctx)
            true
        } catch (_: Exception) {
            try { ctx.startActivity(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
            false
        }
    }

    fun startStopwatchSession(ctx: Context): Boolean {
        if (!ensureAuthOrOpenGate(ctx)) return false
        if (FocusStateManager.isRunning(ctx)) return false
        if (!FocusStateManager.isAccessibilityEnabled(ctx) || FocusStateManager.getBlockedPackages(ctx).isEmpty()) {
            try {
                ctx.startActivity(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: Exception) {}
            return false
        }
        return try {
            FocusStateManager.startStopwatch(ctx, FocusStateManager.isStrictModeEnabled(ctx))
            StudyManager.beginActiveSessionIfIdle(ctx)
            FocusTimerService.startForSession(ctx)
            true
        } catch (_: Exception) {
            try { ctx.startActivity(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
            false
        }
    }

    fun stopSessionSafe(ctx: Context) {
        if (!ensureAuthOrOpenGate(ctx)) return
        if (!FocusStateManager.isRunning(ctx)) return
        if (FocusStateManager.isStopBlockedByStrict(ctx)) return
        FocusStateManager.stopSession(ctx)
        StudyManager.finalizeActiveSession(ctx)
        try {
            ctx.startService(Intent(ctx, FocusTimerService::class.java).setAction(FocusTimerService.ACTION_STOP))
        } catch (_: Exception) {}
    }

    fun toggleBreakSafe(ctx: Context) {
        if (!ensureAuthOrOpenGate(ctx)) return
        if (!FocusStateManager.isRunning(ctx) || !StudyManager.isStudyModeEnabled(ctx)) return
        StudyManager.toggleBreak(ctx)
        try {
            FocusTimerService.syncVisibility(ctx)
        } catch (_: Exception) {}
    }

    fun add5MinSafe(ctx: Context) {
        if (!ensureAuthOrOpenGate(ctx)) return
        if (FocusStateManager.extendRunningTimer(ctx, 5)) {
            try {
                FocusTimerService.syncVisibility(ctx)
            } catch (_: Exception) {}
        }
    }

    fun bindChronometer(rv: RemoteViews, chronoId: Int, ctx: Context) {
        val mode = FocusStateManager.getMode(ctx)
        val base = if (mode == FocusMode.TIMER) {
            SystemClock.elapsedRealtime() + FocusStateManager.getRemainingMillis(ctx)
        } else {
            SystemClock.elapsedRealtime() - FocusStateManager.getElapsedMillis(ctx)
        }
        rv.setChronometer(chronoId, base, null, true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            rv.setChronometerCountDown(chronoId, mode == FocusMode.TIMER)
        }
    }

    fun openActivityPi(ctx: Context, cls: Class<*>, reqCode: Int): PendingIntent {
        val i = Intent(ctx, cls).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return PendingIntent.getActivity(ctx, reqCode, i, flags())
    }
}

private fun flags(): Int {
    var f = PendingIntent.FLAG_UPDATE_CURRENT
    if (Build.VERSION.SDK_INT >= 23) f = f or PendingIntent.FLAG_IMMUTABLE
    return f
}

private fun broadcastPi(ctx: Context, cls: Class<*>, action: String, reqCode: Int, extraKey: String? = null, extraInt: Int? = null, extraStr: String? = null): PendingIntent {
    val i = Intent(ctx, cls).setAction(action)
    if (extraKey != null && extraInt != null) i.putExtra(extraKey, extraInt)
    if (extraKey != null && extraStr != null) i.putExtra(extraKey, extraStr)
    return PendingIntent.getBroadcast(ctx, reqCode, i, flags())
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
                if (FocusStateManager.isRunning(context)) {
                    WidgetActions.stopSessionSafe(context)
                } else {
                    WidgetActions.startTimerSession(context, 25)
                }
                WidgetActions.refreshAll(context)
            }
            WidgetActions.ACTION_START_STOPWATCH -> {
                WidgetActions.startStopwatchSession(context)
                WidgetActions.refreshAll(context)
            }
            WidgetActions.ACTION_TOGGLE_BREAK -> {
                WidgetActions.toggleBreakSafe(context)
                WidgetActions.refreshAll(context)
            }
            WidgetActions.ACTION_ADD_5_MIN -> {
                WidgetActions.add5MinSafe(context)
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
            val mode = FocusStateManager.getMode(ctx)
            val studyOn = StudyManager.isStudyModeEnabled(ctx)
            val onBreak = running && studyOn && StudyManager.isBreakActive(ctx)
            val strictBlocked = FocusStateManager.isStopBlockedByStrict(ctx)
            val subject = try { StudyManager.getSelectedSubject(ctx) } catch (_: Exception) { null }
            val lockedApps = FocusStateManager.getBlockedPackages(ctx).size

            val rv = RemoteViews(ctx.packageName, R.layout.widget_focus_control)

            rv.setTextViewText(
                R.id.tvWidgetSubject,
                if (subject != null) "● ${subject.name}" else ""
            )

            if (running) {
                rv.setViewVisibility(R.id.tvWidgetClock, View.GONE)
                rv.setViewVisibility(R.id.chronoWidgetClock, View.VISIBLE)
                WidgetActions.bindChronometer(rv, R.id.chronoWidgetClock, ctx)
                rv.setTextColor(
                    R.id.chronoWidgetClock,
                    Color.parseColor(if (onBreak) "#CBD5E1" else "#34D399")
                )

                rv.setTextViewText(
                    R.id.tvWidgetStatus,
                    when {
                        onBreak -> if (fa) "☕ در حال استراحت" else "☕ On Break"
                        strictBlocked -> if (fa) "🔒 حالت سخت‌گیرانه" else "🔒 Strict Focus"
                        mode == FocusMode.STOPWATCH -> if (fa) "● کرونومتر فعال" else "● Stopwatch"
                        else -> if (fa) "● قفل فعال" else "● Focusing"
                    }
                )
                rv.setTextColor(
                    R.id.tvWidgetStatus,
                    Color.parseColor(if (onBreak) "#CBD5E1" else if (strictBlocked) "#FCA5A5" else "#34D399")
                )
                rv.setTextViewText(
                    R.id.tvWidgetSubInfo,
                    if (fa) "$lockedApps برنامه مسدود" else "$lockedApps apps locked"
                )

                rv.setViewVisibility(R.id.btnWidgetStopwatch, View.GONE)
                rv.setViewVisibility(R.id.btnWidgetBreak, if (studyOn) View.VISIBLE else View.GONE)
                rv.setViewVisibility(R.id.btnWidgetPlus5, if (mode == FocusMode.TIMER) View.VISIBLE else View.GONE)

                if (studyOn) {
                    rv.setTextViewText(R.id.btnWidgetBreak, if (onBreak) (if (fa) "ادامه" else "Resume") else "Break")
                    rv.setInt(
                        R.id.btnWidgetBreak,
                        "setBackgroundResource",
                        if (onBreak) R.drawable.bg_widget_btn_break_active else R.drawable.bg_widget_btn_break
                    )
                }

                if (strictBlocked) {
                    rv.setTextViewText(R.id.btnWidgetStartStop, if (fa) "قفل است" else "Locked")
                    rv.setTextColor(R.id.btnWidgetStartStop, Color.parseColor("#94A3B8"))
                    rv.setInt(R.id.btnWidgetStartStop, "setBackgroundResource", R.drawable.bg_widget_pill_dark)
                } else {
                    rv.setTextViewText(R.id.btnWidgetStartStop, if (fa) "توقف" else "Stop")
                    rv.setTextColor(R.id.btnWidgetStartStop, Color.WHITE)
                    rv.setInt(R.id.btnWidgetStartStop, "setBackgroundResource", R.drawable.bg_widget_btn_danger)
                }

                val progress = if (mode == FocusMode.TIMER) FocusStateManager.getTimerProgress(ctx) else 1f
                rv.setImageViewBitmap(R.id.ivWidgetRing, drawRingBitmap(progress, true, onBreak, strictBlocked))
            } else {
                rv.setViewVisibility(R.id.chronoWidgetClock, View.GONE)
                rv.setChronometer(R.id.chronoWidgetClock, SystemClock.elapsedRealtime(), null, false)
                rv.setViewVisibility(R.id.tvWidgetClock, View.VISIBLE)
                rv.setTextViewText(R.id.tvWidgetClock, "25:00")
                rv.setTextViewText(R.id.tvWidgetStatus, if (fa) "آماده تمرکز" else "Ready")
                rv.setTextColor(R.id.tvWidgetStatus, Color.parseColor("#34D399"))
                rv.setTextViewText(
                    R.id.tvWidgetSubInfo,
                    if (fa) "$lockedApps برنامه انتخاب‌شده" else "$lockedApps apps selected"
                )

                rv.setViewVisibility(R.id.btnWidgetBreak, View.GONE)
                rv.setViewVisibility(R.id.btnWidgetPlus5, View.GONE)
                rv.setViewVisibility(R.id.btnWidgetStopwatch, View.VISIBLE)

                rv.setTextViewText(R.id.btnWidgetStartStop, if (fa) "شروع ۲۵د" else "Start 25m")
                rv.setTextColor(R.id.btnWidgetStartStop, Color.parseColor("#04120D"))
                rv.setInt(R.id.btnWidgetStartStop, "setBackgroundResource", R.drawable.bg_btn_emerald)
                rv.setTextViewText(R.id.btnWidgetStopwatch, if (fa) "کرونومتر" else "Stopwatch")

                rv.setImageViewBitmap(R.id.ivWidgetRing, drawRingBitmap(1f, false, false, false))
            }

            rv.setOnClickPendingIntent(R.id.btnWidgetStartStop, broadcastPi(ctx, FocusControlWidget::class.java, WidgetActions.ACTION_START_STOP, 11))
            rv.setOnClickPendingIntent(R.id.btnWidgetStopwatch, broadcastPi(ctx, FocusControlWidget::class.java, WidgetActions.ACTION_START_STOPWATCH, 12))
            rv.setOnClickPendingIntent(R.id.btnWidgetBreak, broadcastPi(ctx, FocusControlWidget::class.java, WidgetActions.ACTION_TOGGLE_BREAK, 13))
            rv.setOnClickPendingIntent(R.id.btnWidgetPlus5, broadcastPi(ctx, FocusControlWidget::class.java, WidgetActions.ACTION_ADD_5_MIN, 14))
            rv.setOnClickPendingIntent(R.id.widgetRoot, WidgetActions.openActivityPi(ctx, MainActivity::class.java, 15))
            return rv
        }

        private fun drawRingBitmap(progress: Float, active: Boolean, onBreak: Boolean, strict: Boolean): Bitmap {
            val size = 140
            val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            val stroke = 14f
            val pad = stroke
            val rect = RectF(pad, pad, size - pad, size - pad)

            val track = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = stroke
                color = Color.parseColor("#22FFFFFF")
            }
            c.drawArc(rect, 0f, 360f, false, track)

            val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = stroke
                strokeCap = Paint.Cap.ROUND
                color = when {
                    !active -> Color.parseColor("#4D34D399")
                    onBreak -> Color.parseColor("#94A3B8")
                    strict -> Color.parseColor("#EF4444")
                    else -> Color.parseColor("#34D399")
                }
            }
            c.drawArc(rect, -90f, 360f * progress.coerceIn(0.03f, 1f), false, arc)

            val center = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = when {
                    onBreak -> Color.parseColor("#64748B")
                    active -> Color.parseColor("#34D399")
                    else -> Color.parseColor("#94A3B8")
                }
            }
            c.drawCircle(size / 2f, size / 2f, 14f, center)
            return bmp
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

            val focusSec = try { FocusStateManager.getTodayFocusSeconds(ctx).toLong() } catch (_: Exception) { 0L }
            val focusMs = focusSec * 1000L
            val studyMs = try { StudyManager.getTodayStudyMillis(ctx) } catch (_: Exception) { 0L }
            val breakMs = try { StudyManager.getTodayBreakMillis(ctx) } catch (_: Exception) { 0L }
            val blockedCount = try { FocusStateManager.getTodayBlockedAttempts(ctx) } catch (_: Exception) { 0 }
            val subj = try { StudyManager.getSelectedSubject(ctx)?.name } catch (_: Exception) { null }

            rv.setTextViewText(R.id.tvStatsTitle, if (fa) "گزارش امروز" else "Today Overview")
            rv.setTextViewText(R.id.tvStatsFocusLabel, if (fa) "فوکوس" else "Focus")
            rv.setTextViewText(R.id.tvStatsStudyLabel, if (fa) "مطالعه" else "Study")
            rv.setTextViewText(R.id.tvStatsBlockedLabel, if (fa) "مسدود" else "Blocked")

            rv.setTextViewText(R.id.tvStatsFocusValue, formatShort(focusMs, fa))
            rv.setTextViewText(
                R.id.tvStatsStudyValue,
                if (breakMs > 0L) "${formatShort(studyMs, fa)} · ${formatShort(breakMs, fa)}" else formatShort(studyMs, fa)
            )
            rv.setTextViewText(R.id.tvStatsBlockedValue, blockedCount.toString())
            rv.setTextViewText(
                R.id.tvStatsSubject,
                subj ?: if (fa) "مطالعه" else "Study"
            )

            rv.setImageViewBitmap(R.id.ivStatsDonut, drawTodayDonutBitmap(ctx, studyMs, breakMs, fa))
            rv.setOnClickPendingIntent(R.id.widgetStatsRoot, WidgetActions.openActivityPi(ctx, StudyActivity::class.java, 21))
            return rv
        }

        private fun drawTodayDonutBitmap(ctx: Context, totalStudyMs: Long, totalBreakMs: Long, fa: Boolean): Bitmap {
            val size = 200
            val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            val stroke = 22f
            val pad = stroke * 0.7f
            val rect = RectF(pad, pad, size - pad, size - pad)

            val track = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE; strokeWidth = stroke; color = Color.parseColor("#22FFFFFF")
            }
            c.drawArc(rect, 0f, 360f, false, track)

            val cal = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            }
            val dayStart = cal.timeInMillis
            val dayEnd = dayStart + 86_400_000L
            val now = System.currentTimeMillis()
            val grouped = LinkedHashMap<String, Pair<Int, Long>>()
            StudyManager.getSessionsWithLive(ctx).filter { it.endMillis > dayStart && it.startMillis < dayEnd }.forEach { s ->
                val end = minOf(s.endMillis, minOf(dayEnd, now))
                val ms = s.effectiveStudyMillisIn(dayStart, end)
                if (ms > 0L) {
                    val col = try { Color.parseColor(s.colorHex) } catch (_: Exception) { Color.parseColor("#10B981") }
                    grouped[s.subjectId] = col to ((grouped[s.subjectId]?.second ?: 0L) + ms)
                }
            }

            val slices = grouped.values.toMutableList()
            if (totalBreakMs > 0L) slices.add(Color.parseColor("#64748B") to totalBreakMs)
            val totalAll = slices.sumOf { it.second }.toFloat()

            if (totalAll > 0f) {
                val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE; strokeWidth = stroke; strokeCap = Paint.Cap.BUTT
                }
                val gap = if (slices.size > 1) 4f else 0f
                var start = -90f
                slices.forEach { (col, ms) ->
                    val sweep = (ms / totalAll) * 360f
                    arc.color = col
                    c.drawArc(rect, start + gap / 2f, (sweep - gap).coerceAtLeast(2f), false, arc)
                    start += sweep
                }
            }

            val txtPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textAlign = Paint.Align.CENTER
                textSize = 30f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#94A3B8")
                textAlign = Paint.Align.CENTER
                textSize = 16f
            }
            c.drawText(formatShort(totalStudyMs, fa), size / 2f, size / 2f + 4f, txtPaint)
            c.drawText(if (fa) "مطالعه" else "Study", size / 2f, size / 2f + 26f, subPaint)
            return bmp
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
                WidgetActions.startTimerSession(context, min)
                WidgetActions.refreshAll(context)
            }
            WidgetActions.ACTION_START_STOPWATCH -> {
                WidgetActions.startStopwatchSession(context)
                WidgetActions.refreshAll(context)
            }
            WidgetActions.ACTION_TOGGLE_BREAK -> {
                WidgetActions.toggleBreakSafe(context)
                WidgetActions.refreshAll(context)
            }
            WidgetActions.ACTION_START_STOP -> {
                WidgetActions.stopSessionSafe(context)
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
            val studyOn = StudyManager.isStudyModeEnabled(ctx)
            val onBreak = running && studyOn && StudyManager.isBreakActive(ctx)
            val strictBlocked = FocusStateManager.isStopBlockedByStrict(ctx)
            val subj = try { StudyManager.getSelectedSubject(ctx)?.name } catch (_: Exception) { null }

            val rv = RemoteViews(ctx.packageName, R.layout.widget_pomodoro)
            rv.setTextViewText(R.id.tvPomoTitle, if (fa) "شروع سریع فوکوس" else "Quick Focus")

            if (running) {
                rv.setViewVisibility(R.id.layoutPomoIdle, View.GONE)
                rv.setViewVisibility(R.id.layoutPomoActive, View.VISIBLE)
                WidgetActions.bindChronometer(rv, R.id.chronoPomo, ctx)
                rv.setTextColor(R.id.chronoPomo, Color.parseColor(if (onBreak) "#CBD5E1" else "#34D399"))
                rv.setTextViewText(
                    R.id.tvPomoHint,
                    when {
                        onBreak -> if (fa) "☕ استراحت" else "☕ Break"
                        subj != null -> subj
                        else -> if (fa) "فعال" else "Running"
                    }
                )
                rv.setViewVisibility(R.id.btnPomoBreak, if (studyOn) View.VISIBLE else View.GONE)
                rv.setTextViewText(R.id.btnPomoBreak, if (onBreak) (if (fa) "ادامه" else "Resume") else "Break")
                rv.setInt(R.id.btnPomoBreak, "setBackgroundResource", if (onBreak) R.drawable.bg_widget_btn_break_active else R.drawable.bg_widget_btn_break)
                rv.setTextViewText(R.id.btnPomoStop, if (strictBlocked) (if (fa) "قفل" else "Locked") else (if (fa) "توقف" else "Stop"))
                rv.setInt(R.id.btnPomoStop, "setBackgroundResource", if (strictBlocked) R.drawable.bg_widget_pill_dark else R.drawable.bg_widget_btn_danger)
            } else {
                rv.setViewVisibility(R.id.layoutPomoActive, View.GONE)
                rv.setChronometer(R.id.chronoPomo, SystemClock.elapsedRealtime(), null, false)
                rv.setViewVisibility(R.id.layoutPomoIdle, View.VISIBLE)
                rv.setTextViewText(R.id.tvPomoHint, subj ?: (if (fa) "برای شروع لمس کنید" else "Tap to start"))
                val u = if (fa) "د" else "m"
                rv.setTextViewText(R.id.btnPomo15, "15$u")
                rv.setTextViewText(R.id.btnPomo25, "25$u")
                rv.setTextViewText(R.id.btnPomo45, "45$u")
                rv.setTextViewText(R.id.btnPomo60, "60$u")
            }

            rv.setOnClickPendingIntent(R.id.btnPomo15, broadcastPi(ctx, PomodoroWidget::class.java, WidgetActions.ACTION_START_MIN, 31, WidgetActions.EXTRA_MINUTES, 15))
            rv.setOnClickPendingIntent(R.id.btnPomo25, broadcastPi(ctx, PomodoroWidget::class.java, WidgetActions.ACTION_START_MIN, 32, WidgetActions.EXTRA_MINUTES, 25))
            rv.setOnClickPendingIntent(R.id.btnPomo45, broadcastPi(ctx, PomodoroWidget::class.java, WidgetActions.ACTION_START_MIN, 33, WidgetActions.EXTRA_MINUTES, 45))
            rv.setOnClickPendingIntent(R.id.btnPomo60, broadcastPi(ctx, PomodoroWidget::class.java, WidgetActions.ACTION_START_MIN, 34, WidgetActions.EXTRA_MINUTES, 60))
            rv.setOnClickPendingIntent(R.id.btnPomoStopwatch, broadcastPi(ctx, PomodoroWidget::class.java, WidgetActions.ACTION_START_STOPWATCH, 35))
            rv.setOnClickPendingIntent(R.id.btnPomoBreak, broadcastPi(ctx, PomodoroWidget::class.java, WidgetActions.ACTION_TOGGLE_BREAK, 36))
            rv.setOnClickPendingIntent(R.id.btnPomoStop, broadcastPi(ctx, PomodoroWidget::class.java, WidgetActions.ACTION_START_STOP, 37))
            rv.setOnClickPendingIntent(R.id.widgetPomoRoot, WidgetActions.openActivityPi(ctx, MainActivity::class.java, 38))
            return rv
        }
    }
}

class StudySubjectsWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        appWidgetIds.forEach { id ->
            appWidgetManager.updateAppWidget(id, build(context))
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            WidgetActions.ACTION_SELECT_SUBJECT -> {
                if (!WidgetActions.ensureAuthOrOpenGate(context)) return
                if (!FocusStateManager.isRunning(context)) {
                    val sid = intent.getStringExtra(WidgetActions.EXTRA_SUBJECT_ID)
                    if (!sid.isNullOrBlank()) {
                        StudyManager.setStudyModeEnabled(context, true)
                        StudyManager.setSelectedSubjectId(context, sid)
                    }
                }
                WidgetActions.refreshAll(context)
            }
            WidgetActions.ACTION_START_STOP -> {
                if (FocusStateManager.isRunning(context)) {
                    WidgetActions.stopSessionSafe(context)
                } else {
                    if (!WidgetActions.ensureAuthOrOpenGate(context)) return
                    StudyManager.setStudyModeEnabled(context, true)
                    WidgetActions.startTimerSession(context, 25)
                }
                WidgetActions.refreshAll(context)
            }
            WidgetActions.ACTION_TOGGLE_BREAK -> {
                WidgetActions.toggleBreakSafe(context)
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
            val studyOn = StudyManager.isStudyModeEnabled(ctx)
            val onBreak = running && studyOn && StudyManager.isBreakActive(ctx)
            val strictBlocked = FocusStateManager.isStopBlockedByStrict(ctx)
            val subjects = StudyManager.getSubjects(ctx).take(4)
            val selectedId = StudyManager.getSelectedSubjectId(ctx)
            val todayMs = StudyManager.getTodayStudyMillis(ctx)

            val rv = RemoteViews(ctx.packageName, R.layout.widget_study_subjects)
            rv.setTextViewText(R.id.tvSubjWidgetTitle, if (fa) "انتخاب سریع درس" else "Study Subjects")
            rv.setTextViewText(R.id.tvSubjWidgetToday, StudyManager.formatDuration(todayMs, fa))

            val btnIds = intArrayOf(R.id.btnSubj1, R.id.btnSubj2, R.id.btnSubj3, R.id.btnSubj4)
            if (subjects.isEmpty()) {
                rv.setViewVisibility(R.id.tvSubjEmpty, View.VISIBLE)
                rv.setTextViewText(R.id.tvSubjEmpty, if (fa) "برای افزودن درس لمس کنید" else "Tap to add subjects")
                btnIds.forEach { rv.setViewVisibility(it, View.GONE) }
            } else {
                rv.setViewVisibility(R.id.tvSubjEmpty, View.GONE)
                btnIds.forEachIndexed { idx, viewId ->
                    val subj = subjects.getOrNull(idx)
                    if (subj == null) {
                        rv.setViewVisibility(viewId, View.INVISIBLE)
                    } else {
                        rv.setViewVisibility(viewId, View.VISIBLE)
                        val isSel = subj.id == selectedId
                        val subMs = StudyManager.getTodaySubjectStudyMillis(ctx, subj.id)
                        val label = if (subMs > 0L) {
                            "${subj.name} · ${StudyManager.formatDuration(subMs, fa)}"
                        } else {
                            subj.name
                        }
                        rv.setTextViewText(viewId, if (isSel) "● $label" else label)
                        rv.setInt(viewId, "setBackgroundResource", if (isSel) R.drawable.bg_chip_active else R.drawable.bg_widget_pill_dark)
                        rv.setTextColor(viewId, if (isSel) Color.WHITE else Color.parseColor("#CBD5E1"))
                        rv.setOnClickPendingIntent(
                            viewId,
                            broadcastPi(ctx, StudySubjectsWidget::class.java, WidgetActions.ACTION_SELECT_SUBJECT, 41 + idx, WidgetActions.EXTRA_SUBJECT_ID, extraStr = subj.id)
                        )
                    }
                }
            }

            if (running) {
                rv.setViewVisibility(R.id.btnSubjBreak, if (studyOn) View.VISIBLE else View.GONE)
                rv.setTextViewText(R.id.btnSubjBreak, if (onBreak) (if (fa) "ادامه" else "Resume") else "Break")
                rv.setInt(R.id.btnSubjBreak, "setBackgroundResource", if (onBreak) R.drawable.bg_widget_btn_break_active else R.drawable.bg_widget_btn_break)

                if (strictBlocked) {
                    rv.setTextViewText(R.id.btnSubjAction, if (fa) "قفل سخت‌گیرانه" else "Strict Locked")
                    rv.setTextColor(R.id.btnSubjAction, Color.parseColor("#94A3B8"))
                    rv.setInt(R.id.btnSubjAction, "setBackgroundResource", R.drawable.bg_widget_pill_dark)
                } else {
                    rv.setTextViewText(R.id.btnSubjAction, if (fa) "توقف مطالعه" else "Stop Study")
                    rv.setTextColor(R.id.btnSubjAction, Color.WHITE)
                    rv.setInt(R.id.btnSubjAction, "setBackgroundResource", R.drawable.bg_widget_btn_danger)
                }
            } else {
                rv.setViewVisibility(R.id.btnSubjBreak, View.GONE)
                val selName = subjects.firstOrNull { it.id == selectedId }?.name
                rv.setTextViewText(
                    R.id.btnSubjAction,
                    when {
                        selName != null && fa -> "شروع $selName (۲۵د)"
                        selName != null -> "Start $selName (25m)"
                        fa -> "شروع مطالعه (۲۵د)"
                        else -> "Start Study (25m)"
                    }
                )
                rv.setTextColor(R.id.btnSubjAction, Color.parseColor("#04120D"))
                rv.setInt(R.id.btnSubjAction, "setBackgroundResource", R.drawable.bg_btn_emerald)
            }

            rv.setOnClickPendingIntent(R.id.btnSubjAction, broadcastPi(ctx, StudySubjectsWidget::class.java, WidgetActions.ACTION_START_STOP, 46))
            rv.setOnClickPendingIntent(R.id.btnSubjBreak, broadcastPi(ctx, StudySubjectsWidget::class.java, WidgetActions.ACTION_TOGGLE_BREAK, 47))
            rv.setOnClickPendingIntent(R.id.headerSubjectsWidget, WidgetActions.openActivityPi(ctx, StudyActivity::class.java, 48))
            rv.setOnClickPendingIntent(R.id.tvSubjEmpty, WidgetActions.openActivityPi(ctx, StudyActivity::class.java, 49))
            return rv
        }
    }
}

class CompactLockWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        appWidgetIds.forEach { id ->
            appWidgetManager.updateAppWidget(id, build(context))
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            WidgetActions.ACTION_START_STOP -> {
                if (FocusStateManager.isRunning(context)) {
                    WidgetActions.stopSessionSafe(context)
                } else {
                    WidgetActions.startTimerSession(context, 25)
                }
                WidgetActions.refreshAll(context)
            }
            WidgetActions.ACTION_TOGGLE_BREAK -> {
                WidgetActions.toggleBreakSafe(context)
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
            val studyOn = StudyManager.isStudyModeEnabled(ctx)
            val onBreak = running && studyOn && StudyManager.isBreakActive(ctx)
            val strictBlocked = FocusStateManager.isStopBlockedByStrict(ctx)
            val subj = try { StudyManager.getSelectedSubject(ctx)?.name } catch (_: Exception) { null }

            val rv = RemoteViews(ctx.packageName, R.layout.widget_compact_pill)

            if (running) {
                rv.setViewVisibility(R.id.tvCompactTime, View.GONE)
                rv.setViewVisibility(R.id.chronoCompact, View.VISIBLE)
                WidgetActions.bindChronometer(rv, R.id.chronoCompact, ctx)
                rv.setTextColor(R.id.chronoCompact, Color.parseColor(if (onBreak) "#CBD5E1" else "#34D399"))

                rv.setTextViewText(
                    R.id.tvCompactLabel,
                    when {
                        onBreak -> if (fa) "استراحت" else "Break"
                        subj != null -> subj
                        else -> if (fa) "قفل فعال" else "Locked"
                    }
                )
                rv.setViewVisibility(R.id.btnCompactBreak, if (studyOn) View.VISIBLE else View.GONE)
                rv.setInt(R.id.btnCompactBreak, "setBackgroundResource", if (onBreak) R.drawable.bg_widget_btn_break_active else R.drawable.bg_widget_btn_break)

                if (strictBlocked) {
                    rv.setTextViewText(R.id.btnCompactToggle, "🔒")
                    rv.setTextColor(R.id.btnCompactToggle, Color.parseColor("#94A3B8"))
                    rv.setInt(R.id.btnCompactToggle, "setBackgroundResource", R.drawable.bg_widget_pill_dark)
                } else {
                    rv.setTextViewText(R.id.btnCompactToggle, if (fa) "توقف" else "Stop")
                    rv.setTextColor(R.id.btnCompactToggle, Color.WHITE)
                    rv.setInt(R.id.btnCompactToggle, "setBackgroundResource", R.drawable.bg_widget_btn_danger)
                }
            } else {
                rv.setViewVisibility(R.id.chronoCompact, View.GONE)
                rv.setChronometer(R.id.chronoCompact, SystemClock.elapsedRealtime(), null, false)
                rv.setViewVisibility(R.id.tvCompactTime, View.VISIBLE)
                rv.setViewVisibility(R.id.btnCompactBreak, View.GONE)
                val todayMin = FocusStateManager.getTodayFocusSeconds(ctx) / 60
                rv.setTextViewText(R.id.tvCompactLabel, subj ?: "NyFocusLock")
                rv.setTextViewText(R.id.tvCompactTime, if (fa) "${todayMin}د امروز" else "${todayMin}m today")
                rv.setTextViewText(R.id.btnCompactToggle, if (fa) "قفل" else "Lock")
                rv.setTextColor(R.id.btnCompactToggle, Color.parseColor("#04120D"))
                rv.setInt(R.id.btnCompactToggle, "setBackgroundResource", R.drawable.bg_btn_emerald)
            }

            rv.setOnClickPendingIntent(R.id.btnCompactToggle, broadcastPi(ctx, CompactLockWidget::class.java, WidgetActions.ACTION_START_STOP, 51))
            rv.setOnClickPendingIntent(R.id.btnCompactBreak, broadcastPi(ctx, CompactLockWidget::class.java, WidgetActions.ACTION_TOGGLE_BREAK, 52))
            rv.setOnClickPendingIntent(R.id.widgetCompactRoot, WidgetActions.openActivityPi(ctx, MainActivity::class.java, 53))
            return rv
        }
    }
}
