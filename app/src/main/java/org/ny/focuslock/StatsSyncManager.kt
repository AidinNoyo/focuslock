package org.ny.focuslock

import android.app.Activity
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

object StatsSyncManager {
    private const val PREF = "focuslock_stats_sync"
    private const val KEY_LAST_SYNC_MS = "last_sync_ms"
    private const val KEY_LAST_ATTEMPT_MS = "last_attempt_ms"
    private const val KEY_LAST_HASH = "last_sync_hash"
    private const val MIN_ATTEMPT_INTERVAL_MS = 45_000L
    private const val UNCHANGED_COOLDOWN_MS = 10 * 60_000L

    private val io = Executors.newSingleThreadExecutor()
    private val inFlight = AtomicBoolean(false)
    private val watcherRegistered = AtomicBoolean(false)

    data class LocalStats(
        val dayKey: String,
        val focusSeconds: Int,
        val studySeconds: Int,
        val screenTimeSeconds: Int,
        val blockedAttempts: Int,
        val tasksCompleted: Int,
        val lockedAppsCount: Int,
        val topAppsJson: JSONArray,
        val payloadHash: String
    )

    fun initNetworkWatcher(context: Context) {
        val appCtx = context.applicationContext
        if (!watcherRegistered.compareAndSet(false, true)) return
        try {
            val cm = appCtx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                    val ok = networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                        networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                    if (ok) maybeSyncInBackground(appCtx)
                }
            })
        } catch (_: Exception) {
        }
    }

    fun collectLocalStats(context: Context): LocalStats {
        val appCtx = context.applicationContext
        val dayKey = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val focusSec = FocusStateManager.getTodayFocusSeconds(appCtx).coerceAtLeast(0)
        val studySec = (StudyManager.getTodayStudyMillis(appCtx) / 1000L).toInt().coerceAtLeast(0)
        val blocked = FocusStateManager.getTodayBlockedAttempts(appCtx).coerceAtLeast(0)
        val tasksDone = TodoManager.getCompletedCount(appCtx).coerceAtLeast(0)
        val lockedApps = FocusStateManager.getBlockedPackages(appCtx).size.coerceAtLeast(0)

        var screenSec = 0
        val topArr = JSONArray()
        try {
            if (FocusStateManager.hasUsageStatsPermission(appCtx)) {
                val map = FocusStateManager.getAppUsageMap(appCtx, 1)
                val totalMs = map.values.sum().coerceAtLeast(0L)
                screenSec = (totalMs / 1000L).toInt().coerceAtLeast(0)
                val pm = appCtx.packageManager
                map.entries
                    .sortedByDescending { it.value }
                    .take(8)
                    .forEach { (pkg, ms) ->
                        val sec = (ms / 1000L).toInt().coerceAtLeast(0)
                        if (sec > 0) {
                            val label = try {
                                val ai = pm.getApplicationInfo(pkg, 0)
                                pm.getApplicationLabel(ai).toString().take(48)
                            } catch (_: Exception) {
                                pkg.substringAfterLast('.').take(48)
                            }
                            topArr.put(JSONObject().apply {
                                put("pkg", pkg.take(96))
                                put("label", label)
                                put("seconds", sec)
                            })
                        }
                    }
            }
        } catch (_: Exception) {
        }

        val canonical = "$dayKey|$focusSec|$studySec|$screenSec|$blocked|$tasksDone|$lockedApps|${topArr.length()}"
        val digest = MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray(Charsets.UTF_8))
        val hash = digest.joinToString("") { "%02x".format(it) }.take(32)

        return LocalStats(
            dayKey = dayKey,
            focusSeconds = focusSec,
            studySeconds = studySec,
            screenTimeSeconds = screenSec,
            blockedAttempts = blocked,
            tasksCompleted = tasksDone,
            lockedAppsCount = lockedApps,
            topAppsJson = topArr,
            payloadHash = hash
        )
    }

    fun getLastSyncTimestampMs(context: Context): Long {
        return context.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .getLong(KEY_LAST_SYNC_MS, 0L)
    }

    fun maybeSyncInBackground(context: Context) {
        val appCtx = context.applicationContext
        if (!AuthApi.isLoggedIn(appCtx) || AuthApi.isBanned(appCtx)) return
        if (!AuthApi.hasValidatedInternet(appCtx)) return

        val p = appCtx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (now - p.getLong(KEY_LAST_ATTEMPT_MS, 0L) < MIN_ATTEMPT_INTERVAL_MS) return
        if (!inFlight.compareAndSet(false, true)) return

        io.execute {
            try {
                val snap = collectLocalStats(appCtx)
                val lastHash = p.getString(KEY_LAST_HASH, "") ?: ""
                val lastSync = p.getLong(KEY_LAST_SYNC_MS, 0L)
                if (snap.payloadHash == lastHash && (now - lastSync) < UNCHANGED_COOLDOWN_MS) {
                    return@execute
                }
                p.edit().putLong(KEY_LAST_ATTEMPT_MS, System.currentTimeMillis()).apply()
                val res = AuthApi.syncStatsSync(appCtx, toJson(snap))
                if (res.ok) {
                    p.edit()
                        .putLong(KEY_LAST_SYNC_MS, System.currentTimeMillis())
                        .putString(KEY_LAST_HASH, snap.payloadHash)
                        .apply()
                }
            } catch (_: Exception) {
            } finally {
                inFlight.set(false)
            }
        }
    }

    fun syncNow(ctx: Context, onDone: (AuthApi.Result) -> Unit) {
        val appCtx = ctx.applicationContext
        if (!AuthApi.isLoggedIn(appCtx)) {
            onDone(AuthApi.Result(false, "Unauthorized", unauthorized = true))
            return
        }
        val act = ctx as? Activity
        io.execute {
            CloudSyncManager.syncBlocking(appCtx, forcePullIfClean = true)
            val snap = collectLocalStats(appCtx)
            val res = AuthApi.syncStatsSync(appCtx, toJson(snap))
            if (res.ok) {
                appCtx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
                    .putLong(KEY_LAST_SYNC_MS, System.currentTimeMillis())
                    .putLong(KEY_LAST_ATTEMPT_MS, System.currentTimeMillis())
                    .putString(KEY_LAST_HASH, snap.payloadHash)
                    .apply()
            }
            if (act != null && !act.isFinishing && !act.isDestroyed) {
                act.runOnUiThread {
                    if (!act.isFinishing && !act.isDestroyed) onDone(res)
                }
            } else {
                onDone(res)
            }
        }
    }

    private fun toJson(s: LocalStats): JSONObject {
        return JSONObject().apply {
            put("day_key", s.dayKey)
            put("focus_seconds", s.focusSeconds)
            put("study_seconds", s.studySeconds)
            put("screen_time_seconds", s.screenTimeSeconds)
            put("blocked_attempts", s.blockedAttempts)
            put("tasks_completed", s.tasksCompleted)
            put("locked_apps_count", s.lockedAppsCount)
            put("top_apps", s.topAppsJson)
            put("payload_hash", s.payloadHash)
        }
    }
}
