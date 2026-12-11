package org.ny.focuslock

import android.app.Activity
import android.content.Context
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

object AuthApi {
    internal const val SERVER_ORIGIN = "http://78.154.103.14:17394"
    const val GOOGLE_CLIENT_ID = "1087261919489-saurq05sk5c76s5rja82q7jb7cjjdi46.apps.googleusercontent.com"

    private const val PREF = "focuslock_auth"
    private const val KEY_ENC_TOKEN = "enc_token_v2"
    private const val KEY_ENC_USER = "enc_user_v2"
    private const val MAX_RESPONSE_BYTES = 128 * 1024

    private val io = Executors.newSingleThreadExecutor()

    data class User(
        val id: Int,
        val username: String,
        val number: String,
        val email: String = ""
    )

    data class Result(
        val ok: Boolean,
        val message: String,
        val user: User? = null,
        val token: String? = null,
        val networkError: Boolean = false,
        val unauthorized: Boolean = false,
        val needsOnboarding: Boolean = false,
        val onboardingToken: String = "",
        val googleEmail: String = "",
        val suggestedUsername: String = ""
    )

    fun getGoogleClientId(ctx: Context): String {
        val fromRes = try {
            ctx.getString(R.string.google_web_client_id).trim()
        } catch (_: Exception) {
            ""
        }
        return fromRes.ifEmpty { GOOGLE_CLIENT_ID }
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
            val o = JSONObject(raw)
            User(
                id = o.getInt("id"),
                username = o.getString("username"),
                number = o.optString("number", ""),
                email = o.optString("email", "")
            )
        } catch (_: Exception) {
            null
        }
    }

    fun isLoggedIn(ctx: Context): Boolean = !getToken(ctx).isNullOrBlank() && getSavedUser(ctx) != null

    fun clearLocalSession(ctx: Context) {
        purgeLegacyPlaintext(ctx)
        SecurePrefs.remove(ctx, PREF, KEY_ENC_TOKEN, KEY_ENC_USER)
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
                        setRequestProperty("Authorization", "Bearer $token")
                    }
                    c.responseCode
                    c.disconnect()
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun saveSession(ctx: Context, token: String, user: User) {
        purgeLegacyPlaintext(ctx)
        val u = JSONObject().apply {
            put("id", user.id)
            put("username", user.username)
            put("number", user.number)
            put("email", user.email)
        }
        SecurePrefs.putEncrypted(ctx, PREF, KEY_ENC_TOKEN, token)
        SecurePrefs.putEncrypted(ctx, PREF, KEY_ENC_USER, u.toString())
    }

    private fun saveUserOnly(ctx: Context, user: User) {
        val u = JSONObject().apply {
            put("id", user.id)
            put("username", user.username)
            put("number", user.number)
            put("email", user.email)
        }
        SecurePrefs.putEncrypted(ctx, PREF, KEY_ENC_USER, u.toString())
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

    fun register(
        ctx: Context,
        number: String,
        username: String,
        password: String,
        onDone: (Result) -> Unit
    ) {
        post(ctx, "/api/register", JSONObject().apply {
            put("number", number.trim())
            put("username", username.trim())
            put("password", password)
        }, onDone)
    }

    fun login(
        ctx: Context,
        identifier: String,
        password: String,
        onDone: (Result) -> Unit
    ) {
        post(ctx, "/api/login", JSONObject().apply {
            put("identifier", identifier.trim())
            put("password", password)
        }, onDone)
    }

    fun loginWithGoogleIdToken(
        ctx: Context,
        idToken: String,
        rawNonce: String,
        onDone: (Result) -> Unit
    ) {
        post(ctx, "/api/auth/google", JSONObject().apply {
            put("id_token", idToken)
            put("raw_nonce", rawNonce)
        }, onDone)
    }

    fun completeGoogleRegistration(
        ctx: Context,
        onboardingToken: String,
        username: String,
        password: String,
        onDone: (Result) -> Unit
    ) {
        post(ctx, "/api/auth/google/complete", JSONObject().apply {
            put("onboarding_token", onboardingToken)
            put("username", username.trim())
            put("password", password)
        }, onDone)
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
                if (code == 401 || code == 403) {
                    clearLocalSession(ctx)
                    Result(false, "Session expired", unauthorized = true)
                } else if (code in 200..299 && json.optBoolean("ok", false)) {
                    val u = json.getJSONObject("user")
                    val user = User(
                        id = u.getInt("id"),
                        username = u.getString("username"),
                        number = u.optString("number", ""),
                        email = u.optString("email", "")
                    )
                    saveUserOnly(ctx, user)
                    Result(true, "OK", user = user, token = token)
                } else {
                    Result(false, "Verification failed")
                }
            } catch (_: Exception) {
                Result(false, "Network error", networkError = true)
            }
            runUiSafe(ctx) { onDone(result) }
        }
    }

    private fun post(ctx: Context, path: String, body: JSONObject, onDone: (Result) -> Unit) {
        io.execute {
            val result = try {
                val c = (URL(SERVER_ORIGIN + path).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 8000
                    readTimeout = 8000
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
                    if (json.optBoolean("needs_onboarding", false)) {
                        Result(
                            ok = true,
                            message = json.optString("message", "Complete registration"),
                            needsOnboarding = true,
                            onboardingToken = json.optString("onboarding_token", ""),
                            googleEmail = json.optString("email", ""),
                            suggestedUsername = json.optString("suggested_username", "")
                        )
                    } else {
                        val u = json.getJSONObject("user")
                        val user = User(
                            id = u.getInt("id"),
                            username = u.getString("username"),
                            number = u.optString("number", ""),
                            email = u.optString("email", "")
                        )
                        val token = json.getString("token")
                        saveSession(ctx, token, user)
                        Result(true, json.optString("message", "OK"), user, token)
                    }
                } else {
                    Result(false, json.optString("message", "Request failed"), networkError = false)
                }
            } catch (_: Exception) {
                Result(false, "Network error", networkError = true)
            }
            runUiSafe(ctx) { onDone(result) }
        }
    }
}
