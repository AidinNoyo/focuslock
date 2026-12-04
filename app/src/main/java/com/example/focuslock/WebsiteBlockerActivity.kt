package com.example.focuslock

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.transition.TransitionManager
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import java.util.Locale

class WebsiteBlockerActivity : Activity() {

    private lateinit var rootWeb: LinearLayout
    private lateinit var tvWebTitle: TextView
    private lateinit var tvWebNote: TextView
    private lateinit var tvWebEnabledTitle: TextView
    private lateinit var swWebEnabled: Switch
    private lateinit var tvWebAlwaysTitle: TextView
    private lateinit var tvWebAlwaysDesc: TextView
    private lateinit var swWebAlways: Switch
    private lateinit var etWebDomain: EditText
    private lateinit var btnAddWeb: Button
    private lateinit var tvWebQuickTitle: TextView
    private lateinit var quickSitesRow: LinearLayout
    private lateinit var tvWebEmpty: TextView
    private lateinit var webListContainer: LinearLayout

    private var currentLang = "en"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(
                OVERRIDE_TRANSITION_CLOSE,
                R.anim.slide_in_left,
                R.anim.slide_out_right
            )
        }
        setContentView(R.layout.activity_website_blocker)

        rootWeb = findViewById(R.id.rootWeb)
        UiUtils.applySystemBarInsets(rootWeb)

        tvWebTitle = findViewById(R.id.tvWebTitle)
        tvWebNote = findViewById(R.id.tvWebNote)
        tvWebEnabledTitle = findViewById(R.id.tvWebEnabledTitle)
        swWebEnabled = findViewById(R.id.swWebEnabled)
        tvWebAlwaysTitle = findViewById(R.id.tvWebAlwaysTitle)
        tvWebAlwaysDesc = findViewById(R.id.tvWebAlwaysDesc)
        swWebAlways = findViewById(R.id.swWebAlways)
        etWebDomain = findViewById(R.id.etWebDomain)
        btnAddWeb = findViewById(R.id.btnAddWeb)
        tvWebQuickTitle = findViewById(R.id.tvWebQuickTitle)
        quickSitesRow = findViewById(R.id.quickSitesRow)
        tvWebEmpty = findViewById(R.id.tvWebEmpty)
        webListContainer = findViewById(R.id.webListContainer)

        currentLang = FocusStateManager.getLanguage(this)
        val strings = AppStrings.get(currentLang)
        window.decorView.layoutDirection =
            if (strings.isRtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR

        tvWebTitle.text = strings.webTitle
        tvWebNote.text = strings.webLimitationNote
        tvWebEnabledTitle.text = strings.webEnabledTitle
        tvWebAlwaysTitle.text = strings.webAlwaysTitle
        tvWebAlwaysDesc.text = strings.webAlwaysDesc
        etWebDomain.hint = strings.webInputHint
        btnAddWeb.text = strings.webAddBtn
        tvWebQuickTitle.text = strings.webQuickTitle
        tvWebEmpty.text = strings.webEmpty

        swWebEnabled.isChecked = FocusStateManager.isWebBlockerEnabled(this)
        swWebAlways.isChecked = FocusStateManager.isWebBlockerAlways(this)
        styleSwitch(swWebEnabled, swWebEnabled.isChecked)
        styleSwitch(swWebAlways, swWebAlways.isChecked)

        swWebEnabled.setOnCheckedChangeListener { _, checked ->
            FocusStateManager.setWebBlockerEnabled(this, checked)
            styleSwitch(swWebEnabled, checked)
        }
        swWebAlways.setOnCheckedChangeListener { _, checked ->
            FocusStateManager.setWebBlockerAlways(this, checked)
            styleSwitch(swWebAlways, checked)
        }

        btnAddWeb.setOnClickListener {
            addDomain(etWebDomain.text.toString())
            etWebDomain.setText("")
        }

        val quickSites = listOf("youtube.com", "instagram.com", "tiktok.com", "x.com")
        quickSites.forEach { site ->
            val chip = Button(this).apply {
                text = "+ $site"
                isAllCaps = false
                setTextColor(Color.parseColor("#A7F3D0"))
                setBackgroundResource(R.drawable.bg_chip)
                textSize = 10f
                setPadding(12, 0, 12, 0)
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    UiUtils.dpToPx(this@WebsiteBlockerActivity, 32),
                    1f
                ).apply { marginEnd = UiUtils.dpToPx(this@WebsiteBlockerActivity, 4) }
                setOnClickListener { addDomain(site) }
            }
            quickSitesRow.addView(chip)
        }

        renderList()
    }

    override fun finish() {
        super.finish()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            @Suppress("DEPRECATION")
            overridePendingTransition(R.anim.slide_in_left, R.anim.slide_out_right)
        }
    }

    private fun styleSwitch(sw: Switch, checked: Boolean) {
        sw.thumbTintList = ColorStateList.valueOf(
            Color.parseColor(if (checked) "#34D399" else "#64748B")
        )
        sw.trackTintList = ColorStateList.valueOf(
            Color.parseColor(if (checked) "#059669" else "#1E293B")
        )
    }

    private fun normalizeDomain(raw: String): String {
        return raw.trim()
            .lowercase(Locale.US)
            .removePrefix("https://")
            .removePrefix("http://")
            .removePrefix("www.")
            .substringBefore("/")
            .trim()
    }

    private fun addDomain(raw: String) {
        val domain = normalizeDomain(raw)
        if (domain.isEmpty() || !domain.contains(".")) return
        val current = FocusStateManager.getBlockedWebsites(this).toMutableSet()
        current.add(domain)
        FocusStateManager.setBlockedWebsites(this, current)
        renderList()
    }

    private fun renderList() {
        val strings = AppStrings.get(currentLang)
        TransitionManager.beginDelayedTransition(webListContainer)
        webListContainer.removeAllViews()

        val sites = FocusStateManager.getBlockedWebsites(this).sorted()
        if (sites.isEmpty()) {
            tvWebEmpty.visibility = View.VISIBLE
            return
        }
        tvWebEmpty.visibility = View.GONE

        val dp12 = UiUtils.dpToPx(this, 12)
        val dp8 = UiUtils.dpToPx(this, 8)

        sites.forEach { site ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundResource(R.drawable.bg_glass_card)
                setPadding(dp12, dp12, dp12, dp12)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp8 }
            }
            val tv = TextView(this).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                text = site
                setTextColor(Color.parseColor("#ECFDF5"))
                textSize = 14f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            }
            val delBtn = Button(this).apply {
                text = strings.delete
                isAllCaps = false
                setTextColor(Color.parseColor("#FCA5A5"))
                setBackgroundResource(R.drawable.bg_chip)
                textSize = 11f
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    UiUtils.dpToPx(this@WebsiteBlockerActivity, 32)
                )
                setOnClickListener {
                    val updated = FocusStateManager.getBlockedWebsites(this@WebsiteBlockerActivity).toMutableSet()
                    updated.remove(site)
                    FocusStateManager.setBlockedWebsites(this@WebsiteBlockerActivity, updated)
                    renderList()
                }
            }
            card.addView(tv)
            card.addView(delBtn)
            webListContainer.addView(card)
        }
    }
}
