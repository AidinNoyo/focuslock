package org.ny.focuslock

import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

object AppUpdateChecker {
    private const val PREF = "focuslock_update_prefs"
    private const val KEY_LAST_CHECK_MS = "last_check_ms"
    private const val KEY_LAST_ERROR_MS = "last_error_ms"
    private const val KEY_LAST_APP_VC = "last_app_vc"
    private const val KEY_CACHED_JSON = "cached_update_json"

    private const val CHECK_INTERVAL_MS = 6L * 60L * 60L * 1000L
    private const val ERROR_BACKOFF_MS = 30L * 60L * 1000L
    private const val MAX_RESPONSE_BYTES = 64 * 1024

    private val io = Executors.newSingleThreadExecutor()
    private val inFlight = AtomicBoolean(false)
    private val callbackRegistered = AtomicBoolean(false)

    data class UpdateInfo(
        val updateAvailable: Boolean,
        val forceUpdate: Boolean,
        val latestVersionCode: Int,
        val latestVersionName: String,
        val minSupportedCode: Int,
        val downloadUrl: String,
        val changelogEn: String,
        val changelogFa: String,
        val sha256: String,
        val checkedAtMs: Long
    )

    fun initNetworkWatcher(context: Context) {
        val appCtx = context.applicationContext
        if (!callbackRegistered.compareAndSet(false, true)) return
        try {
            val cm = appCtx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                    val ok = networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                        networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                    if (ok) {
                        maybeCheckInBackground(appCtx)
                    }
                }
            })
        } catch (_: Exception) {
        }
    }

    fun maybeCheckInBackground(context: Context) {
        val appCtx = context.applicationContext
        val prefs = appCtx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val currentVc = getAppVersionCode(appCtx)
        val lastKnownVc = prefs.getLong(KEY_LAST_APP_VC, -1L)

        if (lastKnownVc == currentVc) {
            val lastOk = prefs.getLong(KEY_LAST_CHECK_MS, 0L)
            if (now - lastOk < CHECK_INTERVAL_MS) return
            val lastErr = prefs.getLong(KEY_LAST_ERROR_MS, 0L)
            if (now - lastErr < ERROR_BACKOFF_MS) return
        }

        if (!inFlight.compareAndSet(false, true)) return

        io.execute {
            try {
                if (!hasValidatedInternet(appCtx)) return@execute

                val urlStr = "${AuthApi.SERVER_ORIGIN}/api/update/check?version_code=$currentVc&package=${appCtx.packageName}"
                val c = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 5000
                    readTimeout = 5000
                    instanceFollowRedirects = false
                    requestMethod = "GET"
                }
                val code = c.responseCode
                val body = if (code in 200..299) {
                    c.inputStream.use { stream ->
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
                        out.toString("UTF-8")
                    }
                } else ""
                c.disconnect()

                if (code !in 200..299 || body.isBlank()) {
                    prefs.edit().putLong(KEY_LAST_ERROR_MS, System.currentTimeMillis()).apply()
                    return@execute
                }

                val root = JSONObject(body)
                if (!root.optBoolean("ok", false)) {
                    prefs.edit().putLong(KEY_LAST_ERROR_MS, System.currentTimeMillis()).apply()
                    return@execute
                }

                val latest = root.optJSONObject("latest")
                val rawUrl = latest?.optString("download_url", "").orEmpty().trim()
                val safeUrl = if (isSafeDownloadUrl(rawUrl)) rawUrl else ""

                val stored = JSONObject().apply {
                    put("update_available", root.optBoolean("update_available", false))
                    put("force_update", root.optBoolean("force_update", false))
                    put("version_code", latest?.optInt("version_code", currentVc.toInt()) ?: currentVc.toInt())
                    put("version_name", latest?.optString("version_name", "") ?: "")
                    put("min_supported_code", latest?.optInt("min_supported_code", 1) ?: 1)
                    put("download_url", safeUrl)
                    put("changelog_en", latest?.optString("changelog_en", "") ?: "")
                    put("changelog_fa", latest?.optString("changelog_fa", "") ?: "")
                    put("sha256", latest?.optString("sha256", "") ?: "")
                    put("checked_at_ms", System.currentTimeMillis())
                }

                prefs.edit()
                    .putLong(KEY_LAST_CHECK_MS, System.currentTimeMillis())
                    .putLong(KEY_LAST_ERROR_MS, 0L)
                    .putLong(KEY_LAST_APP_VC, currentVc)
                    .putString(KEY_CACHED_JSON, stored.toString())
                    .apply()
            } catch (_: Exception) {
                prefs.edit().putLong(KEY_LAST_ERROR_MS, System.currentTimeMillis()).apply()
            } finally {
                inFlight.set(false)
            }
        }
    }

    fun getCachedUpdate(context: Context): UpdateInfo? {
        val raw = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .getString(KEY_CACHED_JSON, null) ?: return null
        return try {
            val o = JSONObject(raw)
            UpdateInfo(
                updateAvailable = o.optBoolean("update_available", false),
                forceUpdate = o.optBoolean("force_update", false),
                latestVersionCode = o.optInt("version_code", 1),
                latestVersionName = o.optString("version_name", ""),
                minSupportedCode = o.optInt("min_supported_code", 1),
                downloadUrl = o.optString("download_url", ""),
                changelogEn = o.optString("changelog_en", ""),
                changelogFa = o.optString("changelog_fa", ""),
                sha256 = o.optString("sha256", ""),
                checkedAtMs = o.optLong("checked_at_ms", 0L)
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun hasValidatedInternet(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    private fun isSafeDownloadUrl(url: String): Boolean {
        if (url.isEmpty()) return false
        return try {
            val u = URI(url)
            val scheme = u.scheme?.lowercase() ?: return false
            val host = u.host?.lowercase() ?: return false
            scheme == "https" || (scheme == "http" && host == "78.154.103.14")
        } catch (_: Exception) {
            false
        }
    }

    @Suppress("DEPRECATION")
    private fun getAppVersionCode(context: Context): Long {
        return try {
            val info = if (Build.VERSION.SDK_INT >= 33) {
                context.packageManager.getPackageInfo(
                    context.packageName,
                    PackageManager.PackageInfoFlags.of(0L)
                )
            } else {
                context.packageManager.getPackageInfo(context.packageName, 0)
            }
            if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
        } catch (_: Exception) {
            1L
        }
    }
}
