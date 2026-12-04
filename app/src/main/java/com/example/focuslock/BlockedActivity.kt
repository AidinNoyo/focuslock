package com.example.focuslock

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.window.OnBackInvokedDispatcher

class BlockedActivity : Activity() {

    private lateinit var rootBlocked: LinearLayout
    private lateinit var cardBlockedMain: LinearLayout
    private lateinit var tvBlockedBadge: TextView
    private lateinit var tvBlockedTitle: TextView
    private lateinit var tvBlockedQuote: TextView
    private lateinit var tvBlockedModeLabel: TextView
    private lateinit var tvBlockedClock: TextView
    private lateinit var tvBlockedStats: TextView
    private lateinit var blockedRingView: FocusRingView
    private lateinit var btnGoHome: Button

    private var reasonCode = "APP_TIMER"
    private val handler = Handler(Looper.getMainLooper())

    private val ticker = object : Runnable {
        override fun run() {
            val strings = AppStrings.get(FocusStateManager.getLanguage(this@BlockedActivity))
            if (reasonCode == "ADULT_CONTENT" || reasonCode == "WEBSITE_BLOCK" ||
                reasonCode == "SCHEDULE_BLOCK" || reasonCode == "DAILY_LIMIT"
            ) {
                tvBlockedModeLabel.text = when (reasonCode) {
                    "ADULT_CONTENT" -> strings.pornBlockedLabel
                    "WEBSITE_BLOCK" -> strings.webBlockedLabel
                    "SCHEDULE_BLOCK" -> strings.scheduleBlockedLabel
                    else -> strings.limitBlockedLabel
                }
                tvBlockedClock.text = if (reasonCode == "DAILY_LIMIT") "LIMIT" else "LOCK"
                blockedRingView.isActive = true
                blockedRingView.isStopwatchMode = false
                blockedRingView.progress = 1f
                return
            }

            if (!FocusStateManager.isRunning(this@BlockedActivity)) {
                goHome()
                return
            }
            val mode = FocusStateManager.getMode(this@BlockedActivity)
            tvBlockedModeLabel.text = if (mode == FocusMode.TIMER) strings.blockedRemaining else strings.blockedElapsed
            val millis = if (mode == FocusMode.TIMER) {
                FocusStateManager.getRemainingMillis(this@BlockedActivity)
            } else {
                FocusStateManager.getElapsedMillis(this@BlockedActivity)
            }
            tvBlockedClock.text = FocusStateManager.formatMillis(millis)
            blockedRingView.isActive = true
            blockedRingView.isStopwatchMode = (mode == FocusMode.STOPWATCH)
            if (mode == FocusMode.STOPWATCH) {
                blockedRingView.stopwatchStartMillis =
                    System.currentTimeMillis() - FocusStateManager.getElapsedMillis(this@BlockedActivity)
            }
            blockedRingView.progress = FocusStateManager.getTimerProgress(this@BlockedActivity)
            handler.postDelayed(this, 250L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_blocked)

        rootBlocked = findViewById(R.id.rootBlocked)
        UiUtils.applySystemBarInsets(rootBlocked)

        cardBlockedMain = findViewById(R.id.cardBlockedMain)
        tvBlockedBadge = findViewById(R.id.tvBlockedBadge)
        tvBlockedTitle = findViewById(R.id.tvBlockedTitle)
        tvBlockedQuote = findViewById(R.id.tvBlockedQuote)
        tvBlockedModeLabel = findViewById(R.id.tvBlockedModeLabel)
        tvBlockedClock = findViewById(R.id.tvBlockedClock)
        tvBlockedStats = findViewById(R.id.tvBlockedStats)
        blockedRingView = findViewById(R.id.blockedRingView)
        btnGoHome = findViewById(R.id.btnGoHome)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val greenShadow = Color.parseColor("#10B981")
            cardBlockedMain.outlineSpotShadowColor = greenShadow
            cardBlockedMain.outlineAmbientShadowColor = greenShadow
            btnGoHome.outlineSpotShadowColor = greenShadow
        }

        btnGoHome.setOnClickListener { goHome() }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT
            ) { goHome() }
        }
    }

    override fun onResume() {
        super.onResume()
        val strings = AppStrings.get(FocusStateManager.getLanguage(this))
        window.decorView.layoutDirection =
            if (strings.isRtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR

        reasonCode = FocusStateManager.getLastBlockReason(this)
        val appOrSite = FocusStateManager.getLastBlockedAppName(this)
        val blockedCount = FocusStateManager.getTodayBlockedAttempts(this)

        when (reasonCode) {
            "ADULT_CONTENT" -> {
                tvBlockedBadge.text = strings.pornBlockedBadge
                tvBlockedTitle.text = strings.pornBlockedTitle
            }
            "WEBSITE_BLOCK" -> {
                tvBlockedBadge.text = strings.webBlockedBadge
                tvBlockedTitle.text = strings.webBlockedTitle(appOrSite)
            }
            "SCHEDULE_BLOCK" -> {
                tvBlockedBadge.text = strings.scheduleBlockedBadge
                tvBlockedTitle.text = strings.blockedTitle(appOrSite)
            }
            "DAILY_LIMIT" -> {
                tvBlockedBadge.text = strings.limitBlockedBadge
                tvBlockedTitle.text = strings.limitBlockedTitle(appOrSite)
            }
            else -> {
                tvBlockedBadge.text = strings.blockedBadge
                tvBlockedTitle.text = strings.blockedTitle(appOrSite)
            }
        }
        tvBlockedQuote.text = strings.quotes.random()
        tvBlockedStats.text = strings.blockedStatsToday(blockedCount)
        btnGoHome.text = strings.goHome

        handler.post(ticker)
    }

    override fun onPause() {
        handler.removeCallbacks(ticker)
        super.onPause()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        goHome()
    }

    private fun goHome() {
        val homeIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_HOME)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        startActivity(homeIntent)
        finish()
    }
}
