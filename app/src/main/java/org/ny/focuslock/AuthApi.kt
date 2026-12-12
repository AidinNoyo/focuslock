package org.ny.focuslock

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.concurrent.Executors

object AuthApi {
    internal const val SERVER_ORIGIN = "http://78.154.103.14:17394"
    const val GOOGLE_CLIENT_ID = "1087261919489-saurq05sk5c76s5rja82q7jb7cjjdi46.apps.googleusercontent.com"

    private const val PREF = "focuslock_auth"
    private const val KEY_ENC_TOKEN = "enc_token_v2"
    private const val KEY_ENC_USER = "enc_user_v3"
    private const val KEY_ENC_BAN = "enc_ban_v1"
    private const val KEY_ENC_STATS = "enc_stats_v1"
    private const val KEY_CLIENT_ID = "presence_client_id"
    private const val MAX_RESPONSE_BYTES = 3 * 1024 * 1024

    private val io = Executors.newSingleThreadExecutor()
    private val presenceIo = Executors.newSingleThreadExecutor()

    data class User(
        val id: Int,
        val publicUid: String = "",
        val username: String,
        val displayName: String = "",
        val email: String = "",
        val avatarB64: String = "",
        val createdAt: Long = 0L
    )

    data class StatsSummary(
        val focusSeconds: Int = 0,
        val studySeconds: Int = 0,
        val screenTimeSeconds: Int = 0,
        val blockedAttempts: Int = 0,
        val tasksCompleted: Int = 0,
        val lockedAppsCount: Int = 0,
        val updatedAt: Long = 0L
    )

    data class DeviceSession(
        val sessionId: String,
        val deviceName: String,
        val osVersion: String,
        val appVersion: String,
        val ipAddr: String,
        val createdAt: Long,
        val lastSeenAt: Long,
        val isCurrent: Boolean
    )

    data class Result(
        val ok: Boolean,
        val message: String,
        val user: User? = null,
        val token: String? = null,
        val networkError: Boolean = false,
        val unauthorized: Boolean = false,
        val banned: Boolean = false,
        val banReason: String = "",
        val needsOnboarding: Boolean = false,
        val onboardingToken: String = "",
        val googleEmail: String = "",
        val suggestedDisplayName: String = "",
        val suggestedUsername: String = "",
        val statsToday: StatsSummary? = null,
        val onlineCount: Int = -1,
        val devices: List<DeviceSession> = emptyList(),
        val available: Boolean = false,
        val valid: Boolean = false
    )

    data class CloudSyncResult(
        val ok: Boolean,
        val message: String,
        val exists: Boolean = false,
        val revision: Long = 0L,
        val updatedAt: Long = 0L,
        val data: JSONObject? = null,
        val tombstones: JSONObject? = null,
        val statsToday: StatsSummary? = null,
        val networkError: Boolean = false,
        val unauthorized: Boolean = false,
        val banned: Boolean = false,
        val banReason: String = ""
    )

    fun getGoogleClientId(ctx: Context): String {
        val fromRes = try {
            ctx.getString(R.string.google_web_client_id).trim()
        } catch (_: Exception) {
            ""
        }
        return fromRes.ifEmpty { GOOGLE_CLIENT_ID }
    }

    fun getClientId(ctx: Context): String {
        val p = ctx.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val existing = p.getString(KEY_CLIENT_ID, null)?.trim().orEmpty()
        if (existing.length >= 12) return existing
        val created = "nfl_" + UUID.randomUUID().toString().replace("-", "").take(24)
        p.edit().putString(KEY_CLIENT_ID, created).apply()
        return created
    }

    fun hasValidatedInternet(context: Context): Boolean {
        return try {
            val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return false
            val net = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(net) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        } catch (_: Exception) {
            false
        }
    }

    private fun purgeLegacyPlaintext(ctx: Context) {
        val p = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        if (p.contains("token") || p.contains("user_json") || p.contains("server_base_url") || p.contains("migrated_hosting_17394")) {
            p.edit()
                .remove("token")
                .remove("user_json")
                .remove("server_base_url")
                .remove("migrated_hosting_17394")
                .apply()
        }
    }

