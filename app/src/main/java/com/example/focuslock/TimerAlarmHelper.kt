package com.example.focuslock

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build

object TimerAlarmHelper {
    private const val PREFS = "focuslock_alarm_prefs"
    private const val KEY_ENABLED = "alarm_enabled"
    private const val KEY_URI = "alarm_ringtone_uri"
    private const val KEY_TITLE = "alarm_ringtone_title"
    private const val KEY_CRESCENDO = "alarm_crescendo_enabled"
    private const val KEY_CRESCENDO_SEC = "alarm_crescendo_seconds"
    private const val KEY_MAX_VOL = "alarm_max_volume_pct"
    private const val KEY_VIBRATE = "alarm_vibrate_enabled"
    private const val KEY_FULLSCREEN = "alarm_fullscreen_enabled"
    private const val KEY_BOOST_MUTED = "alarm_boost_when_muted"
    private const val KEY_VOL_DISMISS = "alarm_volume_key_dismiss"
    private const val KEY_SNOOZE_MIN = "alarm_snooze_minutes"
    private const val KEY_AUTO_SILENCE_MIN = "alarm_auto_silence_minutes"
    private const val KEY_LAST_TRIGGERED_END = "alarm_last_triggered_end_ms"
    private const val KEY_CANCELLED_END = "alarm_cancelled_end_ms"

    const val ACTION_TIMER_EXPIRED = "com.example.focuslock.ACTION_TIMER_EXPIRED"
    const val ACTION_ALARM_STATE = "com.example.focuslock.ACTION_ALARM_STATE"
    const val EXTRA_END_MS = "extra_end_ms"
    const val EXTRA_TOTAL_MS = "extra_total_ms"
    const val EXTRA_SUBJECT_NAME = "extra_subject_name"
    const val EXTRA_IS_TEST = "extra_is_test"

