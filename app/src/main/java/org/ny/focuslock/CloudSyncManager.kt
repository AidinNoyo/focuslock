package org.ny.focuslock

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

object CloudSyncManager {
    private const val PREF = "focuslock_cloud_sync"
    private const val BACKUP_PREF = "focuslock_cloud_user_backup"

    private const val KEY_SYNCED_UID = "synced_user_id"
    private const val KEY_SERVER_REV = "server_revision"
    private const val KEY_LAST_SYNC_MS = "last_sync_ms"
    private const val KEY_PENDING_DIRTY = "pending_dirty"
    private const val KEY_DIRTY_SEQ = "dirty_seq"
    private const val KEY_PENDING_LEGACY = "pending_legacy_merge"
    private const val KEY_CLEARED_BY_LOGOUT = "workspace_cleared_by_logout"
    private const val KEY_TOMBSTONES = "tombstones_json"
    private const val KEY_REVIVED = "revived_ids_json"
    private const val KEY_DAILY_QUEUE = "daily_stats_queue_json"

    private const val RESUME_PULL_COOLDOWN_MS = 20_000L
    private const val MUTATION_DEBOUNCE_MS = 320L

    private val TOMBSTONE_CATS = arrayOf(
        "study_subjects",
        "study_sessions",
        "todo_folders",
        "todo_items",
        "block_logs",
        "app_groups",
        "schedules"
    )

    interface SyncListener {
        fun onCloudDataUpdated()
    }

    private val scheduler = Executors.newSingleThreadScheduledExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArraySet<SyncListener>()
    private val watcherRegistered = AtomicBoolean(false)
    private val syncInFlight = AtomicBoolean(false)
    private val stateLock = Any()
    private val dirtySeqCache = AtomicLong(-1L)

    @Volatile
    private var scheduledPush: ScheduledFuture<*>? = null

    private val suppressDepth = object : ThreadLocal<Int>() {
        override fun initialValue(): Int = 0
    }

    fun addListener(listener: SyncListener) {
        listeners.add(listener)
    }

    fun removeListener(listener: SyncListener) {
        listeners.remove(listener)
    }

    private fun notifyListeners() {
        mainHandler.post {
            listeners.forEach { l ->
                try {
                    l.onCloudDataUpdated()
                } catch (_: Exception) {
                }
            }
        }
    }

    fun isSuppressed(): Boolean = (suppressDepth.get() ?: 0) > 0

    fun <T> runSuppressingMutations(block: () -> T): T {
        val cur = suppressDepth.get() ?: 0
        suppressDepth.set(cur + 1)
        return try {
            block()
        } finally {
            suppressDepth.set(cur)
        }
    }

    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    private fun getDirtySeq(ctx: Context): Long {
        val cached = dirtySeqCache.get()
        if (cached >= 0L) return cached
        val stored = prefs(ctx).getLong(KEY_DIRTY_SEQ, 0L)
        dirtySeqCache.compareAndSet(-1L, stored)
        return dirtySeqCache.get().coerceAtLeast(stored)
    }

    private fun bumpDirtySeq(ctx: Context): Long {
        val cur = getDirtySeq(ctx) + 1L
        dirtySeqCache.set(cur)
        prefs(ctx).edit()
            .putLong(KEY_DIRTY_SEQ, cur)
            .putBoolean(KEY_PENDING_DIRTY, true)
            .apply()
        return cur
    }

