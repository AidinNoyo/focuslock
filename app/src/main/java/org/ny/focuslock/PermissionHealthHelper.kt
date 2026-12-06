package org.ny.focuslock

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Activity
import android.app.AppOpsManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityManager
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

object PermissionHealthHelper {

    const val REQ_NOTIF = 901

    enum class MissingPerm {
        ACCESSIBILITY,
        OVERLAY,
        USAGE_STATS,
        NOTIFICATIONS,
        BATTERY
    }

    fun getMissingPermissions(context: Context): List<MissingPerm> {
        val missing = mutableListOf<MissingPerm>()
        if (!isAccessibilityEnabled(context)) missing.add(MissingPerm.ACCESSIBILITY)
        if (!Settings.canDrawOverlays(context)) missing.add(MissingPerm.OVERLAY)
        if (!isUsageStatsGranted(context)) missing.add(MissingPerm.USAGE_STATS)
        if (!isNotificationsGranted(context)) missing.add(MissingPerm.NOTIFICATIONS)
        if (!isBatteryUnrestricted(context)) missing.add(MissingPerm.BATTERY)
        return missing
    }

    fun getSignature(context: Context): String = getMissingPermissions(context).joinToString(",") { it.name }

    private fun isAccessibilityEnabled(context: Context): Boolean {
        return try {
            val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
            val active = am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                ?.any { it.id.contains(context.packageName) || it.resolveInfo?.serviceInfo?.packageName == context.packageName } == true
            if (active) return true
            val enabledStr = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
            enabledStr.contains("${context.packageName}/")
        } catch (_: Exception) {
            false
        }
    }