    private const val REQ_ALARM_EXPIRE = 8801

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isAlarmEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLED, true)
    fun setAlarmEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
        if (!enabled) cancelScheduledAlarm(context)
    }

    fun getRingtoneUriString(context: Context): String? =
        prefs(context).getString(KEY_URI, null)?.takeIf { it.isNotBlank() }

    fun getRingtoneTitle(context: Context, isFa: Boolean = FocusStateManager.getLanguage(context) == "fa"): String {
        val saved = prefs(context).getString(KEY_TITLE, null)?.takeIf { it.isNotBlank() }
        if (saved != null && getRingtoneUriString(context) != null) return saved
        return if (isFa) "صدای پیش‌فرض سیستم" else "System Default Alarm"
    }

    fun setRingtoneSelection(context: Context, uriString: String?, title: String?) {
        val e = prefs(context).edit()
        if (uriString.isNullOrBlank()) {
            e.remove(KEY_URI).remove(KEY_TITLE)
        } else {
            e.putString(KEY_URI, uriString).putString(KEY_TITLE, title ?: "Custom Sound")
        }
        e.apply()
    }

    fun resolveEffectiveRingtoneUri(context: Context): Uri? {
        val custom = getRingtoneUriString(context)
        if (!custom.isNullOrBlank()) {
            try {
                return Uri.parse(custom)
            } catch (_: Exception) {}
        }
        return try {
            RingtoneManager.getActualDefaultRingtoneUri(context, RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        } catch (_: Exception) {
            try {
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            } catch (_: Exception) {
                null
            }
        }
    }

    fun isCrescendoEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_CRESCENDO, true)
    fun setCrescendoEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_CRESCENDO, enabled).apply()
    }

    fun getCrescendoSeconds(context: Context): Int = prefs(context).getInt(KEY_CRESCENDO_SEC, 20).coerceIn(5, 120)
    fun setCrescendoSeconds(context: Context, seconds: Int) {
        prefs(context).edit().putInt(KEY_CRESCENDO_SEC, seconds.coerceIn(5, 120)).apply()
    }

    fun getMaxVolumePercent(context: Context): Int = prefs(context).getInt(KEY_MAX_VOL, 85).coerceIn(10, 100)
    fun setMaxVolumePercent(context: Context, pct: Int) {
        prefs(context).edit().putInt(KEY_MAX_VOL, pct.coerceIn(10, 100)).apply()
    }

    fun isVibrateEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_VIBRATE, true)
    fun setVibrateEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_VIBRATE, enabled).apply()
    }

    fun isFullScreenEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_FULLSCREEN, true)
    fun setFullScreenEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_FULLSCREEN, enabled).apply()
    }

    fun isBoostWhenMuted(context: Context): Boolean = prefs(context).getBoolean(KEY_BOOST_MUTED, true)
    fun setBoostWhenMuted(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_BOOST_MUTED, enabled).apply()
    }

    fun isVolumeKeyDismiss(context: Context): Boolean = prefs(context).getBoolean(KEY_VOL_DISMISS, false)
    fun setVolumeKeyDismiss(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_VOL_DISMISS, enabled).apply()
    }

    fun getSnoozeMinutes(context: Context): Int = prefs(context).getInt(KEY_SNOOZE_MIN, 5).coerceIn(1, 60)
    fun setSnoozeMinutes(context: Context, minutes: Int) {
        prefs(context).edit().putInt(KEY_SNOOZE_MIN, minutes.coerceIn(1, 60)).apply()
    }

    fun getAutoSilenceMinutes(context: Context): Int = prefs(context).getInt(KEY_AUTO_SILENCE_MIN, 0).coerceIn(0, 60)
    fun setAutoSilenceMinutes(context: Context, minutes: Int) {
        prefs(context).edit().putInt(KEY_AUTO_SILENCE_MIN, minutes.coerceIn(0, 60)).apply()
    }

    fun getSystemAlarmVolumePercent(context: Context): Int {
        return try {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val cur = am.getStreamVolume(AudioManager.STREAM_ALARM)
            val max = am.getStreamMaxVolume(AudioManager.STREAM_ALARM).coerceAtLeast(1)
            ((cur * 100f) / max).toInt().coerceIn(0, 100)
        } catch (_: Exception) {
            100
        }
    }

    fun canScheduleExactAlarmsCompat(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        return try {
            val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            am.canScheduleExactAlarms()
        } catch (_: Exception) {
            true
        }
    }

    private fun buildExpirePendingIntent(context: Context, endMillis: Long, totalMillis: Long): PendingIntent {
        val intent = Intent(context.applicationContext, FocusActionReceiver::class.java).apply {
            action = ACTION_TIMER_EXPIRED
            putExtra(EXTRA_END_MS, endMillis)
            putExtra(EXTRA_TOTAL_MS, totalMillis)
        }
        return PendingIntent.getBroadcast(
            context.applicationContext,
            REQ_ALARM_EXPIRE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    fun scheduleTimerAlarm(context: Context, endMillis: Long, totalMillis: Long = 0L) {
        if (!isAlarmEnabled(context) || endMillis <= System.currentTimeMillis()) return
        val appCtx = context.applicationContext
        prefs(appCtx).edit().remove(KEY_CANCELLED_END).apply()
        val pi = buildExpirePendingIntent(appCtx, endMillis, totalMillis)
        val am = appCtx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        try {
            am.cancel(pi)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (am.canScheduleExactAlarms()) {
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, endMillis, pi)
                } else {
                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, endMillis, pi)
                }
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, endMillis, pi)
            } else {
                am.setExact(AlarmManager.RTC_WAKEUP, endMillis, pi)
            }
        } catch (_: SecurityException) {
            try {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, endMillis, pi)
            } catch (_: Exception) {}
        } catch (_: Exception) {}
    }

    fun cancelScheduledAlarm(context: Context, cancelledEndMillis: Long = 0L) {
        val appCtx = context.applicationContext
        if (cancelledEndMillis > 0L) {
            prefs(appCtx).edit().putLong(KEY_CANCELLED_END, cancelledEndMillis).apply()
        }
        try {
            val pi = buildExpirePendingIntent(appCtx, 0L, 0L)
            val am = appCtx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            am.cancel(pi)
        } catch (_: Exception) {}
    }

    @Synchronized
    fun onTimerNaturalFinish(context: Context, expectedEndMillis: Long, totalDurationMs: Long = 0L) {
        if (expectedEndMillis <= 0L) return
        val appCtx = context.applicationContext
        val p = prefs(appCtx)
        if (p.getLong(KEY_CANCELLED_END, 0L) == expectedEndMillis) return
        if (p.getLong(KEY_LAST_TRIGGERED_END, 0L) == expectedEndMillis) return
        if (System.currentTimeMillis() - expectedEndMillis > 5 * 60_000L) return
        p.edit().putLong(KEY_LAST_TRIGGERED_END, expectedEndMillis).commit()

        if (!isAlarmEnabled(appCtx)) return

        val subjectName = try { StudyManager.getSelectedSubject(appCtx)?.name } catch (_: Exception) { null }
        val total = if (totalDurationMs > 0L) totalDurationMs else FocusStateManager.getTotalDurationMillis(appCtx)
        launchAlarmService(appCtx, total, subjectName, isTest = false)
    }

    fun startTestAlarm(context: Context) {
        val appCtx = context.applicationContext
        launchAlarmService(appCtx, 0L, null, isTest = true)
    }

    private fun launchAlarmService(context: Context, totalDurationMs: Long, subjectName: String?, isTest: Boolean) {
        val svc = Intent(context, TimerAlarmService::class.java).apply {
            action = TimerAlarmService.ACTION_START_ALARM
            putExtra(EXTRA_TOTAL_MS, totalDurationMs)
            putExtra(EXTRA_SUBJECT_NAME, subjectName ?: "")
            putExtra(EXTRA_IS_TEST, isTest)
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(svc)
            } else {
                context.startService(svc)
            }
        } catch (_: Exception) {
            try { context.startService(svc) } catch (_: Exception) {}
        }
    }

    fun dismissActiveAlarm(context: Context) {
        val appCtx = context.applicationContext
        if (TimerAlarmService.isRinging) {
            try {
                appCtx.startService(Intent(appCtx, TimerAlarmService::class.java).setAction(TimerAlarmService.ACTION_DISMISS_ALARM))
            } catch (_: Exception) {}
        }
        try {
            val nm = appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(TimerAlarmService.ALARM_NOTIFICATION_ID)
        } catch (_: Exception) {}
        TimerAlarmService.isRinging = false
        broadcastAlarmState(appCtx)
    }

    fun snoozeActiveAlarm(context: Context) {
        val appCtx = context.applicationContext
        val mins = getSnoozeMinutes(appCtx)
        dismissActiveAlarm(appCtx)
        val strict = FocusStateManager.isStrictModeEnabled(appCtx)
        FocusStateManager.startTimer(appCtx, mins, strict)
        StudyManager.beginActiveSessionIfIdle(appCtx)
        try {
            val timerSvc = Intent(appCtx, FocusTimerService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                appCtx.startForegroundService(timerSvc)
            } else {
                appCtx.startService(timerSvc)
            }
        } catch (_: Exception) {}
        try { WidgetActions.refreshAll(appCtx) } catch (_: Exception) {}
    }

    fun broadcastAlarmState(context: Context) {
        try {
            context.applicationContext.sendBroadcast(
                Intent(ACTION_ALARM_STATE).setPackage(context.packageName)
            )
        } catch (_: Exception) {}
    }
}