    fun initNetworkWatcher(context: Context) {
        val appCtx = context.applicationContext
        if (!watcherRegistered.compareAndSet(false, true)) return
        try {
            val cm = appCtx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                    val ok = networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                        networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                    if (ok && AuthApi.isLoggedIn(appCtx) && !AuthApi.isBanned(appCtx)) {
                        schedulePush(appCtx, 150L)
                    }
                }
            })
        } catch (_: Exception) {
        }
    }

    fun getLastSyncTimestampMs(context: Context): Long =
        prefs(context).getLong(KEY_LAST_SYNC_MS, 0L)

    fun hasPendingChanges(context: Context): Boolean {
        val p = prefs(context)
        if (p.getBoolean(KEY_PENDING_DIRTY, false)) return true
        val dq = p.getString(KEY_DAILY_QUEUE, null) ?: return false
        return try {
            JSONObject(dq).length() > 0
        } catch (_: Exception) {
            false
        }
    }

    fun onLocalMutation(context: Context) {
        if (isSuppressed()) return
        val appCtx = context.applicationContext
        synchronized(stateLock) {
            bumpDirtySeq(appCtx)
            prefs(appCtx).edit().putBoolean(KEY_CLEARED_BY_LOGOUT, false).apply()
            val u = AuthApi.getSavedUser(appCtx)
            if (u != null) {
                saveUserBackupLocked(appCtx, u.id)
            }
        }
        if (AuthApi.isLoggedIn(appCtx) && !AuthApi.isBanned(appCtx)) {
            schedulePush(appCtx, MUTATION_DEBOUNCE_MS)
        }
    }

    fun recordChanges(
        context: Context,
        category: String,
        removedIds: Collection<String>,
        addedOrUpdatedIds: Collection<String>
    ) {
        if (isSuppressed()) return
        val appCtx = context.applicationContext
        val now = System.currentTimeMillis()
        synchronized(stateLock) {
            if (removedIds.isNotEmpty() || addedOrUpdatedIds.isNotEmpty()) {
                val tomb = readTombstonesLocked(appCtx)
                val catMap = tomb.optJSONObject(category) ?: JSONObject()
                val revived = readRevivedLocked(appCtx)
                val revArr = jsonArrayToMutableSet(revived.optJSONArray(category))

                for (id in removedIds) {
                    val clean = id.trim()
                    if (clean.isNotEmpty()) {
                        catMap.put(clean, now)
                        revArr.remove(clean)
                    }
                }
                for (id in addedOrUpdatedIds) {
                    val clean = id.trim()
                    if (clean.isNotEmpty()) {
                        catMap.remove(clean)
                        revArr.add(clean)
                    }
                }
                tomb.put(category, catMap)
                val newRev = JSONArray()
                revArr.forEach { newRev.put(it) }
                revived.put(category, newRev)

                prefs(appCtx).edit()
                    .putString(KEY_TOMBSTONES, tomb.toString())
                    .putString(KEY_REVIVED, revived.toString())
                    .apply()
            }
            bumpDirtySeq(appCtx)
            prefs(appCtx).edit().putBoolean(KEY_CLEARED_BY_LOGOUT, false).apply()
            val u = AuthApi.getSavedUser(appCtx)
            if (u != null) {
                saveUserBackupLocked(appCtx, u.id)
            }
        }
        if (AuthApi.isLoggedIn(appCtx) && !AuthApi.isBanned(appCtx)) {
            schedulePush(appCtx, MUTATION_DEBOUNCE_MS)
        }
    }

    fun enqueueDailyStatsOverride(
        context: Context,
        dayKey: String,
        focusSeconds: Int,
        blockedAttempts: Int
    ) {
        if (isSuppressed()) return
        val dk = dayKey.trim()
        if (!Regex("^\\d{4}-\\d{2}-\\d{2}$").matches(dk)) return
        val appCtx = context.applicationContext
        val studySec = (StudyManager.getStudyMillisForDayKey(appCtx, dk) / 1000L).toInt().coerceAtLeast(0)
        synchronized(stateLock) {
            val q = readDailyQueueLocked(appCtx)
            val prev = q.optJSONObject(dk) ?: JSONObject()
            val entry = JSONObject().apply {
                put("day_key", dk)
                put("focus_seconds", maxOf(prev.optInt("focus_seconds", 0), focusSeconds.coerceAtLeast(0)))
                put("study_seconds", maxOf(prev.optInt("study_seconds", 0), studySec))
                put("screen_time_seconds", prev.optInt("screen_time_seconds", 0))
                put("blocked_attempts", maxOf(prev.optInt("blocked_attempts", 0), blockedAttempts.coerceAtLeast(0)))
                put("tasks_completed", prev.optInt("tasks_completed", TodoManager.getCompletedCount(appCtx)))
                put("locked_apps_count", prev.optInt("locked_apps_count", FocusStateManager.getBlockedPackages(appCtx).size))
                put("top_apps", prev.optJSONArray("top_apps") ?: JSONArray())
            }
            q.put(dk, entry)
            trimDailyQueueLocked(q)
            prefs(appCtx).edit()
                .putString(KEY_DAILY_QUEUE, q.toString())
                .putBoolean(KEY_PENDING_DIRTY, true)
                .apply()
        }
        if (AuthApi.isLoggedIn(appCtx) && !AuthApi.isBanned(appCtx)) {
            schedulePush(appCtx, MUTATION_DEBOUNCE_MS)
        }
    }

    fun recordTodayStats(context: Context) {
        if (isSuppressed()) return
        val appCtx = context.applicationContext
        val snap = StatsSyncManager.collectLocalStats(appCtx)
        synchronized(stateLock) {
            val q = readDailyQueueLocked(appCtx)
            val entry = JSONObject().apply {
                put("day_key", snap.dayKey)
                put("focus_seconds", snap.focusSeconds)
                put("study_seconds", snap.studySeconds)
                put("screen_time_seconds", snap.screenTimeSeconds)
                put("blocked_attempts", snap.blockedAttempts)
                put("tasks_completed", snap.tasksCompleted)
                put("locked_apps_count", snap.lockedAppsCount)
                put("top_apps", snap.topAppsJson)
                put("payload_hash", snap.payloadHash)
            }
            q.put(snap.dayKey, entry)
            trimDailyQueueLocked(q)
            prefs(appCtx).edit().putString(KEY_DAILY_QUEUE, q.toString()).apply()
        }
    }

    private fun schedulePush(appCtx: Context, delayMs: Long) {
        try {
            scheduledPush?.cancel(false)
        } catch (_: Exception) {
        }
        scheduledPush = scheduler.schedule({
            syncInternalBlocking(appCtx, forcePullIfClean = false)
        }, delayMs, TimeUnit.MILLISECONDS)
    }

    fun bootstrapAfterLogin(context: Context, onDone: ((Boolean) -> Unit)? = null) {
        val appCtx = context.applicationContext
        scheduler.execute {
            val ok = syncInternalBlocking(appCtx, forcePullIfClean = true)
            if (onDone != null) {
                mainHandler.post { onDone(ok) }
            }
        }
    }

    fun maybeSyncOnResume(context: Context) {
        val appCtx = context.applicationContext
        if (!AuthApi.isLoggedIn(appCtx) || AuthApi.isBanned(appCtx)) return
        if (!AuthApi.hasValidatedInternet(appCtx)) return
        val p = prefs(appCtx)
        val u = AuthApi.getSavedUser(appCtx) ?: return
        val needSwitchOrInit = p.getInt(KEY_SYNCED_UID, 0) != u.id
        val dirty = hasPendingChanges(appCtx)
        val stale = (System.currentTimeMillis() - p.getLong(KEY_LAST_SYNC_MS, 0L)) >= RESUME_PULL_COOLDOWN_MS
        if (needSwitchOrInit || dirty || stale) {
            scheduler.execute {
                syncInternalBlocking(appCtx, forcePullIfClean = true)
            }
        }
    }

    fun flushNow(context: Context, onDone: ((Boolean) -> Unit)? = null) {
        val appCtx = context.applicationContext
        scheduler.execute {
            val ok = syncInternalBlocking(appCtx, forcePullIfClean = true)
            if (onDone != null) {
                mainHandler.post { onDone(ok) }
            }
        }
    }

    fun syncBlocking(context: Context, forcePullIfClean: Boolean = true): Boolean {
        return syncInternalBlocking(context.applicationContext, forcePullIfClean)
    }

    fun prepareAndLogout(context: Context, onUiDone: () -> Unit) {
        val appCtx = context.applicationContext
        if (FocusStateManager.isRunning(appCtx)) {
            FocusStateManager.stopSession(appCtx)
            StudyManager.finalizeActiveSession(appCtx)
            try {
                WidgetActions.refreshAll(appCtx)
            } catch (_: Exception) {
            }
            try {
                appCtx.startService(
                    Intent(appCtx, FocusTimerService::class.java).setAction(FocusTimerService.ACTION_STOP)
                )
            } catch (_: Exception) {
            }
        }

        scheduler.execute {
            val u = AuthApi.getSavedUser(appCtx)
            if (u != null && AuthApi.hasValidatedInternet(appCtx) && (hasPendingChanges(appCtx) || prefs(appCtx).getInt(KEY_SYNCED_UID, 0) == 0)) {
                syncInternalBlocking(appCtx, forcePullIfClean = false)
            }
            synchronized(stateLock) {
                if (u != null) {
                    saveUserBackupLocked(appCtx, u.id)
                }
                runSuppressingMutations {
                    FocusStateManager.clearUserDataSilent(appCtx)
                    StudyManager.clearUserDataSilent(appCtx)
                    TodoManager.clearUserDataSilent(appCtx)
                }
                val nextSeq = getDirtySeq(appCtx) + 1L
                dirtySeqCache.set(nextSeq)
                prefs(appCtx).edit()
                    .putInt(KEY_SYNCED_UID, 0)
                    .putLong(KEY_SERVER_REV, 0L)
                    .putLong(KEY_LAST_SYNC_MS, 0L)
                    .putBoolean(KEY_PENDING_DIRTY, false)
                    .putBoolean(KEY_PENDING_LEGACY, false)
                    .putBoolean(KEY_CLEARED_BY_LOGOUT, true)
                    .putLong(KEY_DIRTY_SEQ, nextSeq)
                    .remove(KEY_TOMBSTONES)
                    .remove(KEY_REVIVED)
                    .remove(KEY_DAILY_QUEUE)
                    .apply()
            }
            AuthApi.logout(appCtx)
            try {
                WidgetActions.refreshAll(appCtx)
            } catch (_: Exception) {
            }
            mainHandler.post { onUiDone() }
        }
    }

    private fun syncInternalBlocking(appCtx: Context, forcePullIfClean: Boolean): Boolean {
        if (!AuthApi.isLoggedIn(appCtx) || AuthApi.isBanned(appCtx) || !AuthApi.hasValidatedInternet(appCtx)) return false
        if (!syncInFlight.compareAndSet(false, true)) return false

        return try {
            val u = AuthApi.getSavedUser(appCtx) ?: return false

            var needPush = false
            var isLegacyMerge = false
            var baseRevision = 0L
            var capturedSeq = 0L
            var payload: JSONObject? = null
            var restoredFromBackup = false

            synchronized(stateLock) {
                val p = prefs(appCtx)
                val syncedUid = p.getInt(KEY_SYNCED_UID, 0)

                if (syncedUid != 0 && syncedUid != u.id) {
                    saveUserBackupLocked(appCtx, syncedUid)
                    runSuppressingMutations {
                        FocusStateManager.clearUserDataSilent(appCtx)
                        StudyManager.clearUserDataSilent(appCtx)
                        TodoManager.clearUserDataSilent(appCtx)
                    }
                    p.edit()
                        .putInt(KEY_SYNCED_UID, 0)
                        .putLong(KEY_SERVER_REV, 0L)
                        .putBoolean(KEY_PENDING_DIRTY, false)
                        .putBoolean(KEY_PENDING_LEGACY, false)
                        .putBoolean(KEY_CLEARED_BY_LOGOUT, true)
                        .remove(KEY_TOMBSTONES)
                        .remove(KEY_REVIVED)
                        .remove(KEY_DAILY_QUEUE)
                        .apply()
                }

                val nowSyncedUid = p.getInt(KEY_SYNCED_UID, 0)
                if (nowSyncedUid == 0) {
                    val clearedByLogout = p.getBoolean(KEY_CLEARED_BY_LOGOUT, false)
                    val hasWorkspaceData = FocusStateManager.hasAnyUserData(appCtx) ||
                        StudyManager.hasAnyUserData(appCtx) ||
                        TodoManager.hasAnyUserData(appCtx)

                    if (!clearedByLogout && hasWorkspaceData) {
                        p.edit()
                            .putInt(KEY_SYNCED_UID, u.id)
                            .putBoolean(KEY_PENDING_LEGACY, true)
                            .putBoolean(KEY_PENDING_DIRTY, true)
                            .apply()
                    } else {
                        val bkp = readUserBackupLocked(appCtx, u.id)
                        if (bkp != null) {
                            val bDirty = bkp.optBoolean("pending_dirty", false)
                            val bRev = bkp.optLong("server_revision", 0L)
                            val bData = bkp.optJSONObject("data")
                            if (bData != null) {
                                runSuppressingMutations {
                                    applyWorkspaceDataSilentLocked(appCtx, bData)
                                }
                                restoredFromBackup = true
                            }
                            p.edit()
                                .putInt(KEY_SYNCED_UID, u.id)
                                .putLong(KEY_SERVER_REV, bRev)
                                .putBoolean(KEY_PENDING_DIRTY, bDirty)
                                .putBoolean(KEY_PENDING_LEGACY, bkp.optBoolean("pending_legacy_merge", false))
                                .putString(KEY_TOMBSTONES, bkp.optJSONObject("tombstones")?.toString() ?: "{}")
                                .putString(KEY_REVIVED, bkp.optJSONObject("revived_ids")?.toString() ?: "{}")
                                .putString(KEY_DAILY_QUEUE, bkp.optJSONObject("daily_stats_queue")?.toString() ?: "{}")
                                .putBoolean(KEY_CLEARED_BY_LOGOUT, false)
                                .apply()
                        } else {
                            p.edit()
                                .putInt(KEY_SYNCED_UID, u.id)
                                .putLong(KEY_SERVER_REV, 0L)
                                .putBoolean(KEY_PENDING_DIRTY, false)
                                .putBoolean(KEY_PENDING_LEGACY, false)
                                .putBoolean(KEY_CLEARED_BY_LOGOUT, false)
                                .apply()
                        }
                    }
                }

                recordTodayStatsInternalLocked(appCtx)

                isLegacyMerge = p.getBoolean(KEY_PENDING_LEGACY, false)
                needPush = isLegacyMerge || hasPendingChanges(appCtx)
                baseRevision = p.getLong(KEY_SERVER_REV, 0L)
                capturedSeq = getDirtySeq(appCtx)

                if (needPush) {
                    payload = JSONObject().apply {
                        put("base_revision", baseRevision)
                        put("is_legacy_merge", isLegacyMerge)
                        put("data", collectWorkspaceDataLocked(appCtx))
                        put("tombstones", readTombstonesLocked(appCtx))
                        put("revived_ids", readRevivedLocked(appCtx))
                        put("daily_stats_batch", collectDailyStatsBatchLocked(appCtx))
                    }
                }
            }

            if (needPush && payload != null) {
                val res = AuthApi.pushCloudSync(appCtx, payload!!)
                if (!res.ok) {
                    synchronized(stateLock) {
                        saveUserBackupLocked(appCtx, u.id)
                    }
                    return false
                }
                var updatedUi = restoredFromBackup
                var needFollowUpPush = false
                synchronized(stateLock) {
                    val p = prefs(appCtx)
                    val curSeq = getDirtySeq(appCtx)
                    val ed = p.edit()
                        .putLong(KEY_SERVER_REV, res.revision)
                        .putLong(KEY_LAST_SYNC_MS, System.currentTimeMillis())
                        .putBoolean(KEY_PENDING_LEGACY, false)

                    if (curSeq == capturedSeq) {
                        ed.putBoolean(KEY_PENDING_DIRTY, false)
                        ed.remove(KEY_REVIVED)
                        if (res.tombstones != null) {
                            ed.putString(KEY_TOMBSTONES, res.tombstones.toString())
                        }
                        prunePastDailyQueueLocked(ed, readDailyQueueLocked(appCtx))
                        res.data?.let { serverMerged ->
                            runSuppressingMutations {
                                applyWorkspaceDataSilentLocked(appCtx, serverMerged)
                            }
                            updatedUi = true
                        }
                    } else {
                        needFollowUpPush = true
                    }
                    ed.apply()
                    saveUserBackupLocked(appCtx, u.id)
                }
                if (updatedUi) notifyListeners()
                if (needFollowUpPush) schedulePush(appCtx, 120L)
                true
            } else if (forcePullIfClean) {
                val res = AuthApi.fetchCloudStateSync(appCtx)
                if (!res.ok) return false
                var updatedUi = restoredFromBackup
                synchronized(stateLock) {
                    val p = prefs(appCtx)
                    val curSeq = getDirtySeq(appCtx)
                    val localRev = p.getLong(KEY_SERVER_REV, 0L)
                    if (curSeq == capturedSeq && !hasPendingChanges(appCtx)) {
                        val ed = p.edit().putLong(KEY_LAST_SYNC_MS, System.currentTimeMillis())
                        if (res.exists && (res.revision != localRev || res.revision > 0L)) {
                            ed.putLong(KEY_SERVER_REV, res.revision)
                            if (res.tombstones != null) {
                                ed.putString(KEY_TOMBSTONES, res.tombstones.toString())
                            }
                            res.data?.let { serverData ->
                                runSuppressingMutations {
                                    applyWorkspaceDataSilentLocked(appCtx, serverData)
                                }
                                updatedUi = true
                            }
                        }
                        ed.apply()
                        saveUserBackupLocked(appCtx, u.id)
                    }
                }
                if (updatedUi) notifyListeners()
                true
            } else {
                true
            }
        } catch (_: Exception) {
            false
        } finally {
            syncInFlight.set(false)
        }
    }

    private fun collectWorkspaceDataLocked(appCtx: Context): JSONObject {
        return JSONObject().apply {
            put("focus", FocusStateManager.exportCloudJson(appCtx))
            put("study", StudyManager.exportCloudJson(appCtx))
            put("todo", TodoManager.exportCloudJson(appCtx))
        }
    }

    private fun applyWorkspaceDataSilentLocked(appCtx: Context, data: JSONObject) {
        data.optJSONObject("focus")?.let { FocusStateManager.importCloudJsonSilent(appCtx, it) }
        data.optJSONObject("study")?.let { StudyManager.importCloudJsonSilent(appCtx, it) }
        data.optJSONObject("todo")?.let { TodoManager.importCloudJsonSilent(appCtx, it) }
    }

    private fun readTombstonesLocked(appCtx: Context): JSONObject {
        val raw = prefs(appCtx).getString(KEY_TOMBSTONES, null) ?: return JSONObject()
        return try {
            JSONObject(raw)
        } catch (_: Exception) {
            JSONObject()
        }
    }

    private fun readRevivedLocked(appCtx: Context): JSONObject {
        val raw = prefs(appCtx).getString(KEY_REVIVED, null) ?: return JSONObject()
        return try {
            JSONObject(raw)
        } catch (_: Exception) {
            JSONObject()
        }
    }

    private fun readDailyQueueLocked(appCtx: Context): JSONObject {
        val raw = prefs(appCtx).getString(KEY_DAILY_QUEUE, null) ?: return JSONObject()
        return try {
            JSONObject(raw)
        } catch (_: Exception) {
            JSONObject()
        }
    }

    private fun recordTodayStatsInternalLocked(appCtx: Context) {
        val snap = StatsSyncManager.collectLocalStats(appCtx)
        val q = readDailyQueueLocked(appCtx)
        q.put(snap.dayKey, JSONObject().apply {
            put("day_key", snap.dayKey)
            put("focus_seconds", snap.focusSeconds)
            put("study_seconds", snap.studySeconds)
            put("screen_time_seconds", snap.screenTimeSeconds)
            put("blocked_attempts", snap.blockedAttempts)
            put("tasks_completed", snap.tasksCompleted)
            put("locked_apps_count", snap.lockedAppsCount)
            put("top_apps", snap.topAppsJson)
            put("payload_hash", snap.payloadHash)
        })
        trimDailyQueueLocked(q)
        prefs(appCtx).edit().putString(KEY_DAILY_QUEUE, q.toString()).apply()
    }

    private fun trimDailyQueueLocked(q: JSONObject) {
        if (q.length() <= 45) return
        val keys = ArrayList<String>(q.length())
        val it = q.keys()
        while (it.hasNext()) keys.add(it.next())
        keys.sort()
        val excess = keys.size - 45
        for (i in 0 until excess) q.remove(keys[i])
    }

    private fun collectDailyStatsBatchLocked(appCtx: Context): JSONArray {
        val q = readDailyQueueLocked(appCtx)
        val arr = JSONArray()
        val it = q.keys()
        while (it.hasNext()) {
            val k = it.next()
            q.optJSONObject(k)?.let { arr.put(it) }
        }
        return arr
    }

    private fun prunePastDailyQueueLocked(ed: android.content.SharedPreferences.Editor, q: JSONObject) {
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val next = JSONObject()
        q.optJSONObject(today)?.let { next.put(today, it) }
        if (next.length() == 0) {
            ed.remove(KEY_DAILY_QUEUE)
        } else {
            ed.putString(KEY_DAILY_QUEUE, next.toString())
        }
    }

    private fun saveUserBackupLocked(appCtx: Context, uid: Int) {
        if (uid <= 0) return
        val p = prefs(appCtx)
        val pkg = JSONObject().apply {
            put("user_id", uid)
            put("server_revision", p.getLong(KEY_SERVER_REV, 0L))
            put("pending_dirty", p.getBoolean(KEY_PENDING_DIRTY, false))
            put("pending_legacy_merge", p.getBoolean(KEY_PENDING_LEGACY, false))
            put("tombstones", readTombstonesLocked(appCtx))
            put("revived_ids", readRevivedLocked(appCtx))
            put("daily_stats_queue", readDailyQueueLocked(appCtx))
            put("data", collectWorkspaceDataLocked(appCtx))
            put("saved_at", System.currentTimeMillis())
        }
        val key = "user_backup_$uid"
        val text = pkg.toString()
        try {
            SecurePrefs.putEncrypted(appCtx, BACKUP_PREF, key, text)
        } catch (_: Exception) {
            appCtx.getSharedPreferences(BACKUP_PREF, Context.MODE_PRIVATE).edit()
                .putString("plain_$key", text)
                .apply()
        }
    }

    private fun readUserBackupLocked(appCtx: Context, uid: Int): JSONObject? {
        if (uid <= 0) return null
        val key = "user_backup_$uid"
        val enc = try {
            SecurePrefs.getDecrypted(appCtx, BACKUP_PREF, key)
        } catch (_: Exception) {
            null
        }
        val raw = enc ?: appCtx.getSharedPreferences(BACKUP_PREF, Context.MODE_PRIVATE)
            .getString("plain_$key", null) ?: return null
        return try {
            JSONObject(raw)
        } catch (_: Exception) {
            null
        }
    }

    private fun jsonArrayToMutableSet(arr: JSONArray?): MutableSet<String> {
        val set = LinkedHashSet<String>()
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val v = arr.optString(i, "").trim()
                if (v.isNotEmpty()) set.add(v)
            }
        }
        return set
    }
}
