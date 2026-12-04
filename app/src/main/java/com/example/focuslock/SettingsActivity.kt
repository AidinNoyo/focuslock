package com.example.focuslock

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.os.Build
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.View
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
            R.id.rowSoonNotifications,
            R.id.rowSoonSounds,
            R.id.rowSoonBackup,
            
        ).forEach { id ->
            findViewById<View>(id).isEnabled = false
        }

        findViewById<View?>(R.id.rowWidgets)?.setOnClickListener { showWidgetHelper() }
        render()
    }

    private fun showWidgetHelper() {
        val fa = FocusStateManager.getLanguage(this) == "fa"
        // Try pin Focus Control widget (Android 8+)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val mgr = AppWidgetManager.getInstance(this)
                val cn = ComponentName(this, FocusControlWidget::class.java)
                if (mgr.isRequestPinAppWidgetSupported) {
                    mgr.requestPinAppWidget(cn, null, null)
                    Toast.makeText(
                        this,
                        if (fa) "ویجت را تأیید کنید" else "Confirm the widget on home screen",
                        Toast.LENGTH_SHORT
                    ).show()
                    return
                }
            }
        } catch (_: Exception) {}
        Toast.makeText(
            this,
            if (fa)
                "از صفحه اصلی: ویجت‌ها → FocusLock (Control / Stats / Quick Focus)"
            else
                "Home screen → Widgets → FocusLock (Control / Stats / Quick Focus)",
            Toast.LENGTH_LONG
        ).show()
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
        findViewById<TextView>(R.id.tvSoonNotifications).text = tr("Notification style", "سبک اعلان‌ها")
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
