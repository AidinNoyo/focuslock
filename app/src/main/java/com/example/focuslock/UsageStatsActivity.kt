package com.example.focuslock

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.transition.TransitionManager
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView

class UsageStatsActivity : Activity() {

    private lateinit var rootUsage: LinearLayout
    private lateinit var tvUsageTitle: TextView
    private lateinit var rangeToggleBox: LinearLayout
    private lateinit var btnRangeToday: Button
    private lateinit var btnRangeWeek: Button
    private lateinit var btnTabAllUsage: Button
    private lateinit var btnTabLimitProgress: Button
    private lateinit var cardUsagePerm: LinearLayout
    private lateinit var tvUsagePermDesc: TextView
    private lateinit var btnGrantUsagePerm: Button
    private lateinit var cardChart: LinearLayout
    private lateinit var usageChartView: UsageChartView
    private lateinit var tvTotalScreenLabel: TextView
    private lateinit var tvTotalScreenTime: TextView
    private lateinit var legendContainer: LinearLayout
    private lateinit var tvUsageEmpty: TextView
    private lateinit var usageListContainer: LinearLayout

    private var currentLang = "en"
    private var selectedDays = 1
    private var showLimitTab = false

    private val chartColors = listOf(
        Color.parseColor("#34D399"),
        Color.parseColor("#10B981"),
        Color.parseColor("#2DD4BF"),
        Color.parseColor("#059669"),
        Color.parseColor("#6EE7B7"),
        Color.parseColor("#334155")
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(
                OVERRIDE_TRANSITION_CLOSE,
                R.anim.slide_in_left,
                R.anim.slide_out_right
            )
        }
        setContentView(R.layout.activity_usage_stats)

        rootUsage = findViewById(R.id.rootUsage)
        UiUtils.applySystemBarInsets(rootUsage)

