package org.ny.focuslock

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Process
import android.provider.Settings
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale

data class AppInfo(
    val name: String,
    val packageName: String,
    val icon: Drawable
)

data class AppUsageEntry(
    val app: AppInfo,
    val millis: Long
)

data class BlockLogEntry(
    val id: Long,
    val title: String,
    val packageName: String,
    val reasonCode: String,
    val timestamp: Long
)

data class AppGroup(
    val id: Long,
    val name: String,
    val packages: Set<String>
)

data class ScheduleRule(
    val id: Long,
    val name: String,
    val targetType: String, // "APP" or "GROUP"
    val targetId: String,   // packageName or groupId.toString()
    val startMinute: Int,   // 0..1439
    val endMinute: Int,     // 0..1439
    val days: Set<Int>,     // Calendar.SUNDAY..SATURDAY (1..7)
    val enabled: Boolean
)

data class AppUsageLimit(
    val packageName: String,
    val limitMinutes: Int,
    val enabled: Boolean
)

enum class FocusMode {
    TIMER,
    STOPWATCH
}

object FocusStateManager {
    private const val PREFS_NAME = "focus_lock_prefs"
    private const val KEY_IS_RUNNING = "is_running"
    private const val KEY_MODE = "mode"
    private const val KEY_START_TIME = "start_time"
    private const val KEY_END_TIME = "end_time"
    private const val KEY_TOTAL_DURATION = "total_duration"
    private const val KEY_IS_PAUSED = "is_paused"
    private const val KEY_PAUSED_REMAINING = "paused_remaining_ms"
    private const val KEY_PAUSED_ELAPSED = "paused_elapsed_ms"
    private const val KEY_PAUSED_TOTAL = "paused_total_ms"
    private const val KEY_ACCOUNTED_SECONDS = "accounted_focus_seconds"
    private const val KEY_STRICT_MODE = "strict_mode"
    private const val KEY_KEEP_AWAKE = "keep_awake"
    private const val KEY_PORN_BLOCKER = "porn_blocker"
    private const val KEY_SORT_BY_USAGE = "sort_by_usage"
    private const val KEY_BLOCKED_PACKAGES = "blocked_packages"
    private const val KEY_LAST_BLOCKED_APP = "last_blocked_app"
    private const val KEY_LAST_BLOCK_REASON = "last_block_reason"
    private const val KEY_LANGUAGE = "app_language"
    private const val KEY_STAT_DAY = "stat_day"
    private const val KEY_STAT_SECONDS = "stat_seconds"
    private const val KEY_STAT_BLOCKED = "stat_blocked"
    private const val KEY_BLOCK_LOGS = "block_logs_json"
    private const val KEY_GROUPS = "app_groups_json"
    private const val KEY_SCHEDULES = "schedules_json"
    private const val KEY_USAGE_LIMITS = "usage_limits_json"
    private const val KEY_BLOCKED_WEBSITES = "blocked_websites_set"
    private const val KEY_WEB_BLOCKER_ENABLED = "web_blocker_enabled"
    private const val KEY_WEB_BLOCKER_ALWAYS = "web_blocker_always"

    @Volatile
    private var cachedTodayUsage: Map<String, Long> = emptyMap()
    @Volatile
    private var lastUsageCacheTime: Long = 0L

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getLanguage(context: Context): String =
        prefs(context).getString(KEY_LANGUAGE, "en") ?: "en"

    fun setLanguage(context: Context, lang: String) {
        prefs(context).edit().putString(KEY_LANGUAGE, lang).apply()
        if (!CloudSyncManager.isSuppressed()) CloudSyncManager.onLocalMutation(context)
    }