    fun getToken(ctx: Context): String? {
        purgeLegacyPlaintext(ctx)
        return SecurePrefs.getDecrypted(ctx, PREF, KEY_ENC_TOKEN)
    }

    fun getSavedUser(ctx: Context): User? {
        purgeLegacyPlaintext(ctx)
        val raw = SecurePrefs.getDecrypted(ctx, PREF, KEY_ENC_USER) ?: return null
        return try {
            parseUser(JSONObject(raw))
        } catch (_: Exception) {
            null
        }
    }

    fun getSavedStats(ctx: Context): StatsSummary? {
        val raw = SecurePrefs.getDecrypted(ctx, PREF, KEY_ENC_STATS) ?: return null
        return try {
            parseStats(JSONObject(raw))
        } catch (_: Exception) {
            null
        }
    }

    fun isBanned(ctx: Context): Boolean {
        val raw = SecurePrefs.getDecrypted(ctx, PREF, KEY_ENC_BAN) ?: return false
        return try {
            JSONObject(raw).optBoolean("banned", false)
        } catch (_: Exception) {
            false
        }
    }

    fun getBanReason(ctx: Context): String {
        val raw = SecurePrefs.getDecrypted(ctx, PREF, KEY_ENC_BAN) ?: return ""
        return try {
            JSONObject(raw).optString("reason", "")
        } catch (_: Exception) {
            ""
        }
    }

    fun setBannedState(ctx: Context, banned: Boolean, reason: String) {
        if (!banned) {
            SecurePrefs.remove(ctx, PREF, KEY_ENC_BAN)
        } else {
            val o = JSONObject().apply {
                put("banned", true)
                put("reason", reason)
            }
            SecurePrefs.putEncrypted(ctx, PREF, KEY_ENC_BAN, o.toString())
        }
    }

