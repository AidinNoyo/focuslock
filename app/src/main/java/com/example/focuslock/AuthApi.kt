package com.example.focuslock

import android.content.Context
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

object AuthApi {
    // TODO: replace when real server address is provided
    const val DEFAULT_BASE_URL = "http://10.0.2.2:8080" // emulator → host localhost
    private const val PREF = "focuslock_auth"
    private const val KEY_BASE = "server_base_url"
    private const val KEY_TOKEN = "token"
    private const val KEY_USER = "user_json"

    private val io = Executors.newSingleThreadExecutor()

    data class User(
        val id: Int,
        val username: String,
        val number: String
    )

    data class Result(
        val ok: Boolean,
        val message: String,
        val user: User? = null,
        val token: String? = null,
        val networkError: Boolean = false
    )

    fun getBaseUrl(ctx: Context): String =
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .getString(KEY_BASE, DEFAULT_BASE_URL) ?: DEFAULT_BASE_URL

    fun setBaseUrl(ctx: Context, url: String) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
            .putString(KEY_BASE, url.trim().trimEnd('/')).apply()
    }

    fun getToken(ctx: Context): String? =
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY_TOKEN, null)

    fun getSavedUser(ctx: Context): User? {
        val raw = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY_USER, null) ?: return null
        return try {
            val o = JSONObject(raw)
            User(o.getInt("id"), o.getString("username"), o.getString("number"))
        } catch (_: Exception) { null }
    }

    fun isLoggedIn(ctx: Context): Boolean = !getToken(ctx).isNullOrBlank() && getSavedUser(ctx) != null

    fun logout(ctx: Context) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
            .remove(KEY_TOKEN).remove(KEY_USER).apply()
    }

    private fun saveSession(ctx: Context, token: String, user: User) {
        val u = JSONObject().apply {
            put("id", user.id); put("username", user.username); put("number", user.number)
        }
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
            .putString(KEY_TOKEN, token)
            .putString(KEY_USER, u.toString())
            .apply()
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
            put("identifier", identifier.trim()) // username OR number
            put("password", password)
        }, onDone)
    }

    fun ping(ctx: Context, onDone: (Boolean, String) -> Unit) {
        io.execute {
            try {
                val url = URL(getBaseUrl(ctx) + "/api/health")
                val c = (url.openConnection() as HttpURLConnection).apply {
                    connectTimeout = 4000
                    readTimeout = 4000
                    requestMethod = "GET"
                }
                val code = c.responseCode
                val body = try {
                    BufferedReader(InputStreamReader(if (code in 200..299) c.inputStream else c.errorStream)).use { it.readText() }
                } catch (_: Exception) { "" }
                c.disconnect()
                val ok = code in 200..299
                (ctx as? android.app.Activity)?.runOnUiThread {
                    onDone(ok, if (ok) "Connected" else "HTTP $code $body")
                } ?: onDone(ok, "")
            } catch (e: Exception) {
                (ctx as? android.app.Activity)?.runOnUiThread {
                    onDone(false, e.message ?: "unreachable")
                } ?: onDone(false, e.message ?: "unreachable")
            }
        }
    }

    private fun post(ctx: Context, path: String, body: JSONObject, onDone: (Result) -> Unit) {
        io.execute {
            val result = try {
                val url = URL(getBaseUrl(ctx) + path)
                val c = (url.openConnection() as HttpURLConnection).apply {
                    connectTimeout = 8000
                    readTimeout = 8000
                    requestMethod = "POST"
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                }
                OutputStreamWriter(c.outputStream, Charsets.UTF_8).use { it.write(body.toString()) }
                val code = c.responseCode
                val stream = if (code in 200..299) c.inputStream else c.errorStream
                val text = BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
                c.disconnect()
                val json = try { JSONObject(text) } catch (_: Exception) { JSONObject() }
                if (code in 200..299 && json.optBoolean("ok", false)) {
                    val u = json.getJSONObject("user")
                    val user = User(u.getInt("id"), u.getString("username"), u.getString("number"))
                    val token = json.getString("token")
                    saveSession(ctx, token, user)
                    Result(true, json.optString("message", "OK"), user, token)
                } else {
                    Result(false, json.optString("message", "Error ($code)"), networkError = false)
                }
            } catch (e: Exception) {
                Result(false, e.message ?: "Network error", networkError = true)
            }
            (ctx as? android.app.Activity)?.runOnUiThread { onDone(result) } ?: onDone(result)
        }
    }
}
