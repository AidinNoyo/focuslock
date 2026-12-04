package com.example.focuslock

import android.app.Activity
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
            R.id.rowSoonWidgets
        ).forEach { id ->
            findViewById<View>(id).isEnabled = false
        }

        render()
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
        findViewById<TextView>(R.id.tvSoonWidgets).text = tr("Home widgets", "ویجت صفحه اصلی")

        val lang = FocusStateManager.getLanguage(this)
        styleChip(findViewById(R.id.btnLangEn), lang == "en")
        styleChip(findViewById(R.id.btnLangFa), lang == "fa")
    }

    private fun styleChip(tv: TextView, active: Boolean) {
        tv.setBackgroundResource(if (active) R.drawable.bg_chip_active else R.drawable.bg_chip)
        tv.setTextColor(if (active) Color.WHITE else Color.parseColor("#CBD5E1"))
    }
}