    private fun isUsageStatsGranted(context: Context): Boolean {
        return try {
            val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                appOps.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
            } else {
                @Suppress("DEPRECATION")
                appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
            }
            mode == AppOpsManager.MODE_ALLOWED
        } catch (_: Exception) {
            false
        }
    }

    private fun isNotificationsGranted(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                return false
            }
        }
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        return nm.areNotificationsEnabled()
    }

    private fun isBatteryUnrestricted(context: Context): Boolean {
        return try {
            val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
            pm.isIgnoringBatteryOptimizations(context.packageName)
        } catch (_: Exception) {
            true
        }
    }

    fun requestPermission(activity: Activity, perm: MissingPerm, isFa: Boolean) {
        val pkgUri = Uri.parse("package:${activity.packageName}")
        when (perm) {
            MissingPerm.ACCESSIBILITY -> {
                val msg = if (isFa) {
                    "سرویس NyFocusLock را فعال کنید (اگر قفل بود: اطلاعات برنامه > سه نقطه > اجازه تنظیمات محدود)"
                } else {
                    "Turn on NyFocusLock in Accessibility (if greyed out: App Info > 3-dots > Allow restricted settings)"
                }
                Toast.makeText(activity, msg, Toast.LENGTH_LONG).show()
                if (!safeStart(activity, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))) {
                    safeStart(activity, Intent(Settings.ACTION_SETTINGS))
                }
            }
            MissingPerm.OVERLAY -> {
                val specific = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pkgUri)
                if (!safeStart(activity, specific)) {
                    if (!safeStart(activity, Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION))) {
                        safeStart(activity, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri))
                    }
                }
            }
            MissingPerm.USAGE_STATS -> {
                val msg = if (isFa) "NyFocusLock را پیدا کرده و دسترسی آمار مصرف را فعال کنید" else "Find NyFocusLock and enable Usage Access"
                Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
                if (!safeStart(activity, Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))) {
                    safeStart(activity, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri))
                }
            }
            MissingPerm.NOTIFICATIONS -> {
                val prefs = activity.getSharedPreferences("focus_perm_ui", Context.MODE_PRIVATE)
                val askedBefore = prefs.getBoolean("asked_notif", false)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
                    (!askedBefore || activity.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS))
                ) {
                    prefs.edit().putBoolean("asked_notif", true).apply()
                    activity.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIF)
                } else {
                    val notifIntent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                        putExtra(Settings.EXTRA_APP_PACKAGE, activity.packageName)
                    }
                    if (!safeStart(activity, notifIntent)) {
                        safeStart(activity, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri))
                    }
                }
            }
            MissingPerm.BATTERY -> {
                val reqIntent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkgUri)
                if (!safeStart(activity, reqIntent)) {
                    if (!safeStart(activity, Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))) {
                        safeStart(activity, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri))
                    }
                }
            }
        }
    }

    private fun safeStart(activity: Activity, intent: Intent): Boolean {
        return try {
            if (intent.resolveActivity(activity.packageManager) == null) return false
            activity.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun renderBanner(activity: Activity, banner: LinearLayout, isFa: Boolean) {
        val missing = getMissingPermissions(activity)
        if (missing.isEmpty()) {
            if (banner.visibility == View.VISIBLE) {
                banner.animate().alpha(0f).setDuration(180).withEndAction {
                    banner.visibility = View.GONE
                    banner.removeAllViews()
                }.start()
            } else {
                banner.visibility = View.GONE
            }
            return
        }

        banner.removeAllViews()
        banner.layoutDirection = if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            banner.outlineSpotShadowColor = Color.parseColor("#88EF4444")
            banner.outlineAmbientShadowColor = Color.parseColor("#44EF4444")
        }

        val header = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(ImageView(activity).apply {
            setImageResource(R.drawable.ic_shield_alert)
            setColorFilter(Color.parseColor("#FFF87171"))
            layoutParams = LinearLayout.LayoutParams(dp(activity, 24), dp(activity, 24))
        })

        val titleCol = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(activity, 10)
            }
        }
        titleCol.addView(TextView(activity).apply {
            text = if (isFa) "دسترسی‌های ضروری ناقص است (${missing.size})" else "Missing Required Permissions (${missing.size})"
            setTextColor(Color.parseColor("#FFFEE2E2"))
            textSize = 14.5f
            setTypeface(null, Typeface.BOLD)
        })
        titleCol.addView(TextView(activity).apply {
            text = if (isFa) "برای کارکرد صحیح مسدودسازی روی هر مورد بزنید:" else "Tap any item below to open permission settings:"
            setTextColor(Color.parseColor("#FFFCA5A5"))
            textSize = 11.5f
        })
        header.addView(titleCol)
        banner.addView(header)

        missing.forEach { perm ->
            val (name, desc) = when (perm) {
                MissingPerm.ACCESSIBILITY -> (if (isFa) "سرویس دسترسی (Accessibility)" else "Accessibility Service") to
                    (if (isFa) "بستن برنامه‌ها و فیلتر محتوا" else "Detects & blocks apps and URLs")
                MissingPerm.OVERLAY -> (if (isFa) "نمایش روی برنامه‌ها (Overlay)" else "Display Over Other Apps") to
                    (if (isFa) "نمایش صفحه قفل روی برنامه‌ها" else "Shows the lock screen overlay")
                MissingPerm.USAGE_STATS -> (if (isFa) "دسترسی آمار مصرف (Usage)" else "Usage Stats Access") to
                    (if (isFa) "نمودار مصرف و سقف روزانه" else "Screen time charts & daily limits")
                MissingPerm.NOTIFICATIONS -> (if (isFa) "اعلان‌ها (Notifications)" else "Post Notifications") to
                    (if (isFa) "پایداری تایمر و سرویس در پس‌زمینه" else "Keeps focus timer service alive")
                MissingPerm.BATTERY -> (if (isFa) "باتری بدون محدودیت" else "Unrestricted Battery") to
                    (if (isFa) "جلوگیری از بستن برنامه توسط سیستم" else "Prevents OS from killing blocker")
            }

            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true
                isFocusable = true
                setBackgroundResource(R.drawable.bg_glass_danger_inner)
                setPadding(dp(activity, 10), dp(activity, 8), dp(activity, 10), dp(activity, 8))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(activity, 8)
                }
                setOnClickListener { requestPermission(activity, perm, isFa) }
            }
            val textCol = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(activity, 8)
                }
            }
            textCol.addView(TextView(activity).apply {
                text = "• $name"
                setTextColor(Color.WHITE)
                textSize = 12.5f
                setTypeface(null, Typeface.BOLD)
            })
            textCol.addView(TextView(activity).apply {
                text = desc
                setTextColor(Color.parseColor("#FFFCA5A5"))
                textSize = 11f
            })
            row.addView(textCol)

            row.addView(TextView(activity).apply {
                text = if (isFa) "فعال‌سازی" else "Grant"
                setTextColor(Color.WHITE)
                textSize = 11.5f
                setTypeface(null, Typeface.BOLD)
                isClickable = true
                isFocusable = true
                setBackgroundResource(R.drawable.bg_btn_danger_pill)
                setPadding(dp(activity, 12), dp(activity, 6), dp(activity, 12), dp(activity, 6))
                setOnClickListener { requestPermission(activity, perm, isFa) }
            })
            banner.addView(row)
        }

        banner.addView(TextView(activity).apply {
            text = if (isFa) "اعطای دسترسی بعدی (${missing.size} باقی‌مانده)" else "Grant Permission (${missing.size} left)"
            setTextColor(Color.WHITE)
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            setBackgroundResource(R.drawable.bg_btn_danger_pill)
            setPadding(dp(activity, 14), dp(activity, 10), dp(activity, 14), dp(activity, 10))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(activity, 10)
            }
            setOnClickListener { requestPermission(activity, missing.first(), isFa) }
        })

        if (banner.visibility != View.VISIBLE) {
            banner.alpha = 0f
            banner.translationY = -dp(activity, 8).toFloat()
            banner.visibility = View.VISIBLE
            banner.animate().alpha(1f).translationY(0f).setDuration(220).setInterpolator(DecelerateInterpolator()).start()
        }
    }

    private fun dp(c: Context, v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), c.resources.displayMetrics).toInt()
}