    fun isStrictModeEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_STRICT_MODE, false)

    fun setStrictModeEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_STRICT_MODE, enabled).apply()
        if (!CloudSyncManager.isSuppressed()) CloudSyncManager.onLocalMutation(context)
    }

    fun isKeepAwakeEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_KEEP_AWAKE, false)

    fun setKeepAwakeEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_KEEP_AWAKE, enabled).apply()
        if (!CloudSyncManager.isSuppressed()) CloudSyncManager.onLocalMutation(context)
    }

    fun isPornBlockerEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_PORN_BLOCKER, false)

    fun setPornBlockerEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_PORN_BLOCKER, enabled).apply()
        if (!CloudSyncManager.isSuppressed()) CloudSyncManager.onLocalMutation(context)
    }

    fun isSortByUsage(context: Context): Boolean =
        prefs(context).getBoolean(KEY_SORT_BY_USAGE, false)

    fun setSortByUsage(context: Context, byUsage: Boolean) {
        prefs(context).edit().putBoolean(KEY_SORT_BY_USAGE, byUsage).apply()
        if (!CloudSyncManager.isSuppressed()) CloudSyncManager.onLocalMutation(context)
    }

    // --- Website Blocker ---
    fun isWebBlockerEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_WEB_BLOCKER_ENABLED, true)

    fun setWebBlockerEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_WEB_BLOCKER_ENABLED, enabled).apply()
        if (!CloudSyncManager.isSuppressed()) CloudSyncManager.onLocalMutation(context)
    }

    fun isWebBlockerAlways(context: Context): Boolean =
        prefs(context).getBoolean(KEY_WEB_BLOCKER_ALWAYS, true)

    fun setWebBlockerAlways(context: Context, always: Boolean) {
        prefs(context).edit().putBoolean(KEY_WEB_BLOCKER_ALWAYS, always).apply()
        if (!CloudSyncManager.isSuppressed()) CloudSyncManager.onLocalMutation(context)
    }

    fun getBlockedWebsites(context: Context): Set<String> =
        prefs(context).getStringSet(KEY_BLOCKED_WEBSITES, emptySet())?.toSet() ?: emptySet()

    fun setBlockedWebsites(context: Context, sites: Set<String>) {
        prefs(context).edit().putStringSet(KEY_BLOCKED_WEBSITES, sites.toSet()).apply()
        if (!CloudSyncManager.isSuppressed()) CloudSyncManager.onLocalMutation(context)
    }

    fun getActiveBlockedWebsites(context: Context): Set<String> {
        if (!isWebBlockerEnabled(context)) return emptySet()
        val sites = getBlockedWebsites(context)
        if (sites.isEmpty()) return emptySet()
        return if (isWebBlockerAlways(context) || isRunning(context)) sites else emptySet()
    }

    // --- Timer & Stopwatch ---
    fun startTimer(context: Context, durationMinutes: Int, strictMode: Boolean) {
        val now = System.currentTimeMillis()
        val totalMs = durationMinutes * 60_000L
        prefs(context).edit()
            .putBoolean(KEY_IS_RUNNING, true)
            .putString(KEY_MODE, FocusMode.TIMER.name)
            .putLong(KEY_START_TIME, now)
            .putLong(KEY_END_TIME, now + totalMs)
            .putLong(KEY_TOTAL_DURATION, totalMs)
            .putBoolean(KEY_STRICT_MODE, strictMode)
            .apply()
        TimerAlarmHelper.scheduleTimerAlarm(context, now + totalMs, totalMs)
    }

    fun startStopwatch(context: Context, strictMode: Boolean) {
        val now = System.currentTimeMillis()
        prefs(context).edit()
            .putBoolean(KEY_IS_RUNNING, true)
            .putString(KEY_MODE, FocusMode.STOPWATCH.name)
            .putLong(KEY_START_TIME, now)
            .putLong(KEY_END_TIME, 0L)
            .putLong(KEY_TOTAL_DURATION, 0L)
            .putBoolean(KEY_STRICT_MODE, strictMode)
            .apply()
    }

    fun stopSession(context: Context) {
        val p = prefs(context)
        val wasRunning = p.getBoolean(KEY_IS_RUNNING, false)
        val mode = getMode(context)
        val start = p.getLong(KEY_START_TIME, System.currentTimeMillis())
        val end = p.getLong(KEY_END_TIME, 0L)
        val totalMs = p.getLong(KEY_TOTAL_DURATION, 0L)
        val now = System.currentTimeMillis()
        val naturalFinish = wasRunning && mode == FocusMode.TIMER && end > 0L && now >= end
        if (wasRunning) {
            val effectiveEnd = if (mode == FocusMode.TIMER && end > 0L) {
                minOf(now, end)
            } else {
                now
            }
            val elapsedSec = ((effectiveEnd - start) / 1000L).toInt().coerceAtLeast(0)
            if (elapsedSec > 0) addFocusSeconds(context, elapsedSec)
        }
        p.edit().putBoolean(KEY_IS_RUNNING, false).apply()
        if (naturalFinish) {
            TimerAlarmHelper.onTimerNaturalFinish(context, end, totalMs)
        } else {
            TimerAlarmHelper.cancelScheduledAlarm(context, if (mode == FocusMode.TIMER) end else 0L)
        }
    }

    fun isRunning(context: Context): Boolean {
        val p = prefs(context)
        if (!p.getBoolean(KEY_IS_RUNNING, false)) return false
        if (getMode(context) == FocusMode.TIMER) {
            val end = p.getLong(KEY_END_TIME, 0L)
            if (System.currentTimeMillis() >= end) {
                stopSession(context)
                return false
            }
        }
        return true
    }

    fun isStopBlockedByStrict(context: Context): Boolean {
        return isRunning(context) &&
            getMode(context) == FocusMode.TIMER &&
            isStrictModeEnabled(context)
    }

    fun getMode(context: Context): FocusMode {
        val name = prefs(context).getString(KEY_MODE, FocusMode.TIMER.name)
        return if (name == FocusMode.STOPWATCH.name) FocusMode.STOPWATCH else FocusMode.TIMER
    }

    fun getStartTimeMillis(context: Context): Long =
        prefs(context).getLong(KEY_START_TIME, 0L)

    fun getEndTimeMillis(context: Context): Long =
        prefs(context).getLong(KEY_END_TIME, 0L)

    fun getTotalDurationMillis(context: Context): Long =
        prefs(context).getLong(KEY_TOTAL_DURATION, 0L)

    fun getRemainingMillis(context: Context): Long {
        if (!isRunning(context)) return 0L
        val end = prefs(context).getLong(KEY_END_TIME, 0L)
        return (end - System.currentTimeMillis()).coerceAtLeast(0L)
    }

    fun getElapsedMillis(context: Context): Long {
        if (!isRunning(context)) return 0L
        val start = prefs(context).getLong(KEY_START_TIME, System.currentTimeMillis())
        return (System.currentTimeMillis() - start).coerceAtLeast(0L)
    }

    fun getTimerProgress(context: Context): Float {
        if (!isRunning(context)) return 1f
        return if (getMode(context) == FocusMode.TIMER) {
            val total = prefs(context).getLong(KEY_TOTAL_DURATION, 1L).coerceAtLeast(1L)
            (getRemainingMillis(context).toFloat() / total.toFloat()).coerceIn(0f, 1f)
        } else {
            1f
        }
    }

    fun extendRunningTimer(context: Context, extraMinutes: Int): Boolean {
        if (!isRunning(context) || getMode(context) != FocusMode.TIMER) return false
        val addMs = extraMinutes * 60_000L
        val p = prefs(context)
        val curEnd = p.getLong(KEY_END_TIME, System.currentTimeMillis())
        val curTotal = p.getLong(KEY_TOTAL_DURATION, 0L)
        p.edit().putLong(KEY_END_TIME, curEnd + addMs).putLong(KEY_TOTAL_DURATION, curTotal + addMs).apply()
        TimerAlarmHelper.scheduleTimerAlarm(context, curEnd + addMs, curTotal + addMs)
        return true
    }

    fun getBlockedPackages(context: Context): Set<String> =
        prefs(context).getStringSet(KEY_BLOCKED_PACKAGES, emptySet())?.toSet() ?: emptySet()

    fun setBlockedPackages(context: Context, packages: Set<String>) {
        prefs(context).edit().putStringSet(KEY_BLOCKED_PACKAGES, packages.toSet()).apply()
        if (!CloudSyncManager.isSuppressed()) CloudSyncManager.onLocalMutation(context)
    }

    // --- Groups ---
    fun getGroups(context: Context): List<AppGroup> {
        val raw = prefs(context).getString(KEY_GROUPS, "[]") ?: "[]"
        val list = mutableListOf<AppGroup>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val pkgsArr = obj.getJSONArray("pkgs")
                val pkgs = mutableSetOf<String>()
                for (j in 0 until pkgsArr.length()) pkgs.add(pkgsArr.getString(j))
                list.add(AppGroup(obj.getLong("id"), obj.getString("name"), pkgs))
            }
        } catch (_: Exception) {}
        return list
    }

    fun saveGroups(context: Context, groups: List<AppGroup>) {
        val arr = JSONArray()
        groups.forEach { g ->
            val pkgsArr = JSONArray()
            g.packages.forEach { pkgsArr.put(it) }
            val obj = JSONObject().apply {
                put("id", g.id)
                put("name", g.name)
                put("pkgs", pkgsArr)
            }
            arr.put(obj)
        }
        prefs(context).edit().putString(KEY_GROUPS, arr.toString()).apply()
        if (!CloudSyncManager.isSuppressed()) CloudSyncManager.onLocalMutation(context)
    }

    // --- Schedules ---
    fun getSchedules(context: Context): List<ScheduleRule> {
        val raw = prefs(context).getString(KEY_SCHEDULES, "[]") ?: "[]"
        val list = mutableListOf<ScheduleRule>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val daysArr = obj.getJSONArray("days")
                val days = mutableSetOf<Int>()
                for (j in 0 until daysArr.length()) days.add(daysArr.getInt(j))
                list.add(
                    ScheduleRule(
                        id = obj.getLong("id"),
                        name = obj.getString("name"),
                        targetType = obj.getString("targetType"),
                        targetId = obj.getString("targetId"),
                        startMinute = obj.getInt("startMin"),
                        endMinute = obj.getInt("endMin"),
                        days = days,
                        enabled = obj.optBoolean("enabled", true)
                    )
                )
            }
        } catch (_: Exception) {}
        return list
    }

    fun saveSchedules(context: Context, schedules: List<ScheduleRule>) {
        val arr = JSONArray()
        schedules.forEach { s ->
            val daysArr = JSONArray()
            s.days.forEach { daysArr.put(it) }
            val obj = JSONObject().apply {
                put("id", s.id)
                put("name", s.name)
                put("targetType", s.targetType)
                put("targetId", s.targetId)
                put("startMin", s.startMinute)
                put("endMin", s.endMinute)
                put("days", daysArr)
                put("enabled", s.enabled)
            }
            arr.put(obj)
        }
        prefs(context).edit().putString(KEY_SCHEDULES, arr.toString()).apply()
        if (!CloudSyncManager.isSuppressed()) CloudSyncManager.onLocalMutation(context)
    }

    fun isScheduleActiveNow(rule: ScheduleRule): Boolean {
        if (!rule.enabled || rule.days.isEmpty()) return false
        val cal = Calendar.getInstance()
        val nowMin = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        val today = cal.get(Calendar.DAY_OF_WEEK)
        val yesterday = if (today == Calendar.SUNDAY) Calendar.SATURDAY else today - 1

        return if (rule.startMinute <= rule.endMinute) {
            today in rule.days && nowMin >= rule.startMinute && nowMin < rule.endMinute
        } else {
            (today in rule.days && nowMin >= rule.startMinute) ||
                (yesterday in rule.days && nowMin < rule.endMinute)
        }
    }

    fun isAppBlockedBySchedule(context: Context, packageName: String): Boolean {
        val schedules = getSchedules(context)
        if (schedules.isEmpty()) return false
        val groupsMap = getGroups(context).associateBy { it.id.toString() }

        return schedules.any { rule ->
            if (!isScheduleActiveNow(rule)) return@any false
            if (rule.targetType == "APP") {
                rule.targetId == packageName
            } else {
                groupsMap[rule.targetId]?.packages?.contains(packageName) == true
            }
        }
    }

    // --- Usage Limits ---
    fun getUsageLimits(context: Context): List<AppUsageLimit> {
        val raw = prefs(context).getString(KEY_USAGE_LIMITS, "[]") ?: "[]"
        val list = mutableListOf<AppUsageLimit>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                list.add(
                    AppUsageLimit(
                        packageName = obj.getString("pkg"),
                        limitMinutes = obj.getInt("limitMin"),
                        enabled = obj.optBoolean("enabled", true)
                    )
                )
            }
        } catch (_: Exception) {}
        return list
    }

    fun saveUsageLimits(context: Context, limits: List<AppUsageLimit>) {
        val arr = JSONArray()
        limits.forEach { l ->
            val obj = JSONObject().apply {
                put("pkg", l.packageName)
                put("limitMin", l.limitMinutes)
                put("enabled", l.enabled)
            }
            arr.put(obj)
        }
        prefs(context).edit().putString(KEY_USAGE_LIMITS, arr.toString()).apply()
        if (!CloudSyncManager.isSuppressed()) CloudSyncManager.onLocalMutation(context)
    }

    fun isAppBlockedByUsageLimit(context: Context, packageName: String): Boolean {
        val limit = getUsageLimits(context).firstOrNull {
            it.enabled && it.packageName == packageName
        } ?: return false

        val now = System.currentTimeMillis()
        if (now - lastUsageCacheTime > 5_000L) {
            cachedTodayUsage = getAppUsageMap(context, days = 1)
            lastUsageCacheTime = now
        }
        val usedMs = cachedTodayUsage[packageName] ?: 0L
        return usedMs >= limit.limitMinutes * 60_000L
    }

    fun checkAppBlockReason(context: Context, packageName: String): String? {
        if (packageName == context.packageName) return null
        if (isRunning(context)) {
            if (isStopBlockedByStrict(context) && packageName == "com.android.settings") {
                return "STRICT_SETTINGS"
            }
            if (getBlockedPackages(context).contains(packageName)) {
                return if (getMode(context) == FocusMode.STOPWATCH) "APP_STOPWATCH" else "APP_TIMER"
            }
        }
        if (isAppBlockedBySchedule(context, packageName)) {
            return "SCHEDULE_BLOCK"
        }
        if (isAppBlockedByUsageLimit(context, packageName)) {
            return "DAILY_LIMIT"
        }
        return null
    }

    fun resolveAppName(context: Context, pkg: String): String {
        return try {
            val pm = context.packageManager
            val info = pm.getApplicationInfo(pkg, 0)
            pm.getApplicationLabel(info).toString()
        } catch (e: Exception) {
            pkg
        }
    }

    fun setLastBlockInfo(context: Context, labelOrPkg: String, reasonCode: String) {
        val label = when (reasonCode) {
            "ADULT_CONTENT" -> "NSFW"
            "WEBSITE_BLOCK" -> labelOrPkg
            else -> resolveAppName(context, labelOrPkg)
        }
        prefs(context).edit()
            .putString(KEY_LAST_BLOCKED_APP, label)
            .putString(KEY_LAST_BLOCK_REASON, reasonCode)
            .apply()
    }

    fun getLastBlockedAppName(context: Context): String =
        prefs(context).getString(KEY_LAST_BLOCKED_APP, "App") ?: "App"

    fun getLastBlockReason(context: Context): String =
        prefs(context).getString(KEY_LAST_BLOCK_REASON, "APP_TIMER") ?: "APP_TIMER"

    fun addBlockLog(context: Context, pkg: String, reasonCode: String, customTitle: String? = null) {
        val now = System.currentTimeMillis()
        val title = customTitle ?: when (reasonCode) {
            "ADULT_CONTENT" -> "Adult Content (${resolveAppName(context, pkg)})"
            else -> resolveAppName(context, pkg)
        }

        val current = getBlockLogs(context).toMutableList()
        current.add(
            0,
            BlockLogEntry(
                id = now,
                title = title,
                packageName = pkg,
                reasonCode = reasonCode,
                timestamp = now
            )
        )
        saveBlockLogs(context, current.take(100))
    }

    fun getBlockLogs(context: Context): List<BlockLogEntry> {
        val raw = prefs(context).getString(KEY_BLOCK_LOGS, "[]") ?: "[]"
        val list = mutableListOf<BlockLogEntry>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                list.add(
                    BlockLogEntry(
                        id = obj.getLong("id"),
                        title = obj.getString("title"),
                        packageName = obj.getString("pkg"),
                        reasonCode = obj.getString("reason"),
                        timestamp = obj.getLong("ts")
                    )
                )
            }
        } catch (_: Exception) {}
        return list
    }

    fun removeBlockLog(context: Context, id: Long) {
        val filtered = getBlockLogs(context).filterNot { it.id == id }
        saveBlockLogs(context, filtered)
    }

    fun clearBlockLogs(context: Context) {
        prefs(context).edit().putString(KEY_BLOCK_LOGS, "[]").apply()
        if (!CloudSyncManager.isSuppressed()) CloudSyncManager.onLocalMutation(context)
    }

    private fun saveBlockLogs(context: Context, logs: List<BlockLogEntry>) {
        val arr = JSONArray()
        logs.forEach { log ->
            val obj = JSONObject().apply {
                put("id", log.id)
                put("title", log.title)
                put("pkg", log.packageName)
                put("reason", log.reasonCode)
                put("ts", log.timestamp)
            }
            arr.put(obj)
        }
        prefs(context).edit().putString(KEY_BLOCK_LOGS, arr.toString()).apply()
        if (!CloudSyncManager.isSuppressed()) CloudSyncManager.onLocalMutation(context)
    }

    private fun ensureTodayStats(context: Context) {
        val cal = Calendar.getInstance()
        val today = cal.get(Calendar.YEAR) * 1000 + cal.get(Calendar.DAY_OF_YEAR)
        val p = prefs(context)
        if (p.getInt(KEY_STAT_DAY, -1) != today) {
            p.edit()
                .putInt(KEY_STAT_DAY, today)
                .putInt(KEY_STAT_SECONDS, 0)
                .putInt(KEY_STAT_BLOCKED, 0)
                .apply()
        }
    }

    private fun addFocusSeconds(context: Context, seconds: Int) {
        ensureTodayStats(context)
        val p = prefs(context)
        val current = p.getInt(KEY_STAT_SECONDS, 0)
        p.edit().putInt(KEY_STAT_SECONDS, current + seconds).apply()
        if (!CloudSyncManager.isSuppressed()) CloudSyncManager.recordTodayStats(context)
    }

    fun incrementBlockedAttempts(context: Context) {
        ensureTodayStats(context)
        val p = prefs(context)
        val current = p.getInt(KEY_STAT_BLOCKED, 0)
        p.edit().putInt(KEY_STAT_BLOCKED, current + 1).apply()
        if (!CloudSyncManager.isSuppressed()) CloudSyncManager.recordTodayStats(context)
    }

    fun getTodayFocusSeconds(context: Context): Int {
        ensureTodayStats(context)
        val saved = prefs(context).getInt(KEY_STAT_SECONDS, 0)
        val live = if (isRunning(context)) {
            (getElapsedMillis(context) / 1000L).toInt().coerceAtLeast(0)
        } else 0
        return saved + live
    }

    fun getTodayBlockedAttempts(context: Context): Int {
        ensureTodayStats(context)
        return prefs(context).getInt(KEY_STAT_BLOCKED, 0)
    }

    fun isAccessibilityEnabled(context: Context): Boolean {
        val enabledServices = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        return enabledServices.contains(context.packageName) &&
            enabledServices.contains("FocusAccessibilityService")
    }

    fun canDrawOverlays(context: Context): Boolean = Settings.canDrawOverlays(context)

    fun hasUsageStatsPermission(context: Context): Boolean {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName
            )
        } else {
            @Suppress("DEPRECATION")
            appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName
            )
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    fun getAppUsageMap(context: Context, days: Int = 1): Map<String, Long> {
        if (!hasUsageStatsPermission(context)) return emptyMap()
        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val now = System.currentTimeMillis()
        val cal = Calendar.getInstance().apply {
            if (days > 1) add(Calendar.DAY_OF_YEAR, -(days - 1))
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val start = cal.timeInMillis

        if (days > 1) {
            val stats = usm.queryAndAggregateUsageStats(start, now)
            return stats.mapValues { it.value.totalTimeInForeground }
                .filterValues { it > 0L }
        }

        val events = usm.queryEvents(start, now)
        val event = UsageEvents.Event()
        val activeStart = mutableMapOf<String, Long>()
        val totals = mutableMapOf<String, Long>()

        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            val pkg = event.packageName ?: continue
            when (event.eventType) {
                1 -> activeStart[pkg] = event.timeStamp
                2, 23 -> {
                    val s = activeStart.remove(pkg) ?: if (!totals.containsKey(pkg)) start else null
                    if (s != null && event.timeStamp > s) {
                        totals[pkg] = (totals[pkg] ?: 0L) + (event.timeStamp - s)
                    }
                }
            }
        }
        val currentFg = activeStart.maxByOrNull { it.value }
        if (currentFg != null && now > currentFg.value && (now - currentFg.value) < 12 * 3_600_000L) {
            totals[currentFg.key] = (totals[currentFg.key] ?: 0L) + (now - currentFg.value)
        }
        return totals.filterValues { it > 0L }
    }

    fun getInstalledUserApps(context: Context): List<AppInfo> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN, null).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val resolveList = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, 0)
        }

        return resolveList
            .map { it.activityInfo.packageName }
            .distinct()
            .filter { it != context.packageName }
            .mapNotNull { pkg ->
                try {
                    val appInfo = pm.getApplicationInfo(pkg, 0)
                    AppInfo(
                        name = pm.getApplicationLabel(appInfo).toString(),
                        packageName = pkg,
                        icon = pm.getApplicationIcon(appInfo)
                    )
                } catch (e: Exception) {
                    null
                }
            }
            .sortedBy { it.name.lowercase(Locale.getDefault()) }
    }

    fun formatMillis(millis: Long): String {
        val totalSeconds = millis / 1000
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60
        return if (hours > 0) {
            String.format(Locale.US, "%02d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%02d:%02d", minutes, seconds)
        }
    }

    fun formatSecondsHMS(totalSeconds: Int): String {
        val h = totalSeconds / 3600
        val m = (totalSeconds % 3600) / 60
        val s = totalSeconds % 60
        return String.format(Locale.US, "%02d:%02d:%02d", h, m, s)
    }

    fun formatUsageShort(millis: Long): String {
        val totalSec = millis / 1000L
        val h = totalSec / 3600L
        val m = (totalSec % 3600L) / 60L
        val s = totalSec % 60L
        return when {
            h > 0 -> "${h}h ${m}m"
            m > 0 -> "${m}m ${s}s"
            else -> "${s}s"
        }
    }

    fun formatTimeOfDay(minuteOfDay: Int): String {
        val h = minuteOfDay / 60
        val m = minuteOfDay % 60
        return String.format(Locale.US, "%02d:%02d", h, m)
    }

    private fun todayDayKey(): String {
        val c = Calendar.getInstance()
        return String.format(Locale.US, "%04d-%02d-%02d", c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH))
    }

    private fun todayStatInt(): Int {
        val c = Calendar.getInstance()
        return c.get(Calendar.YEAR) * 1000 + c.get(Calendar.DAY_OF_YEAR)
    }

    fun hasAnyUserData(context: Context): Boolean {
        val p = prefs(context)
        return getBlockedPackages(context).isNotEmpty() ||
            getBlockedWebsites(context).isNotEmpty() ||
            getGroups(context).isNotEmpty() ||
            getSchedules(context).isNotEmpty() ||
            getUsageLimits(context).isNotEmpty() ||
            getBlockLogs(context).isNotEmpty() ||
            p.getInt(KEY_STAT_SECONDS, 0) > 0 ||
            p.getInt(KEY_STAT_BLOCKED, 0) > 0 ||
            isStrictModeEnabled(context) ||
            isKeepAwakeEnabled(context) ||
            isPornBlockerEnabled(context) ||
            isSortByUsage(context) ||
            !isWebBlockerEnabled(context) ||
            !isWebBlockerAlways(context) ||
            getLanguage(context) != "en"
    }

    fun clearUserDataSilent(context: Context) {
        CloudSyncManager.runSuppressingMutations {
            prefs(context).edit().clear().apply()
            cachedTodayUsage = emptyMap()
            lastUsageCacheTime = 0L
        }
    }

    fun exportCloudJson(context: Context): JSONObject {
        ensureTodayStats(context)
        val p = prefs(context)
        return JSONObject().apply {
            val pkgsArr = JSONArray()
            getBlockedPackages(context).sorted().forEach { pkgsArr.put(it) }
            put("blocked_packages", pkgsArr)

            val websArr = JSONArray()
            getBlockedWebsites(context).sorted().forEach { websArr.put(it) }
            put("blocked_websites", websArr)

            put("groups", try { JSONArray(p.getString(KEY_GROUPS, "[]") ?: "[]") } catch (_: Exception) { JSONArray() })
            put("schedules", try { JSONArray(p.getString(KEY_SCHEDULES, "[]") ?: "[]") } catch (_: Exception) { JSONArray() })
            put("usage_limits", try { JSONArray(p.getString(KEY_USAGE_LIMITS, "[]") ?: "[]") } catch (_: Exception) { JSONArray() })
            put("block_logs", try { JSONArray(p.getString(KEY_BLOCK_LOGS, "[]") ?: "[]") } catch (_: Exception) { JSONArray() })

            put("strict_mode", isStrictModeEnabled(context))
            put("keep_awake", isKeepAwakeEnabled(context))
            put("porn_blocker", isPornBlockerEnabled(context))
            put("sort_by_usage", isSortByUsage(context))
            put("web_blocker_enabled", isWebBlockerEnabled(context))
            put("web_blocker_always", isWebBlockerAlways(context))
            put("language", getLanguage(context))

            put("stat_day", p.getInt(KEY_STAT_DAY, todayStatInt()))
            put("stat_day_key", todayDayKey())
            put("stat_seconds", p.getInt(KEY_STAT_SECONDS, 0).coerceAtLeast(0))
            put("stat_blocked", p.getInt(KEY_STAT_BLOCKED, 0).coerceAtLeast(0))
        }
    }

    fun importCloudJsonSilent(context: Context, obj: JSONObject) {
        CloudSyncManager.runSuppressingMutations {
            val ed = prefs(context).edit()

            val pkgs = linkedSetOf<String>()
            obj.optJSONArray("blocked_packages")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val s = arr.optString(i, "").trim()
                    if (s.isNotEmpty()) pkgs.add(s)
                }
            }
            ed.putStringSet(KEY_BLOCKED_PACKAGES, pkgs)

            val webs = linkedSetOf<String>()
            obj.optJSONArray("blocked_websites")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val s = arr.optString(i, "").trim().lowercase(Locale.US)
                    if (s.isNotEmpty()) webs.add(s)
                }
            }
            ed.putStringSet(KEY_BLOCKED_WEBSITES, webs)

            ed.putString(KEY_GROUPS, (obj.optJSONArray("groups") ?: JSONArray()).toString())
            ed.putString(KEY_SCHEDULES, (obj.optJSONArray("schedules") ?: JSONArray()).toString())
            ed.putString(KEY_USAGE_LIMITS, (obj.optJSONArray("usage_limits") ?: JSONArray()).toString())
            ed.putString(KEY_BLOCK_LOGS, (obj.optJSONArray("block_logs") ?: JSONArray()).toString())

            ed.putBoolean(KEY_STRICT_MODE, obj.optBoolean("strict_mode", false))
            ed.putBoolean(KEY_KEEP_AWAKE, obj.optBoolean("keep_awake", false))
            ed.putBoolean(KEY_PORN_BLOCKER, obj.optBoolean("porn_blocker", false))
            ed.putBoolean(KEY_SORT_BY_USAGE, obj.optBoolean("sort_by_usage", false))
            ed.putBoolean(KEY_WEB_BLOCKER_ENABLED, obj.optBoolean("web_blocker_enabled", true))
            ed.putBoolean(KEY_WEB_BLOCKER_ALWAYS, obj.optBoolean("web_blocker_always", true))
            val lang = obj.optString("language", "en").trim().lowercase(Locale.US)
            ed.putString(KEY_LANGUAGE, if (lang == "fa") "fa" else "en")

            val tInt = todayStatInt()
            val tKey = todayDayKey()
            val cKey = obj.optString("stat_day_key", "").trim()
            val cDay = obj.optInt("stat_day", -1)
            val isToday = (cKey.isNotEmpty() && cKey == tKey) || (cKey.isEmpty() && cDay == tInt)
            ed.putInt(KEY_STAT_DAY, tInt)
            if (isToday) {
                ed.putInt(KEY_STAT_SECONDS, obj.optInt("stat_seconds", 0).coerceAtLeast(0))
                ed.putInt(KEY_STAT_BLOCKED, obj.optInt("stat_blocked", 0).coerceAtLeast(0))
            } else {
                ed.putInt(KEY_STAT_SECONDS, 0)
                ed.putInt(KEY_STAT_BLOCKED, 0)
            }

            ed.apply()
        }
    }
}
