package com.example.focuslock

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast

class SettingsActivity : Activity() {
    private var isFa = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        UiUtils.applySystemBarInsets(findViewById(R.id.settingsRoot))
        findViewById<View>(R.id.btnLangEn).setOnClickListener { setLang("en") }
        findViewById<View>(R.id.btnLangFa).setOnClickListener { setLang("fa") }
        listOf(
            R.id.rowSoonSounds,
            R.id.rowSoonBackup
        ).forEach { id ->
            findViewById<View>(id).isEnabled = false
        }
        findViewById<View>(R.id.rowSoonNotifications).apply {
            isEnabled = true
            isClickable = true
            isFocusable = true
            alpha = 1f
            setOnClickListener { openLiveNotificationSettings() }
        }
        findViewById<View?>(R.id.rowWidgets)?.setOnClickListener { showWidgetHelper() }
        render()
    }

    private fun openLiveNotificationSettings() {
        val intents = mutableListOf<Intent>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
            intents.add(
                Intent(Settings.ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS).apply {
                    putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                }
            )
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            intents.add(
                Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).apply {
                    putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                    putExtra(Settings.EXTRA_CHANNEL_ID, FocusTimerService.CHANNEL_ID)
                }
            )
            intents.add(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                    putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                }
            )
        }
        for (i in intents) {
            try {
                if (i.resolveActivity(packageManager) != null) {
                    startActivity(i)
                    return
                }
            } catch (_: Exception) {}
        }
        Toast.makeText(
            this,
            tr("Open App Info -> Notifications to customize", "تنظیمات برنامه -> اعلان‌ها را بررسی کنید"),
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun showWidgetHelper() {
        val fa = FocusStateManager.getLanguage(this) == "fa"
        val items = arrayOf(
            if (fa) "کنترل کامل فوکوس (زنده + Break)" else "Focus Control (Live + Break)",
            if (fa) "گزارش و نمودار دایره‌ای امروز" else "Today Stats & Study Donut",
            if (fa) "شروع سریع پومودورو (15/25/45/60)" else "Quick Focus (15/25/45/60)",
            if (fa) "انتخاب سریع درس (Study Subjects)" else "Study Subjects Switcher",
            if (fa) "ویجت کپسولی جمع‌وجور (2x1)" else "Compact Lock Pill (2x1)"
        )
        val classes = arrayOf(
            FocusControlWidget::class.java,
            FocusStatsWidget::class.java,
            PomodoroWidget::class.java,
            StudySubjectsWidget::class.java,
            CompactLockWidget::class.java
        )
        android.app.AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(if (fa) "انتخاب ویدجت" else "Choose Widget")
            .setItems(items) { _, idx ->
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        val mgr = AppWidgetManager.getInstance(this)
                        val cn = ComponentName(this, classes[idx])
                        if (mgr.isRequestPinAppWidgetSupported) {
                            mgr.requestPinAppWidget(cn, null, null)
                            Toast.makeText(this, if (fa) "ویدجت را تأیید کنید" else "Confirm widget on home screen", Toast.LENGTH_SHORT).show()
                            return@setItems
                        }
                    }
                } catch (_: Exception) {}
                Toast.makeText(this, if (fa) "از صفحه اصلی → Widgets → FocusLock اضافه کنید" else "Home screen → Widgets → FocusLock", Toast.LENGTH_LONG).show()
            }
            .setNegativeButton(if (fa) "بستن" else "Close", null)
            .show()
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        super.onBackPressed()
        overridePendingTransition(R.anim.slide_in_left, R.anim.slide_out_right)
    }

    private fun tr(en: String, fa: String) = if (isFa) fa else en

    private fun setLang(lang: String) {
        FocusStateManager.setLanguage(this, lang)
        render()
        Toast.makeText(this, tr("Language updated", "زبان به‌روز شد"), Toast.LENGTH_SHORT).show()
    }

    private fun render() {
        isFa = FocusStateManager.getLanguage(this) == "fa"
        window.decorView.layoutDirection =
            if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        findViewById<TextView>(R.id.tvSettingsTitle).text = tr("Settings", "تنظیمات")
        findViewById<TextView>(R.id.tvSettingsSubtitle).text =
            tr("Language & preferences", "زبان و تنظیمات")
        findViewById<TextView>(R.id.tvLangHeading).text = tr("Language", "زبان")
        findViewById<TextView>(R.id.tvSoonHeading).text = tr("More options", "گزینه‌های بیشتر")
        findViewById<TextView>(R.id.tvSoonNotifications).apply {
            text = tr("Dynamic Island & Live Updates", "داینامیک آیلند و اعلان زنده")
            setTextColor(Color.parseColor("#ECFDF5"))
        }
        val rowNotif = findViewById<ViewGroup>(R.id.rowSoonNotifications)
        if (rowNotif.childCount > 1) {
            val badge = rowNotif.getChildAt(1) as? TextView
            val liveReady = Build.VERSION.SDK_INT < Build.VERSION_CODES.BAKLAVA ||
                HyperIslandHelper.canPostLiveUpdates(this)
            badge?.text = if (liveReady) tr("active", "فعال") else tr("enable", "فعال‌سازی")
            badge?.setTextColor(
                Color.parseColor(if (liveReady) "#34D399" else "#FBBF24")
            )
        }
        findViewById<TextView>(R.id.tvSoonSounds).text = tr("Focus sounds", "صداهای فوکوس")
        findViewById<TextView>(R.id.tvSoonBackup).text = tr("Cloud backup", "پشتیبان ابری")

        val lang = FocusStateManager.getLanguage(this)
        styleChip(findViewById(R.id.btnLangEn), lang == "en")
        styleChip(findViewById(R.id.btnLangFa), lang == "fa")
        findViewById<TextView?>(R.id.tvWidgetsTitle)?.text = tr("Home widgets", "ویجت‌های صفحه اصلی")
        findViewById<TextView?>(R.id.tvWidgetsDesc)?.text = tr(
            "Control · Stats · Quick 15/25/45 — tap to add",
            "کنترل · آمار · فوکوس ۱۵/۲۵/۴۵ — برای افزودن لمس کنید"
        )
        findViewById<TextView?>(R.id.tvWidgetsBadge)?.text = "3"
    }

    private fun styleChip(tv: TextView, active: Boolean) {
        tv.setBackgroundResource(if (active) R.drawable.bg_chip_active else R.drawable.bg_chip)
        tv.setTextColor(if (active) Color.WHITE else Color.parseColor("#CBD5E1"))
    }
}