        tvUsageTitle = findViewById(R.id.tvUsageTitle)
        rangeToggleBox = findViewById(R.id.rangeToggleBox)
        btnRangeToday = findViewById(R.id.btnRangeToday)
        btnRangeWeek = findViewById(R.id.btnRangeWeek)
        btnTabAllUsage = findViewById(R.id.btnTabAllUsage)
        btnTabLimitProgress = findViewById(R.id.btnTabLimitProgress)
        cardUsagePerm = findViewById(R.id.cardUsagePerm)
        tvUsagePermDesc = findViewById(R.id.tvUsagePermDesc)
        btnGrantUsagePerm = findViewById(R.id.btnGrantUsagePerm)
        cardChart = findViewById(R.id.cardChart)
        usageChartView = findViewById(R.id.usageChartView)
        tvTotalScreenLabel = findViewById(R.id.tvTotalScreenLabel)
        tvTotalScreenTime = findViewById(R.id.tvTotalScreenTime)
        legendContainer = findViewById(R.id.legendContainer)
        tvUsageEmpty = findViewById(R.id.tvUsageEmpty)
        usageListContainer = findViewById(R.id.usageListContainer)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            cardChart.outlineSpotShadowColor = Color.parseColor("#10B981")
            cardChart.outlineAmbientShadowColor = Color.parseColor("#10B981")
        }

        currentLang = FocusStateManager.getLanguage(this)
        val strings = AppStrings.get(currentLang)
        window.decorView.layoutDirection =
            if (strings.isRtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR

        tvUsageTitle.text = strings.usageTitle
        btnRangeToday.text = strings.rangeToday
        btnRangeWeek.text = strings.rangeWeek
        btnTabAllUsage.text = strings.tabAllUsage
        btnTabLimitProgress.text = strings.tabLimitProgress
        tvUsagePermDesc.text = strings.usagePermDesc
        btnGrantUsagePerm.text = strings.grantUsagePerm
        tvTotalScreenLabel.text = strings.totalScreenTime

        btnGrantUsagePerm.setOnClickListener {
            startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
        }

        btnRangeToday.setOnClickListener {
            if (selectedDays != 1) {
                selectedDays = 1
                refreshTabs()
                loadUsageStats()
            }
        }

        btnRangeWeek.setOnClickListener {
            if (selectedDays != 7) {
                selectedDays = 7
                refreshTabs()
                loadUsageStats()
            }
        }

        btnTabAllUsage.setOnClickListener {
            if (showLimitTab) {
                showLimitTab = false
                refreshTabs()
                loadUsageStats()
            }
        }

        btnTabLimitProgress.setOnClickListener {
            if (!showLimitTab) {
                showLimitTab = true
                refreshTabs()
                loadUsageStats()
            }
        }

        refreshTabs()
    }

    override fun onResume() {
        super.onResume()
        loadUsageStats()
    }

    override fun finish() {
        super.finish()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            @Suppress("DEPRECATION")
            overridePendingTransition(R.anim.slide_in_left, R.anim.slide_out_right)
        }
    }

    private fun refreshTabs() {
        rangeToggleBox.visibility = if (showLimitTab) View.INVISIBLE else View.VISIBLE

        if (!showLimitTab) {
            btnTabAllUsage.setBackgroundResource(R.drawable.bg_btn_emerald)
            btnTabAllUsage.setTextColor(Color.parseColor("#022C22"))
            btnTabLimitProgress.setBackgroundColor(Color.TRANSPARENT)
            btnTabLimitProgress.setTextColor(Color.parseColor("#94A3B8"))
        } else {
            btnTabLimitProgress.setBackgroundResource(R.drawable.bg_btn_emerald)
            btnTabLimitProgress.setTextColor(Color.parseColor("#022C22"))
            btnTabAllUsage.setBackgroundColor(Color.TRANSPARENT)
            btnTabAllUsage.setTextColor(Color.parseColor("#94A3B8"))
        }

        if (selectedDays == 1) {
            btnRangeToday.setBackgroundResource(R.drawable.bg_btn_emerald)
            btnRangeToday.setTextColor(Color.parseColor("#022C22"))
            btnRangeWeek.setBackgroundColor(Color.TRANSPARENT)
            btnRangeWeek.setTextColor(Color.parseColor("#94A3B8"))
        } else {
            btnRangeWeek.setBackgroundResource(R.drawable.bg_btn_emerald)
            btnRangeWeek.setTextColor(Color.parseColor("#022C22"))
            btnRangeToday.setBackgroundColor(Color.TRANSPARENT)
            btnRangeToday.setTextColor(Color.parseColor("#94A3B8"))
        }
    }

    private fun loadUsageStats() {
        val hasPerm = FocusStateManager.hasUsageStatsPermission(this)
        cardUsagePerm.visibility = if (hasPerm) View.GONE else View.VISIBLE
        if (!hasPerm) {
            cardChart.visibility = View.GONE
            usageListContainer.removeAllViews()
            tvUsageEmpty.visibility = View.GONE
            return
        }

        Thread {
            val apps = FocusStateManager.getInstalledUserApps(this).associateBy { it.packageName }
            val days = if (showLimitTab) 1 else selectedDays
            val usageMap = FocusStateManager.getAppUsageMap(this, days)
            val limits = FocusStateManager.getUsageLimits(this)

            runOnUiThread {
                if (showLimitTab) {
                    renderLimitsProgress(apps, usageMap, limits)
                } else {
                    val entries = usageMap.mapNotNull { (pkg, ms) ->
                        val appInfo = apps[pkg] ?: return@mapNotNull null
                        if (ms < 5_000L) null else AppUsageEntry(appInfo, ms)
                    }.sortedByDescending { it.millis }
                    renderUsage(entries, limits.associateBy { it.packageName })
                }
            }
        }.start()
    }

    private fun renderLimitsProgress(
        apps: Map<String, AppInfo>,
        usageMap: Map<String, Long>,
        limits: List<AppUsageLimit>
    ) {
        val strings = AppStrings.get(currentLang)
        TransitionManager.beginDelayedTransition(rootUsage)
        cardChart.visibility = View.GONE
        usageListContainer.removeAllViews()

        if (limits.isEmpty()) {
            tvUsageEmpty.text = strings.limitsEmptyInStats
            tvUsageEmpty.visibility = View.VISIBLE
            return
        }
        tvUsageEmpty.visibility = View.GONE

        val inflater = LayoutInflater.from(this)
        limits.forEach { limit ->
            val app = apps[limit.packageName] ?: return@forEach
            val usedMs = usageMap[limit.packageName] ?: 0L
            val limitMs = (limit.limitMinutes * 60_000L).coerceAtLeast(1L)
            val pct = ((usedMs * 100f) / limitMs.toFloat()).toInt().coerceIn(0, 100)

            val card = inflater.inflate(R.layout.item_usage, usageListContainer, false)
            card.findViewById<ImageView>(R.id.ivUsageIcon).setImageDrawable(app.icon)
            card.findViewById<TextView>(R.id.tvUsageAppName).text = app.name
            val durTv = card.findViewById<TextView>(R.id.tvUsageDuration)
            durTv.text = "${FocusStateManager.formatUsageShort(usedMs)} / ${limit.limitMinutes}${strings.minuteUnit} ($pct%)"
            durTv.setTextColor(
                when {
                    pct >= 100 -> Color.parseColor("#F87171")
                    pct >= 75 -> Color.parseColor("#FBBF24")
                    else -> Color.parseColor("#34D399")
                }
            )
            card.findViewById<ProgressBar>(R.id.pbUsageBar).progress = pct.coerceAtLeast(2)
            usageListContainer.addView(card)
        }
    }

    private fun renderUsage(entries: List<AppUsageEntry>, limitsByPkg: Map<String, AppUsageLimit>) {
        val strings = AppStrings.get(currentLang)
        TransitionManager.beginDelayedTransition(rootUsage)
        legendContainer.removeAllViews()
        usageListContainer.removeAllViews()

        if (entries.isEmpty()) {
            cardChart.visibility = View.GONE
            tvUsageEmpty.text = strings.usageEmpty
            tvUsageEmpty.visibility = View.VISIBLE
            return
        }

        cardChart.visibility = View.VISIBLE
        tvUsageEmpty.visibility = View.GONE

        val totalMillis = entries.sumOf { it.millis }
        tvTotalScreenTime.text = FocusStateManager.formatUsageShort(totalMillis)

        val top5 = entries.take(5)
        val segments = top5.mapIndexed { idx, e ->
            UsageChartSegment(e.app.name, e.millis, chartColors[idx])
        }.toMutableList()

        val otherMillis = entries.drop(5).sumOf { it.millis }
        if (otherMillis > 0L) {
            segments.add(UsageChartSegment(strings.otherApps, otherMillis, chartColors[5]))
        }
        usageChartView.segments = segments

        segments.forEach { seg ->
            val pct = ((seg.millis * 100f) / totalMillis.toFloat()).toInt().coerceAtLeast(1)
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(0, 6, 0, 6)
            }
            val dot = View(this).apply {
                val sz = UiUtils.dpToPx(this@UsageStatsActivity, 10)
                layoutParams = LinearLayout.LayoutParams(sz, sz).apply {
                    marginEnd = UiUtils.dpToPx(this@UsageStatsActivity, 8)
                }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(seg.color)
                }
            }
            val nameTv = TextView(this).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                text = seg.label
                setTextColor(Color.parseColor("#ECFDF5"))
                textSize = 12f
            }
            val valTv = TextView(this).apply {
                text = "${FocusStateManager.formatUsageShort(seg.millis)}  ($pct%)"
                setTextColor(Color.parseColor("#6EE7B7"))
                textSize = 12f
            }
            row.addView(dot)
            row.addView(nameTv)
            row.addView(valTv)
            legendContainer.addView(row)
        }

        val maxMillis = entries.first().millis.coerceAtLeast(1L)
        val inflater = LayoutInflater.from(this)
        entries.forEach { entry ->
            val card = inflater.inflate(R.layout.item_usage, usageListContainer, false)
            card.findViewById<ImageView>(R.id.ivUsageIcon).setImageDrawable(entry.app.icon)
            card.findViewById<TextView>(R.id.tvUsageAppName).text = entry.app.name

            val limit = limitsByPkg[entry.app.packageName]
            val durText = if (limit != null && limit.enabled && selectedDays == 1) {
                "${FocusStateManager.formatUsageShort(entry.millis)} / ${limit.limitMinutes}${strings.minuteUnit}"
            } else {
                FocusStateManager.formatUsageShort(entry.millis)
            }
            card.findViewById<TextView>(R.id.tvUsageDuration).text = durText

            val bar = card.findViewById<ProgressBar>(R.id.pbUsageBar)
            bar.progress = ((entry.millis * 100f) / maxMillis.toFloat()).toInt().coerceIn(3, 100)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                card.outlineSpotShadowColor = Color.parseColor("#064E3B")
            }
            usageListContainer.addView(card)
        }
    }
}