    fun openBlockedScreen(ctx: Context) {
        try {
            val appCtx = ctx.applicationContext
            val intent = Intent(appCtx, AccountBlockedActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            appCtx.startActivity(intent)
        } catch (_: Exception) {
        }
    }

    fun isLoggedIn(ctx: Context): Boolean = !getToken(ctx).isNullOrBlank() && getSavedUser(ctx) != null

    fun clearLocalSession(ctx: Context) {
        purgeLegacyPlaintext(ctx)
        SecurePrefs.remove(ctx, PREF, KEY_ENC_TOKEN, KEY_ENC_USER, KEY_ENC_STATS)
    }

    fun logout(ctx: Context) {
        val token = getToken(ctx)
        clearLocalSession(ctx)
        if (!token.isNullOrBlank()) {
            io.execute {
                try {
                    val c = (URL("$SERVER_ORIGIN/api/logout").openConnection() as HttpURLConnection).apply {
                        connectTimeout = 4000
                        readTimeout = 4000
                        instanceFollowRedirects = false
                        requestMethod = "POST"
                        doOutput = true
                        setRequestProperty("Content-Type", "application/json; charset=utf-8")
                        setRequestProperty("Authorization", "Bearer $token")
                    }
                    OutputStreamWriter(c.outputStream, Charsets.UTF_8).use { it.write("{}") }
                    c.responseCode
                    c.disconnect()
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun parseUser(u: JSONObject): User {
        return User(
            id = u.optInt("id", 0),
            publicUid = u.optString("public_uid", ""),
            username = u.optString("username", ""),
            displayName = u.optString("display_name", "").ifBlank { u.optString("username", "") },
            email = u.optString("email", ""),
            avatarB64 = u.optString("avatar_b64", ""),
            createdAt = u.optLong("created_at", 0L)
        )
    }

    private fun parseStats(s: JSONObject): StatsSummary {
        return StatsSummary(
            focusSeconds = s.optInt("focus_seconds", 0),
            studySeconds = s.optInt("study_seconds", 0),
            screenTimeSeconds = s.optInt("screen_time_seconds", 0),
            blockedAttempts = s.optInt("blocked_attempts", 0),
            tasksCompleted = s.optInt("tasks_completed", 0),
            lockedAppsCount = s.optInt("locked_apps_count", 0),
            updatedAt = s.optLong("updated_at", 0L)
        )
    }

    private fun saveUserOnly(ctx: Context, user: User) {
        val u = JSONObject().apply {
            put("id", user.id)
            put("public_uid", user.publicUid)
            put("username", user.username)
            put("display_name", user.displayName)
            put("email", user.email)
            put("avatar_b64", user.avatarB64)
            put("created_at", user.createdAt)
        }
        SecurePrefs.putEncrypted(ctx, PREF, KEY_ENC_USER, u.toString())
    }

    private fun saveStatsOnly(ctx: Context, stats: StatsSummary?) {
        if (stats == null) return
        val s = JSONObject().apply {
            put("focus_seconds", stats.focusSeconds)
            put("study_seconds", stats.studySeconds)
            put("screen_time_seconds", stats.screenTimeSeconds)
            put("blocked_attempts", stats.blockedAttempts)
            put("tasks_completed", stats.tasksCompleted)
            put("locked_apps_count", stats.lockedAppsCount)
            put("updated_at", stats.updatedAt)
        }
        SecurePrefs.putEncrypted(ctx, PREF, KEY_ENC_STATS, s.toString())
    }

    private fun saveSession(ctx: Context, token: String, user: User) {
        purgeLegacyPlaintext(ctx)
        SecurePrefs.putEncrypted(ctx, PREF, KEY_ENC_TOKEN, token)
        saveUserOnly(ctx, user)
    }

    private fun appendDeviceMeta(ctx: Context, obj: JSONObject) {
        val model = Build.MODEL.orEmpty().trim()
        val mfg = Build.MANUFACTURER.orEmpty().trim()
        val dev = when {
            model.isBlank() -> "Android Device"
            mfg.isNotBlank() && !model.lowercase().startsWith(mfg.lowercase()) ->
                "${mfg.replaceFirstChar { it.uppercase() }} $model"
            else -> model
        }.take(64)
        obj.put("device_name", dev)
        obj.put("os_version", Build.VERSION.RELEASE ?: "")
        obj.put("app_version", getAppVersionName(ctx))
    }

    @Suppress("DEPRECATION")
    private fun getAppVersionName(ctx: Context): String {
        return try {
            val info = if (Build.VERSION.SDK_INT >= 33) {
                ctx.packageManager.getPackageInfo(ctx.packageName, PackageManager.PackageInfoFlags.of(0L))
            } else {
                ctx.packageManager.getPackageInfo(ctx.packageName, 0)
            }
            info.versionName ?: "1.0"
        } catch (_: Exception) {
            "1.0"
        }
    }

    private fun runUiSafe(ctx: Context, block: () -> Unit) {
        val act = ctx as? Activity
        if (act != null) {
            if (!act.isFinishing && !act.isDestroyed) {
                act.runOnUiThread {
                    if (!act.isFinishing && !act.isDestroyed) block()
                }
            }
        } else {
            block()
        }
    }

    private fun readBounded(stream: InputStream?): String {
        if (stream == null) return ""
        val buf = ByteArray(4096)
        val out = ByteArrayOutputStream()
        var total = 0
        while (true) {
            val n = stream.read(buf)
            if (n <= 0) break
            total += n
            if (total > MAX_RESPONSE_BYTES) break
            out.write(buf, 0, n)
        }
        return out.toString("UTF-8")
    }

    private fun checkBannedError(ctx: Context, code: Int, json: JSONObject): Result? {
        if (code == 403 && json.optBoolean("banned", false)) {
            val reason = json.optString("reason", json.optString("message", ""))
            setBannedState(ctx, true, reason)
            return Result(
                ok = false,
                message = reason.ifBlank { "Account suspended" },
                banned = true,
                banReason = reason
            )
        }
        return null
    }

    fun loginWithGoogleIdToken(
        ctx: Context,
        idToken: String,
        rawNonce: String,
        onDone: (Result) -> Unit
    ) {
        val body = JSONObject().apply {
            put("id_token", idToken)
            put("nonce", rawNonce)
            put("raw_nonce", rawNonce)
            appendDeviceMeta(ctx, this)
        }
        io.execute {
            val result = try {
                val c = (URL("$SERVER_ORIGIN/api/auth/google").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 9000
                    readTimeout = 9000
                    instanceFollowRedirects = false
                    requestMethod = "POST"
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                }
                OutputStreamWriter(c.outputStream, Charsets.UTF_8).use { it.write(body.toString()) }
                val code = c.responseCode
                val text = readBounded(if (code in 200..299) c.inputStream else c.errorStream)
                c.disconnect()
                val json = try { JSONObject(text) } catch (_: Exception) { JSONObject() }
                checkBannedError(ctx, code, json) ?: if (code in 200..299 && json.optBoolean("ok", false)) {
                    setBannedState(ctx, false, "")
                    if (json.optBoolean("needs_onboarding", false)) {
                        Result(
                            ok = true,
                            message = "Complete registration",
                            needsOnboarding = true,
                            onboardingToken = json.optString("onboarding_token", ""),
                            googleEmail = json.optString("email", ""),
                            suggestedDisplayName = json.optString("suggested_display_name", ""),
                            suggestedUsername = json.optString("suggested_username", "")
                        )
                    } else {
                        val user = parseUser(json.getJSONObject("user"))
                        val token = json.getString("token")
                        val stats = json.optJSONObject("stats_today")?.let { parseStats(it) }
                        saveSession(ctx, token, user)
                        saveStatsOnly(ctx, stats)
                        Result(true, json.optString("message", "OK"), user = user, token = token, statsToday = stats)
                    }
                } else {
                    Result(false, json.optString("message", "Google verification failed"))
                }
            } catch (_: Exception) {
                Result(false, "Network error", networkError = true)
            }
            runUiSafe(ctx) { onDone(result) }
        }
    }

    fun completeGoogleRegistration(
        ctx: Context,
        onboardingToken: String,
        displayName: String,
        username: String,
        avatarB64: String,
        onDone: (Result) -> Unit
    ) {
        val body = JSONObject().apply {
            put("onboarding_token", onboardingToken)
            put("display_name", displayName.trim())
            put("username", username.trim())
            put("avatar_b64", avatarB64)
            appendDeviceMeta(ctx, this)
        }
        io.execute {
            val result = try {
                val c = (URL("$SERVER_ORIGIN/api/auth/google/complete").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 9000
                    readTimeout = 9000
                    instanceFollowRedirects = false
                    requestMethod = "POST"
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                }
                OutputStreamWriter(c.outputStream, Charsets.UTF_8).use { it.write(body.toString()) }
                val code = c.responseCode
                val text = readBounded(if (code in 200..299) c.inputStream else c.errorStream)
                c.disconnect()
                val json = try { JSONObject(text) } catch (_: Exception) { JSONObject() }
                if (code in 200..299 && json.optBoolean("ok", false)) {
                    setBannedState(ctx, false, "")
                    val user = parseUser(json.getJSONObject("user"))
                    val token = json.getString("token")
                    val stats = json.optJSONObject("stats_today")?.let { parseStats(it) }
                    saveSession(ctx, token, user)
                    saveStatsOnly(ctx, stats)
                    Result(true, "OK", user = user, token = token, statsToday = stats)
                } else {
                    Result(false, json.optString("message", "Registration failed"))
                }
            } catch (_: Exception) {
                Result(false, "Network error", networkError = true)
            }
            runUiSafe(ctx) { onDone(result) }
        }
    }

    fun checkUsername(ctx: Context, username: String, onDone: (Result) -> Unit) {
        val token = getToken(ctx)
        io.execute {
            val result = try {
                val enc = java.net.URLEncoder.encode(username.trim(), "UTF-8")
                val c = (URL("$SERVER_ORIGIN/api/profile/check-username?username=$enc").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 5000
                    readTimeout = 5000
                    instanceFollowRedirects = false
                    requestMethod = "GET"
                    if (!token.isNullOrBlank()) setRequestProperty("Authorization", "Bearer $token")
                }
                val code = c.responseCode
                val text = readBounded(if (code in 200..299) c.inputStream else c.errorStream)
                c.disconnect()
                val json = try { JSONObject(text) } catch (_: Exception) { JSONObject() }
                checkBannedError(ctx, code, json) ?: if (code in 200..299 && json.optBoolean("ok", false)) {
                    Result(
                        ok = true,
                        message = json.optString("message", ""),
                        valid = json.optBoolean("valid", false),
                        available = json.optBoolean("available", false)
                    )
                } else {
                    Result(false, json.optString("message", "Check failed"))
                }
            } catch (_: Exception) {
                Result(false, "Network error", networkError = true)
            }
            runUiSafe(ctx) { onDone(result) }
        }
    }

    fun fetchMe(ctx: Context, onDone: (Result) -> Unit) {
        val token = getToken(ctx)
        if (token.isNullOrBlank()) {
            runUiSafe(ctx) { onDone(Result(false, "Unauthorized", unauthorized = true)) }
            return
        }
        io.execute {
            val result = try {
                val c = (URL("$SERVER_ORIGIN/api/me").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 6000
                    readTimeout = 6000
                    instanceFollowRedirects = false
                    requestMethod = "GET"
                    setRequestProperty("Authorization", "Bearer $token")
                }
                val code = c.responseCode
                val text = readBounded(if (code in 200..299) c.inputStream else c.errorStream)
                c.disconnect()
                val json = try { JSONObject(text) } catch (_: Exception) { JSONObject() }
                checkBannedError(ctx, code, json) ?: when {
                    code == 401 -> {
                        clearLocalSession(ctx)
                        Result(false, "Session expired", unauthorized = true)
                    }
                    code in 200..299 && json.optBoolean("ok", false) -> {
                        setBannedState(ctx, false, "")
                        val user = parseUser(json.getJSONObject("user"))
                        val stats = json.optJSONObject("stats_today")?.let { parseStats(it) }
                        saveUserOnly(ctx, user)
                        saveStatsOnly(ctx, stats)
                        Result(true, "OK", user = user, token = token, statsToday = stats)
                    }
                    else -> Result(false, json.optString("message", "Request failed"))
                }
            } catch (_: Exception) {
                Result(false, "Network error", networkError = true)
            }
            runUiSafe(ctx) { onDone(result) }
        }
    }

    fun updateDisplayName(ctx: Context, displayName: String, onDone: (Result) -> Unit) {
        authedPost(ctx, "/api/profile/display_name", JSONObject().apply {
            put("display_name", displayName.trim())
        }, onDone)
    }

    fun updateUsername(ctx: Context, username: String, onDone: (Result) -> Unit) {
        authedPost(ctx, "/api/profile/username", JSONObject().apply {
            put("username", username.trim())
        }, onDone)
    }

    fun uploadAvatar(ctx: Context, avatarB64: String, onDone: (Result) -> Unit) {
        authedPost(ctx, "/api/profile/avatar", JSONObject().apply {
            put("avatar_b64", avatarB64)
        }, onDone)
    }

    fun deleteAvatar(ctx: Context, onDone: (Result) -> Unit) {
        val token = getToken(ctx)
        if (token.isNullOrBlank()) {
            runUiSafe(ctx) { onDone(Result(false, "Unauthorized", unauthorized = true)) }
            return
        }
        io.execute {
            val result = try {
                val c = (URL("$SERVER_ORIGIN/api/profile/avatar").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 8000
                    readTimeout = 8000
                    instanceFollowRedirects = false
                    requestMethod = "DELETE"
                    setRequestProperty("Authorization", "Bearer $token")
                }
                val code = c.responseCode
                val text = readBounded(if (code in 200..299) c.inputStream else c.errorStream)
                c.disconnect()
                val json = try { JSONObject(text) } catch (_: Exception) { JSONObject() }
                checkBannedError(ctx, code, json) ?: when {
                    code == 401 -> {
                        clearLocalSession(ctx)
                        Result(false, "Session expired", unauthorized = true)
                    }
                    code in 200..299 && json.optBoolean("ok", false) -> {
                        val user = parseUser(json.getJSONObject("user"))
                        saveUserOnly(ctx, user)
                        Result(true, "OK", user = user, token = token)
                    }
                    else -> Result(false, json.optString("message", "Request failed"))
                }
            } catch (_: Exception) {
                Result(false, "Network error", networkError = true)
            }
            runUiSafe(ctx) { onDone(result) }
        }
    }

    fun fetchDevices(ctx: Context, onDone: (Result) -> Unit) {
        val token = getToken(ctx)
        if (token.isNullOrBlank()) {
            runUiSafe(ctx) { onDone(Result(false, "Unauthorized", unauthorized = true)) }
            return
        }
        io.execute {
            val result = try {
                val c = (URL("$SERVER_ORIGIN/api/devices").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 7000
                    readTimeout = 7000
                    instanceFollowRedirects = false
                    requestMethod = "GET"
                    setRequestProperty("Authorization", "Bearer $token")
                }
                val code = c.responseCode
                val text = readBounded(if (code in 200..299) c.inputStream else c.errorStream)
                c.disconnect()
                val json = try { JSONObject(text) } catch (_: Exception) { JSONObject() }
                checkBannedError(ctx, code, json) ?: when {
                    code == 401 -> {
                        clearLocalSession(ctx)
                        Result(false, "Session expired", unauthorized = true)
                    }
                    code in 200..299 && json.optBoolean("ok", false) -> {
                        val arr = json.optJSONArray("devices") ?: JSONArray()
                        val list = ArrayList<DeviceSession>(arr.length())
                        for (i in 0 until arr.length()) {
                            val d = arr.getJSONObject(i)
                            list.add(
                                DeviceSession(
                                    sessionId = d.optString("session_id", ""),
                                    deviceName = d.optString("device_name", "Android Device"),
                                    osVersion = d.optString("os_version", ""),
                                    appVersion = d.optString("app_version", "1.0"),
                                    ipAddr = d.optString("ip_addr", ""),
                                    createdAt = d.optLong("created_at", 0L),
                                    lastSeenAt = d.optLong("last_seen_at", 0L),
                                    isCurrent = d.optBoolean("is_current", false)
                                )
                            )
                        }
                        Result(true, "OK", devices = list)
                    }
                    else -> Result(false, json.optString("message", "Request failed"))
                }
            } catch (_: Exception) {
                Result(false, "Network error", networkError = true)
            }
            runUiSafe(ctx) { onDone(result) }
        }
    }

    fun revokeDevice(ctx: Context, sessionId: String, allOther: Boolean, onDone: (Result) -> Unit) {
        val body = JSONObject().apply {
            put("all_other", allOther)
            if (!allOther) put("session_id", sessionId)
        }
        val token = getToken(ctx)
        if (token.isNullOrBlank()) {
            runUiSafe(ctx) { onDone(Result(false, "Unauthorized", unauthorized = true)) }
            return
        }
        io.execute {
            val result = try {
                val c = (URL("$SERVER_ORIGIN/api/devices/revoke").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 7000
                    readTimeout = 7000
                    instanceFollowRedirects = false
                    requestMethod = "POST"
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    setRequestProperty("Authorization", "Bearer $token")
                }
                OutputStreamWriter(c.outputStream, Charsets.UTF_8).use { it.write(body.toString()) }
                val code = c.responseCode
                val text = readBounded(if (code in 200..299) c.inputStream else c.errorStream)
                c.disconnect()
                val json = try { JSONObject(text) } catch (_: Exception) { JSONObject() }
                checkBannedError(ctx, code, json) ?: when {
                    code == 401 -> {
                        clearLocalSession(ctx)
                        Result(false, "Session expired", unauthorized = true)
                    }
                    code in 200..299 && json.optBoolean("ok", false) -> Result(true, "OK")
                    else -> Result(false, json.optString("message", "Request failed"))
                }
            } catch (_: Exception) {
                Result(false, "Network error", networkError = true)
            }
            runUiSafe(ctx) { onDone(result) }
        }
    }

    fun syncStatsSync(ctx: Context, payload: JSONObject): Result {
        val token = getToken(ctx) ?: return Result(false, "Unauthorized", unauthorized = true)
        return try {
            val c = (URL("$SERVER_ORIGIN/api/stats/sync").openConnection() as HttpURLConnection).apply {
                connectTimeout = 7000
                readTimeout = 7000
                instanceFollowRedirects = false
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Authorization", "Bearer $token")
            }
            OutputStreamWriter(c.outputStream, Charsets.UTF_8).use { it.write(payload.toString()) }
            val code = c.responseCode
            val text = readBounded(if (code in 200..299) c.inputStream else c.errorStream)
            c.disconnect()
            val json = try { JSONObject(text) } catch (_: Exception) { JSONObject() }
            val bannedRes = checkBannedError(ctx, code, json)
            if (bannedRes != null) {
                openBlockedScreen(ctx)
                return bannedRes
            }
            when {
                code == 401 -> {
                    clearLocalSession(ctx)
                    Result(false, "Session expired", unauthorized = true)
                }
                code in 200..299 && json.optBoolean("ok", false) -> {
                    val stats = json.optJSONObject("stats_today")?.let { parseStats(it) }
                    saveStatsOnly(ctx, stats)
                    Result(true, "Synced", statsToday = stats)
                }
                else -> Result(false, json.optString("message", "Sync failed"))
            }
        } catch (_: Exception) {
            Result(false, "Network error", networkError = true)
        }
    }

    fun pingPresence(ctx: Context, onDone: (Result) -> Unit) {
        if (!hasValidatedInternet(ctx)) {
            runUiSafe(ctx) { onDone(Result(false, "Offline", networkError = true)) }
            return
        }
        val appCtx = ctx.applicationContext
        val token = getToken(appCtx)
        val cid = getClientId(appCtx)
        val body = JSONObject().apply {
            put("client_id", cid)
            put("app_version", getAppVersionName(appCtx))
        }
        presenceIo.execute {
            val result = try {
                val c = (URL("$SERVER_ORIGIN/api/presence/ping").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 4500
                    readTimeout = 4500
                    instanceFollowRedirects = false
                    requestMethod = "POST"
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    if (!token.isNullOrBlank()) setRequestProperty("Authorization", "Bearer $token")
                }
                OutputStreamWriter(c.outputStream, Charsets.UTF_8).use { it.write(body.toString()) }
                val code = c.responseCode
                val text = readBounded(if (code in 200..299) c.inputStream else c.errorStream)
                c.disconnect()
                val json = try { JSONObject(text) } catch (_: Exception) { JSONObject() }
                checkBannedError(appCtx, code, json) ?: if (code in 200..299 && json.optBoolean("ok", false)) {
                    Result(true, "OK", onlineCount = json.optInt("online_count", 0))
                } else {
                    Result(false, "Offline", networkError = true)
                }
            } catch (_: Exception) {
                Result(false, "Offline", networkError = true)
            }
            runUiSafe(ctx) { onDone(result) }
        }
    }

    fun fetchCloudStateSync(ctx: Context): CloudSyncResult {
        val token = getToken(ctx) ?: return CloudSyncResult(false, "Unauthorized", unauthorized = true)
        return try {
            val c = (URL("$SERVER_ORIGIN/api/data/state").openConnection() as HttpURLConnection).apply {
                connectTimeout = 9000
                readTimeout = 12000
                instanceFollowRedirects = false
                requestMethod = "GET"
                setRequestProperty("Authorization", "Bearer $token")
            }
            val code = c.responseCode
            val text = readBounded(if (code in 200..299) c.inputStream else c.errorStream)
            c.disconnect()
            val json = try { JSONObject(text) } catch (_: Exception) { JSONObject() }
            val bannedRes = checkBannedError(ctx, code, json)
            if (bannedRes != null) {
                openBlockedScreen(ctx)
                return CloudSyncResult(false, bannedRes.message, banned = true, banReason = bannedRes.banReason)
            }
            when {
                code == 401 -> {
                    clearLocalSession(ctx)
                    CloudSyncResult(false, "Session expired", unauthorized = true)
                }
                code in 200..299 && json.optBoolean("ok", false) -> {
                    val stats = json.optJSONObject("stats_today")?.let { parseStats(it) }
                    saveStatsOnly(ctx, stats)
                    CloudSyncResult(
                        ok = true,
                        message = "OK",
                        exists = json.optBoolean("exists", false),
                        revision = json.optLong("revision", 0L),
                        updatedAt = json.optLong("updated_at", 0L),
                        data = json.optJSONObject("data"),
                        tombstones = json.optJSONObject("tombstones"),
                        statsToday = stats
                    )
                }
                else -> CloudSyncResult(false, json.optString("message", "Fetch failed"))
            }
        } catch (_: Exception) {
            CloudSyncResult(false, "Network error", networkError = true)
        }
    }

    fun pushCloudSync(ctx: Context, payload: JSONObject): CloudSyncResult {
        val token = getToken(ctx) ?: return CloudSyncResult(false, "Unauthorized", unauthorized = true)
        return try {
            val c = (URL("$SERVER_ORIGIN/api/data/sync").openConnection() as HttpURLConnection).apply {
                connectTimeout = 9000
                readTimeout = 14000
                instanceFollowRedirects = false
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Authorization", "Bearer $token")
            }
            OutputStreamWriter(c.outputStream, Charsets.UTF_8).use { it.write(payload.toString()) }
            val code = c.responseCode
            val text = readBounded(if (code in 200..299) c.inputStream else c.errorStream)
            c.disconnect()
            val json = try { JSONObject(text) } catch (_: Exception) { JSONObject() }
            val bannedRes = checkBannedError(ctx, code, json)
            if (bannedRes != null) {
                openBlockedScreen(ctx)
                return CloudSyncResult(false, bannedRes.message, banned = true, banReason = bannedRes.banReason)
            }
            when {
                code == 401 -> {
                    clearLocalSession(ctx)
                    CloudSyncResult(false, "Session expired", unauthorized = true)
                }
                code in 200..299 && json.optBoolean("ok", false) -> {
                    val stats = json.optJSONObject("stats_today")?.let { parseStats(it) }
                    saveStatsOnly(ctx, stats)
                    CloudSyncResult(
                        ok = true,
                        message = "Synced",
                        exists = true,
                        revision = json.optLong("revision", 0L),
                        updatedAt = json.optLong("updated_at", 0L),
                        data = json.optJSONObject("data"),
                        tombstones = json.optJSONObject("tombstones"),
                        statsToday = stats
                    )
                }
                else -> CloudSyncResult(false, json.optString("message", "Sync failed"))
            }
        } catch (_: Exception) {
            CloudSyncResult(false, "Network error", networkError = true)
        }
    }

    fun leavePresence(ctx: Context) {
        val appCtx = ctx.applicationContext
        val cid = getClientId(appCtx)
        presenceIo.execute {
            try {
                val c = (URL("$SERVER_ORIGIN/api/presence/leave").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 2500
                    readTimeout = 2500
                    instanceFollowRedirects = false
                    requestMethod = "POST"
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                }
                OutputStreamWriter(c.outputStream, Charsets.UTF_8).use {
                    it.write(JSONObject().apply { put("client_id", cid) }.toString())
                }
                c.responseCode
                c.disconnect()
            } catch (_: Exception) {
            }
        }
    }

    private fun authedPost(ctx: Context, path: String, body: JSONObject, onDone: (Result) -> Unit) {
        val token = getToken(ctx)
        if (token.isNullOrBlank()) {
            runUiSafe(ctx) { onDone(Result(false, "Unauthorized", unauthorized = true)) }
            return
        }
        io.execute {
            val result = try {
                val c = (URL(SERVER_ORIGIN + path).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 9000
                    readTimeout = 9000
                    instanceFollowRedirects = false
                    requestMethod = "POST"
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    setRequestProperty("Authorization", "Bearer $token")
                }
                OutputStreamWriter(c.outputStream, Charsets.UTF_8).use { it.write(body.toString()) }
                val code = c.responseCode
                val text = readBounded(if (code in 200..299) c.inputStream else c.errorStream)
                c.disconnect()
                val json = try { JSONObject(text) } catch (_: Exception) { JSONObject() }
                checkBannedError(ctx, code, json) ?: when {
                    code == 401 -> {
                        clearLocalSession(ctx)
                        Result(false, "Session expired", unauthorized = true)
                    }
                    code in 200..299 && json.optBoolean("ok", false) -> {
                        val user = parseUser(json.getJSONObject("user"))
                        saveUserOnly(ctx, user)
                        Result(true, json.optString("message", "OK"), user = user, token = token)
                    }
                    else -> Result(false, json.optString("message", "Request failed"))
                }
            } catch (_: Exception) {
                Result(false, "Network error", networkError = true)
            }
            runUiSafe(ctx) { onDone(result) }
        }
    }
}
