package org.ny.focuslock

import android.Manifest
import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.app.Activity
import android.app.ActivityOptions
import android.app.AlertDialog
import android.app.Dialog
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.transition.TransitionManager
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity(), CloudSyncManager.SyncListener {

    private lateinit var rootContainer: FrameLayout
    private lateinit var rootMain: LinearLayout
    private lateinit var tvAppSubtitle: TextView
    private lateinit var btnToggleLang: Button
    private lateinit var btnMenuHamburger: ImageButton
    private lateinit var menuScrim: View
    private lateinit var cardHamburgerMenu: LinearLayout
    private lateinit var menuItemApps: LinearLayout
    private lateinit var tvMenuApps: TextView
    private lateinit var menuItemUsage: LinearLayout
    private lateinit var tvMenuUsage: TextView
    private lateinit var menuItemRules: LinearLayout
    private lateinit var tvMenuRules: TextView
    private lateinit var menuItemWeb: LinearLayout
    private lateinit var tvMenuWeb: TextView
    private lateinit var menuItemLogs: LinearLayout
    private lateinit var tvMenuLogs: TextView
    private lateinit var menuItemSettings: LinearLayout
    private lateinit var tvMenuSettings: TextView
    private lateinit var layoutPermissions: LinearLayout
    private lateinit var tvPermHeader: TextView
    private lateinit var btnPermAccessibility: Button
    private lateinit var btnPermOverlay: Button
    private lateinit var btnPermNotification: Button
    private lateinit var cardStatFocus: LinearLayout
    private lateinit var cardStatBlocked: LinearLayout
    private lateinit var tvStatMinutesLabel: TextView
    private lateinit var tvStatMinutesValue: TextView
    private lateinit var tvStatBlockedLabel: TextView
    private lateinit var tvStatBlockedValue: TextView
    private lateinit var cardTimerMain: LinearLayout
    private lateinit var btnModeTimer: Button
    private lateinit var btnModeStopwatch: Button
    private lateinit var focusRingView: FocusRingView
    private lateinit var tvRingStatus: TextView
    private lateinit var tvClock: TextView
    private lateinit var layoutTimerControls: LinearLayout
    private lateinit var btnPreset5: Button
    private lateinit var btnPreset15: Button
    private lateinit var btnPreset25: Button
    private lateinit var btnPreset45: Button
    private lateinit var btnPreset60: Button
    private lateinit var btnMinus1: Button
    private lateinit var btnPlus5: Button
    private lateinit var btnCustomTime: Button
    private var btnBreak: Button? = null
    private lateinit var btnStartStop: Button
    private lateinit var btnManageApps: android.view.View
    private lateinit var btnOpenUsage: android.view.View
    private lateinit var btnOpenLogs: android.view.View
    private lateinit var btnOpenSchedules: android.view.View
    private lateinit var btnOpenWebBlocker: android.view.View
    private lateinit var cardOptions: LinearLayout
    private lateinit var rowPornBlocker: LinearLayout
    private lateinit var tvPornTitle: TextView
    private lateinit var tvPornDesc: TextView
    private lateinit var swPornBlocker: Switch
    private lateinit var rowStrictMode: LinearLayout
    private lateinit var tvStrictTitle: TextView
    private lateinit var tvStrictDesc: TextView
    private lateinit var swStrictMode: Switch
    private lateinit var rowKeepAwake: LinearLayout
    private lateinit var tvKeepAwakeTitle: TextView
    private lateinit var tvKeepAwakeDesc: TextView
    private lateinit var swKeepAwake: Switch

    private var selectedMode = FocusMode.TIMER
    private var timerMinutes = 25
    private var currentLang = "en"
    private var isMenuOpen = false
    private var forceLoginDialog: Dialog? = null
    private var suppressSwitchEvents = false
    private var lastOnlineCount: Int = -1
    private val presenceHandler = Handler(Looper.getMainLooper())
    private var netCallback: ConnectivityManager.NetworkCallback? = null
    private val presencePoll = object : Runnable {
        override fun run() {
            refreshOnlineStatus()
            presenceHandler.postDelayed(this, 25_000L)
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private var lastStudyBindKey: String? = null
    private var lastStudyTickMs: Long = 0L
    private val ticker = object : Runnable {
        override fun run() {
            updateClockAndState()
            updateStats()
            val nowMs = System.currentTimeMillis()
            if (nowMs - lastStudyTickMs >= 1000L) {
                lastStudyTickMs = nowMs
                if (FocusStateManager.isRunning(this@MainActivity)) refreshStudyDashboard()
            }
            handler.postDelayed(this, 250L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        setupBentoDashboard()
        setupStudyDashboard()
        setupTodoDashboard()

        rootContainer = findViewById(R.id.rootContainer)
        UiUtils.applySystemBarInsets(rootContainer)

        rootMain = findViewById(R.id.rootMain)
        tvAppSubtitle = findViewById(R.id.tvAppSubtitle)
        findViewById<View?>(R.id.badgeOnlineStatus)?.setOnClickListener { refreshOnlineStatus() }
        btnToggleLang = findViewById(R.id.btnToggleLang)
        btnMenuHamburger = findViewById(R.id.btnMenuHamburger)
        menuScrim = findViewById(R.id.menuScrim)
        cardHamburgerMenu = findViewById(R.id.cardHamburgerMenu)
        menuItemApps = findViewById(R.id.menuItemApps)
        tvMenuApps = findViewById(R.id.tvMenuApps)
        menuItemUsage = findViewById(R.id.menuItemUsage)
        tvMenuUsage = findViewById(R.id.tvMenuUsage)
        menuItemRules = findViewById(R.id.menuItemRules)
        tvMenuRules = findViewById(R.id.tvMenuRules)
        menuItemWeb = findViewById(R.id.menuItemWeb)
        tvMenuWeb = findViewById(R.id.tvMenuWeb)
        menuItemLogs = findViewById(R.id.menuItemLogs)
        tvMenuLogs = findViewById(R.id.tvMenuLogs)
        menuItemSettings = findViewById(R.id.menuItemSettings)
        tvMenuSettings = findViewById(R.id.tvMenuSettings)
        layoutPermissions = findViewById(R.id.layoutPermissions)
        tvPermHeader = findViewById(R.id.tvPermHeader)
        btnPermAccessibility = findViewById(R.id.btnPermAccessibility)
        btnPermOverlay = findViewById(R.id.btnPermOverlay)
        btnPermNotification = findViewById(R.id.btnPermNotification)
        cardStatFocus = findViewById(R.id.cardStatFocus)
        cardStatBlocked = findViewById(R.id.cardStatBlocked)
        tvStatMinutesLabel = findViewById(R.id.tvStatMinutesLabel)
        tvStatMinutesValue = findViewById(R.id.tvStatMinutesValue)
        tvStatBlockedLabel = findViewById(R.id.tvStatBlockedLabel)
        tvStatBlockedValue = findViewById(R.id.tvStatBlockedValue)
        cardTimerMain = findViewById(R.id.cardTimerMain)
        btnModeTimer = findViewById(R.id.btnModeTimer)
        btnModeStopwatch = findViewById(R.id.btnModeStopwatch)
        focusRingView = findViewById(R.id.focusRingView)
        tvRingStatus = findViewById(R.id.tvRingStatus)
        tvClock = findViewById(R.id.tvClock)
        layoutTimerControls = findViewById(R.id.layoutTimerControls)
        btnPreset5 = findViewById(R.id.btnPreset5)
        btnPreset15 = findViewById(R.id.btnPreset15)
        btnPreset25 = findViewById(R.id.btnPreset25)
        btnPreset45 = findViewById(R.id.btnPreset45)
        btnPreset60 = findViewById(R.id.btnPreset60)
        btnMinus1 = findViewById(R.id.btnMinus1)
        btnPlus5 = findViewById(R.id.btnPlus5)
        btnCustomTime = findViewById(R.id.btnCustomTime)
        btnStartStop = findViewById(R.id.btnStartStop)
        btnBreak = findViewById(R.id.btnBreak)
        btnBreak?.setOnClickListener {
            if (FocusStateManager.isRunning(this) && StudyManager.isStudyModeEnabled(this)) {
                StudyManager.toggleBreak(this)
                try {
                    FocusTimerService.syncVisibility(this)
                } catch (_: Exception) {}
                updateClockAndState()
                refreshStudyDashboard()
        refreshTodoDashboard()
            }
        }
        btnManageApps = findViewById(R.id.btnManageApps)
        btnOpenUsage = findViewById(R.id.btnOpenUsage)
        btnOpenLogs = findViewById(R.id.btnOpenLogs)
        btnOpenSchedules = findViewById(R.id.btnOpenSchedules)
        btnOpenWebBlocker = findViewById(R.id.btnOpenWebBlocker)
        cardOptions = findViewById(R.id.cardOptions)
        rowPornBlocker = findViewById(R.id.rowPornBlocker)
        tvPornTitle = findViewById(R.id.tvPornTitle)
        tvPornDesc = findViewById(R.id.tvPornDesc)
        swPornBlocker = findViewById(R.id.swPornBlocker)
        rowStrictMode = findViewById(R.id.rowStrictMode)
        tvStrictTitle = findViewById(R.id.tvStrictTitle)
        tvStrictDesc = findViewById(R.id.tvStrictDesc)
        swStrictMode = findViewById(R.id.swStrictMode)
        rowKeepAwake = findViewById(R.id.rowKeepAwake)
        tvKeepAwakeTitle = findViewById(R.id.tvKeepAwakeTitle)
        tvKeepAwakeDesc = findViewById(R.id.tvKeepAwakeDesc)
        swKeepAwake = findViewById(R.id.swKeepAwake)

        currentLang = FocusStateManager.getLanguage(this)
        selectedMode = if (savedInstanceState != null) {
            FocusMode.valueOf(savedInstanceState.getString("sel_mode", FocusMode.TIMER.name))
        } else {
            FocusStateManager.getMode(this)
        }
        timerMinutes = savedInstanceState?.getInt("timer_mins", 25) ?: 25

        swPornBlocker.isChecked = FocusStateManager.isPornBlockerEnabled(this)
        swStrictMode.isChecked = FocusStateManager.isStrictModeEnabled(this)
        swKeepAwake.isChecked = FocusStateManager.isKeepAwakeEnabled(this)
        applyKeepAwakeFlag(swKeepAwake.isChecked)

        updateSwitchRowAppearance(rowPornBlocker, swPornBlocker, swPornBlocker.isChecked, animate = false)
        updateSwitchRowAppearance(rowStrictMode, swStrictMode, swStrictMode.isChecked, animate = false)
        updateSwitchRowAppearance(rowKeepAwake, swKeepAwake, swKeepAwake.isChecked, animate = false)

        applyGreenShadows()
        attachPressAnimations()
        setupListeners()
        applyLanguage()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("timer_mins", timerMinutes)
        outState.putString("sel_mode", selectedMode.name)
    }

    private fun applyGreenShadows() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val green = Color.parseColor("#10B981")
            val brightGreen = Color.parseColor("#34D399")
            cardStatFocus.outlineSpotShadowColor = green
            cardStatFocus.outlineAmbientShadowColor = green
            cardStatBlocked.outlineSpotShadowColor = green
            cardStatBlocked.outlineAmbientShadowColor = green
            cardTimerMain.outlineSpotShadowColor = brightGreen
            cardTimerMain.outlineAmbientShadowColor = green
            cardOptions.outlineSpotShadowColor = green
            cardHamburgerMenu.outlineSpotShadowColor = brightGreen
            btnStartStop.outlineSpotShadowColor = brightGreen
            btnManageApps.outlineSpotShadowColor = green
            btnOpenUsage.outlineSpotShadowColor = green
            btnOpenLogs.outlineSpotShadowColor = green
            btnOpenSchedules.outlineSpotShadowColor = green
            btnOpenWebBlocker.outlineSpotShadowColor = green
        }
    }

    private fun attachPressAnimations() {
        val views: List<View> = listOf(
            btnStartStop, btnManageApps, btnOpenUsage, btnOpenLogs, btnOpenSchedules, btnOpenWebBlocker, btnMenuHamburger,
            btnModeTimer, btnModeStopwatch,
            btnPreset5, btnPreset15, btnPreset25, btnPreset45, btnPreset60,
            btnMinus1, btnPlus5, btnCustomTime, btnToggleLang
        )
        views.forEach { v ->
            v.setOnTouchListener { view, event ->
                when (event.action) {
                    MotionEvent.ACTION_DOWN ->
                        view.animate().scaleX(0.95f).scaleY(0.95f).setDuration(90L).start()
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                        view.animate().scaleX(1f).scaleY(1f).setDuration(140L).start()
                }
                false
            }
        }
    }

    private fun openHamburgerMenu() {
        if (isMenuOpen) return
        isMenuOpen = true

        menuScrim.visibility = View.VISIBLE
        menuScrim.alpha = 0f
        menuScrim.animate().alpha(1f).setDuration(180L).start()

        cardHamburgerMenu.visibility = View.VISIBLE
        cardHamburgerMenu.alpha = 0f
        cardHamburgerMenu.translationY = -UiUtils.dpToPx(this, 16).toFloat()
        cardHamburgerMenu.scaleY = 0.85f
        cardHamburgerMenu.pivotY = 0f
        cardHamburgerMenu.animate()
            .alpha(1f)
            .translationY(0f)
            .scaleY(1f)
            .setDuration(220L)
            .start()

        val items = listOfNotNull(
            findViewById(R.id.menuItemProfile),
            findViewById(R.id.menuItemStudy),
            findViewById(R.id.menuItemTodo),
            menuItemUsage, menuItemRules, menuItemApps, menuItemWeb, menuItemLogs, menuItemSettings
        )
        items.forEachIndexed { idx, item ->
            val targetAlpha = 1f
            item.alpha = 0f
            item.translationY = -UiUtils.dpToPx(this, 16).toFloat()
            item.animate()
                .alpha(targetAlpha)
                .translationY(0f)
                .setStartDelay((idx * 55L) + 40L)
                .setDuration(200L)
                .start()
        }
    }

    private fun closeHamburgerMenu() {
        if (!isMenuOpen) return
        isMenuOpen = false

        menuScrim.animate().alpha(0f).setDuration(160L).withEndAction {
            menuScrim.visibility = View.GONE
        }.start()

        cardHamburgerMenu.animate()
            .alpha(0f)
            .translationY(-UiUtils.dpToPx(this, 12).toFloat())
            .scaleY(0.9f)
            .setDuration(160L)
            .withEndAction {
                cardHamburgerMenu.visibility = View.GONE
            }
            .start()
    }

    private fun openPageWithSlide(cls: Class<*>) {
        if (!AuthApi.isLoggedIn(this) && cls != ProfileActivity::class.java) {
            showForceLoginDialog()
            return
        }
        val intent = Intent(this, cls)
        val opts = ActivityOptions.makeCustomAnimation(
            this,
            R.anim.slide_in_right,
            R.anim.slide_out_left
        )
        startActivity(intent, opts.toBundle())
    }

    private fun updateSwitchRowAppearance(
        row: LinearLayout,
        sw: Switch,
        checked: Boolean,
        animate: Boolean
    ) {
        val bg = (row.background as? GradientDrawable) ?: GradientDrawable().apply {
            cornerRadius = UiUtils.dpToPx(this@MainActivity, 14).toFloat()
        }
        row.background = bg

        val startBg = if (checked) Color.parseColor("#99070D0B") else Color.parseColor("#4D10B981")
        val endBg = if (checked) Color.parseColor("#4D10B981") else Color.parseColor("#99070D0B")
        val startStroke = if (checked) Color.parseColor("#2634D399") else Color.parseColor("#FF34D399")
        val endStroke = if (checked) Color.parseColor("#FF34D399") else Color.parseColor("#2634D399")
        val strokePx = UiUtils.dpToPx(this, if (checked) 2 else 1)

        val startThumb = if (checked) Color.parseColor("#64748B") else Color.parseColor("#34D399")
        val endThumb = if (checked) Color.parseColor("#34D399") else Color.parseColor("#64748B")
        val startTrack = if (checked) Color.parseColor("#1E293B") else Color.parseColor("#059669")
        val endTrack = if (checked) Color.parseColor("#059669") else Color.parseColor("#1E293B")

        if (!animate) {
            bg.setColor(endBg)
            bg.setStroke(strokePx, endStroke)
            sw.thumbTintList = ColorStateList.valueOf(endThumb)
            sw.trackTintList = ColorStateList.valueOf(endTrack)
            return
        }

        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 280L
            val evaluator = ArgbEvaluator()
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                bg.setColor(evaluator.evaluate(f, startBg, endBg) as Int)
                bg.setStroke(strokePx, evaluator.evaluate(f, startStroke, endStroke) as Int)
                sw.thumbTintList = ColorStateList.valueOf(evaluator.evaluate(f, startThumb, endThumb) as Int)
                sw.trackTintList = ColorStateList.valueOf(evaluator.evaluate(f, startTrack, endTrack) as Int)
            }
            start()
        }
    }

    private fun applyKeepAwakeFlag(keepAwake: Boolean) {
        if (keepAwake) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    private fun setupListeners() {
        btnToggleLang.setOnClickListener {
            currentLang = if (currentLang == "en") "fa" else "en"
            FocusStateManager.setLanguage(this, currentLang)
            TransitionManager.beginDelayedTransition(rootMain)
            applyLanguage()
        }

        btnMenuHamburger.setOnClickListener {
            if (isMenuOpen) closeHamburgerMenu() else openHamburgerMenu()
        }
        menuScrim.setOnClickListener { closeHamburgerMenu() }

        menuItemApps.setOnClickListener {
            closeHamburgerMenu()
            openPageWithSlide(AppsPickerActivity::class.java)
        }

        menuItemUsage.setOnClickListener {
            closeHamburgerMenu()
            openPageWithSlide(UsageStatsActivity::class.java)
        }

        menuItemRules.setOnClickListener {
            closeHamburgerMenu()
            openPageWithSlide(RulesActivity::class.java)
        }

        menuItemWeb.setOnClickListener {
            closeHamburgerMenu()
            openPageWithSlide(WebsiteBlockerActivity::class.java)
        }

        menuItemLogs.setOnClickListener {
            closeHamburgerMenu()
            openPageWithSlide(LogsActivity::class.java)
        }

        menuItemSettings.isEnabled = true
        menuItemSettings.alpha = 1f
        menuItemSettings.setOnClickListener {
            closeHamburgerMenu()
            openPageWithSlide(SettingsActivity::class.java)
        }

        btnManageApps.setOnClickListener { openPageWithSlide(AppsPickerActivity::class.java) }
        btnOpenUsage.setOnClickListener { openPageWithSlide(UsageStatsActivity::class.java) }
        btnOpenLogs.setOnClickListener { openPageWithSlide(LogsActivity::class.java) }
        btnOpenSchedules.setOnClickListener { openPageWithSlide(RulesActivity::class.java) }
        btnOpenWebBlocker.setOnClickListener { openPageWithSlide(WebsiteBlockerActivity::class.java) }

        btnPermAccessibility.setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        btnPermOverlay.setOnClickListener {
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
            )
        }

        btnPermNotification.setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 101)
            }
        }

        btnModeTimer.setOnClickListener {
            if (!FocusStateManager.isRunning(this) && selectedMode != FocusMode.TIMER) {
                selectedMode = FocusMode.TIMER
                TransitionManager.beginDelayedTransition(cardTimerMain)
                refreshModeTabs()
                animateClockPulse()
                updateClockAndState()
            }
        }

        btnModeStopwatch.setOnClickListener {
            if (!FocusStateManager.isRunning(this) && selectedMode != FocusMode.STOPWATCH) {
                selectedMode = FocusMode.STOPWATCH
                TransitionManager.beginDelayedTransition(cardTimerMain)
                refreshModeTabs()
                animateClockPulse()
                updateClockAndState()
            }
        }

        btnPreset5.setOnClickListener { setMinutes(5) }
        btnPreset15.setOnClickListener { setMinutes(15) }
        btnPreset25.setOnClickListener { setMinutes(25) }
        btnPreset45.setOnClickListener { setMinutes(45) }
        btnPreset60.setOnClickListener { setMinutes(60) }
        btnMinus1.setOnClickListener { if (timerMinutes > 1) setMinutes(timerMinutes - 1) }
        btnPlus5.setOnClickListener { setMinutes(timerMinutes + 5) }
        btnCustomTime.setOnClickListener { showCustomMinutesDialog() }

        swPornBlocker.setOnCheckedChangeListener { _, isChecked ->
            if (suppressSwitchEvents) return@setOnCheckedChangeListener
            val strings = AppStrings.get(currentLang)
            if (isChecked && !FocusStateManager.isAccessibilityEnabled(this)) {
                Toast.makeText(this, strings.toastNeedAccessibility, Toast.LENGTH_SHORT).show()
                swPornBlocker.isChecked = false
                return@setOnCheckedChangeListener
            }
            FocusStateManager.setPornBlockerEnabled(this, isChecked)
            updateSwitchRowAppearance(rowPornBlocker, swPornBlocker, isChecked, animate = true)
        }

        swStrictMode.setOnCheckedChangeListener { _, isChecked ->
            if (suppressSwitchEvents) return@setOnCheckedChangeListener
            if (!FocusStateManager.isRunning(this)) {
                FocusStateManager.setStrictModeEnabled(this, isChecked)
                updateSwitchRowAppearance(rowStrictMode, swStrictMode, isChecked, animate = true)
            } else {
                swStrictMode.isChecked = FocusStateManager.isStrictModeEnabled(this)
            }
        }

        swKeepAwake.setOnCheckedChangeListener { _, isChecked ->
            if (suppressSwitchEvents) return@setOnCheckedChangeListener
            FocusStateManager.setKeepAwakeEnabled(this, isChecked)
            applyKeepAwakeFlag(isChecked)
            updateSwitchRowAppearance(rowKeepAwake, swKeepAwake, isChecked, animate = true)
        }

        btnStartStop.setOnClickListener {
            if (!AuthApi.isLoggedIn(this)) {
                showForceLoginDialog()
                return@setOnClickListener
            }
            val strings = AppStrings.get(currentLang)
            val running = FocusStateManager.isRunning(this)
            if (running) {
                if (FocusStateManager.isStopBlockedByStrict(this)) {
                    Toast.makeText(this, strings.toastStrictLocked, Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                FocusStateManager.stopSession(this)
                StudyManager.finalizeActiveSession(this)
                try { WidgetActions.refreshAll(this) } catch (_: Exception) {}
                val stopIntent = Intent(this, FocusTimerService::class.java).apply {
                    action = FocusTimerService.ACTION_STOP
                }
                startService(stopIntent)
                refreshStudyDashboard()
        refreshTodoDashboard()
                updateClockAndState()
            } else {
                if (!FocusStateManager.isAccessibilityEnabled(this)) {
                    Toast.makeText(this, strings.toastNeedAccessibility, Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                if (FocusStateManager.getBlockedPackages(this).isEmpty()) {
                    Toast.makeText(this, strings.toastSelectApp, Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val strict = swStrictMode.isChecked
                if (selectedMode == FocusMode.TIMER) {
                    FocusStateManager.startTimer(this, timerMinutes, strict)
                } else {
                    FocusStateManager.startStopwatch(this, strict)
                }
                StudyManager.beginActiveSessionIfIdle(this)
                FocusTimerService.startForSession(this)
                try { WidgetActions.refreshAll(this) } catch (_: Exception) {}
            }
            TransitionManager.beginDelayedTransition(cardTimerMain)
            refreshStudyDashboard()
        refreshTodoDashboard()
            updateClockAndState()
            updateStats()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (isMenuOpen) {
            closeHamburgerMenu()
        } else {
            @Suppress("DEPRECATION")
            super.onBackPressed()
        }
    }

    private fun animateClockPulse() {
        tvClock.scaleX = 0.88f
        tvClock.scaleY = 0.88f
        tvClock.alpha = 0.5f
        tvClock.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(220L).start()
    }

    private fun showCustomMinutesDialog() {
        if (FocusStateManager.isRunning(this)) return
        val strings = AppStrings.get(currentLang)
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            hint = strings.customDialogHint
            setText(timerMinutes.toString())
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
        }
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(strings.customDialogTitle)
            .setView(input)
            .setPositiveButton(strings.ok) { _, _ ->
                val value = input.text.toString().toIntOrNull()
                if (value != null && value in 1..720) {
                    setMinutes(value)
                }
            }
            .setNegativeButton(strings.cancel, null)
            .show()
    }

    private fun applyLanguage() {
        renderOnlineBadge()
        refreshBentoDashboard()
        refreshStudyDashboard()
        refreshTodoDashboard()
        refreshPermissionBanner(force = true)
        val strings = AppStrings.get(currentLang)
        window.decorView.layoutDirection =
            if (strings.isRtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR

        btnToggleLang.text = strings.langButtonLabel
        tvAppSubtitle.text = strings.appSubtitle
        tvMenuApps.text = strings.menuManageApps
        tvMenuUsage.text = strings.menuUsageStats
        tvMenuRules.text = strings.menuRules
        tvMenuWeb.text = strings.menuWebBlocker
        tvMenuLogs.text = strings.menuLogs
        tvMenuSettings.text = strings.menuSettings
        findViewById<android.widget.TextView?>(R.id.tvMenuProfile)?.text = if (currentLang == "fa") "پروفایل" else "Profile"
        findViewById<android.widget.TextView?>(R.id.tvMenuStudy)?.text = if (currentLang == "fa") "حالت مطالعه" else "Study Mode"
        findViewById<android.widget.TextView?>(R.id.tvMenuTodo)?.text = if (currentLang == "fa") "لیست کارها" else "To-Do List"

        tvPermHeader.text = strings.permHeader
        btnPermAccessibility.text = strings.permAccessibility
        btnPermOverlay.text = strings.permOverlay
        btnPermNotification.text = strings.permNotification
        tvStatMinutesLabel.text = strings.statMinutesLabel
        tvStatBlockedLabel.text = strings.statBlockedLabel
        btnModeTimer.text = strings.modeTimer
        btnModeStopwatch.text = strings.modeStopwatch

        val u = strings.minuteUnit
        btnPreset5.text = "5$u"
        btnPreset15.text = "15$u"
        btnPreset25.text = "25$u"
        btnPreset45.text = "45$u"
        btnPreset60.text = "60$u"
        btnMinus1.text = strings.minus1
        btnPlus5.text = strings.plus5
        btnCustomTime.text = strings.customTime

        tvPornTitle.text = strings.pornTitle
        tvPornDesc.text = strings.pornDesc
        tvStrictTitle.text = strings.strictTitle
        tvStrictDesc.text = strings.strictDesc
        tvKeepAwakeTitle.text = strings.keepAwakeTitle
        tvKeepAwakeDesc.text = strings.keepAwakeDesc

        updateManageAppsButton()
        refreshModeTabs()
        updateStats()
        updateClockAndState()
    }

    private fun setMinutes(mins: Int) {
        timerMinutes = mins
        animateClockPulse()
        updateClockAndState()
    }

    private fun refreshModeTabs() {
        if (selectedMode == FocusMode.TIMER) {
            btnModeTimer.setBackgroundResource(R.drawable.bg_btn_emerald)
            btnModeTimer.setTextColor(Color.parseColor("#022C22"))
            btnModeStopwatch.setBackgroundColor(Color.TRANSPARENT)
            btnModeStopwatch.setTextColor(Color.parseColor("#94A3B8"))
        } else {
            btnModeStopwatch.setBackgroundResource(R.drawable.bg_btn_emerald)
            btnModeStopwatch.setTextColor(Color.parseColor("#022C22"))
            btnModeTimer.setBackgroundColor(Color.TRANSPARENT)
            btnModeTimer.setTextColor(Color.parseColor("#94A3B8"))
        }
    }

    private fun updateManageAppsButton() {
        val strings = AppStrings.get(currentLang)
        val count = FocusStateManager.getBlockedPackages(this).size

        val schedCount = FocusStateManager.getSchedules(this).count { it.enabled }
        val limitCount = FocusStateManager.getUsageLimits(this).count { it.enabled }

        val webCount = FocusStateManager.getBlockedWebsites(this).size

    }

    private fun updateClockAndState() {
        val strings = AppStrings.get(currentLang)
        val running = FocusStateManager.isRunning(this)
        val activeMode = FocusStateManager.getMode(this)
        if (!running && StudyManager.hasPendingActiveSession(this)) StudyManager.finalizeActiveSession(this)
        val bindKey = "${StudyManager.isStudyModeEnabled(this)}|${StudyManager.getSelectedSubjectId(this)}|$running|${StudyManager.isBreakActive(this)}|${StudyManager.getSubjects(this).size}|$currentLang"
        if (bindKey != lastStudyBindKey) {
            lastStudyBindKey = bindKey
            StudyUiHelper.bindDashboardSelector(
                this,
                findViewById(R.id.studySubjectSelectorCard),
                findViewById(R.id.studySelectorChips),
                findViewById(R.id.tvStudySelectorHint)
            )
        }

        btnModeTimer.isEnabled = !running
        btnModeStopwatch.isEnabled = !running
        swStrictMode.isEnabled = !running

        if (running) {
            if (selectedMode != activeMode) {
                selectedMode = activeMode
                refreshModeTabs()
            }
            val millis = if (activeMode == FocusMode.TIMER) {
                FocusStateManager.getRemainingMillis(this)
            } else {
                FocusStateManager.getElapsedMillis(this)
            }
            val studyOn = StudyManager.isStudyModeEnabled(this)
            val onBreak = studyOn && StudyManager.isBreakActive(this)

            tvClock.text = FocusStateManager.formatMillis(millis)
            tvClock.setTextColor(Color.parseColor(if (onBreak) "#CBD5E1" else "#34D399"))
            tvRingStatus.text = if (onBreak) {
                if (currentLang == "fa") "● در حال استراحت (برنامه‌ها قفل)" else "● On Break (Apps Locked)"
            } else {
                strings.statusActive
            }
            tvRingStatus.setTextColor(Color.parseColor(if (onBreak) "#94A3B8" else "#34D399"))
            focusRingView.isActive = true
            focusRingView.isStopwatchMode = (activeMode == FocusMode.STOPWATCH)
            if (activeMode == FocusMode.STOPWATCH) {
                focusRingView.stopwatchStartMillis =
                    System.currentTimeMillis() - FocusStateManager.getElapsedMillis(this)
            }
            focusRingView.progress = FocusStateManager.getTimerProgress(this)

            layoutTimerControls.visibility = View.GONE
            btnBreak?.apply {
                visibility = if (studyOn) View.VISIBLE else View.GONE
                setBackgroundResource(if (onBreak) R.drawable.bg_btn_break_active else R.drawable.bg_btn_break)
                setTextColor(Color.parseColor(if (onBreak) "#FFFFFF" else "#F1F5F9"))
                text = if (onBreak) {
                    if (currentLang == "fa") "پایان استراحت (Break)" else "End Break"
                } else {
                    "Break"
                }
            }

            if (FocusStateManager.isStopBlockedByStrict(this)) {
                btnStartStop.setBackgroundResource(R.drawable.bg_btn_locked)
                btnStartStop.setTextColor(Color.parseColor("#94A3B8"))
                btnStartStop.text = strings.btnStopLocked
            } else {
                btnStartStop.setBackgroundResource(R.drawable.bg_btn_danger)
                btnStartStop.setTextColor(Color.WHITE)
                btnStartStop.text = strings.btnStop
            }
        } else {
            btnBreak?.visibility = View.GONE
            tvClock.text = if (selectedMode == FocusMode.TIMER) {
                FocusStateManager.formatMillis(timerMinutes * 60_000L)
            } else {
                "00:00"
            }
            tvClock.setTextColor(Color.parseColor("#ECFDF5"))
            tvRingStatus.text = strings.statusReady
            tvRingStatus.setTextColor(Color.parseColor("#6EE7B7"))
            focusRingView.isActive = false
            focusRingView.isStopwatchMode = false
            focusRingView.progress = 1f

            layoutTimerControls.visibility = if (selectedMode == FocusMode.TIMER) View.VISIBLE else View.GONE
            btnStartStop.setBackgroundResource(R.drawable.bg_btn_emerald)
            btnStartStop.setTextColor(Color.parseColor("#022C22"))
            btnStartStop.text = strings.btnStart
        }
    }

    private fun updateStats() {
        val totalSec = FocusStateManager.getTodayFocusSeconds(this)
        tvStatMinutesValue.text = FocusStateManager.formatSecondsHMS(totalSec)
        tvStatBlockedValue.text = FocusStateManager.getTodayBlockedAttempts(this).toString()
    }

    private fun updatePermissionsBanner() {
        val accOk = FocusStateManager.isAccessibilityEnabled(this)
        val overlayOk = FocusStateManager.canDrawOverlays(this)
        val notifOk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else true

        btnPermAccessibility.visibility = if (accOk) View.GONE else View.VISIBLE
        btnPermOverlay.visibility = if (overlayOk) View.GONE else View.VISIBLE
        btnPermNotification.visibility = if (notifOk) View.GONE else View.VISIBLE
        layoutPermissions.visibility = if (accOk && overlayOk && notifOk) View.GONE else View.VISIBLE
    }

    override fun onResume() {
        super.onResume()
        CloudSyncManager.addListener(this)
        if (AuthApi.isBanned(this)) {
            dismissForceLoginDialog()
            AuthApi.openBlockedScreen(this)
            finish()
            return
        }
        val savedLang = FocusStateManager.getLanguage(this)
        if (savedLang != currentLang) {
            currentLang = savedLang
            applyLanguage()
        }
        if (!AuthApi.isLoggedIn(this)) {
            showForceLoginDialog()
        } else {
            dismissForceLoginDialog()
            syncSwitchesFromPrefs()
            CloudSyncManager.maybeSyncOnResume(applicationContext)
        }
        refreshPermissionBanner(force = true)
        permHandler.removeCallbacks(permPollRunnable)
        permHandler.postDelayed(permPollRunnable, 1800L)
        try { WidgetActions.refreshAll(this) } catch (_: Exception) {}
        updatePermissionsBanner()
        updateManageAppsButton()
        if (FocusStateManager.isRunning(this)) FocusTimerService.syncVisibility(this)
        updateStats()
        updateClockAndState()
        refreshStudyDashboard()
        refreshTodoDashboard()
        refreshBentoDashboard()
        handler.post(ticker)
        startPresenceMonitor()
    }

    override fun onPause() {
        CloudSyncManager.removeListener(this)
        stopPresenceMonitor()
        handler.removeCallbacks(ticker)
        permHandler.removeCallbacks(permPollRunnable)
        super.onPause()
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) AuthApi.leavePresence(applicationContext)
    }

    private fun startPresenceMonitor() {
        refreshOnlineStatus()
        presenceHandler.removeCallbacks(presencePoll)
        presenceHandler.postDelayed(presencePoll, 25_000L)
        if (netCallback == null) {
            try {
                val cm = getSystemService(CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
                val cb = object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        runOnUiThread { if (!isFinishing && !isDestroyed) refreshOnlineStatus() }
                    }
                    override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                        val ok = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                        runOnUiThread {
                            if (!isFinishing && !isDestroyed) {
                                if (ok) refreshOnlineStatus() else { lastOnlineCount = -1; renderOnlineBadge() }
                            }
                        }
                    }
                    override fun onLost(network: Network) {
                        runOnUiThread {
                            if (!isFinishing && !isDestroyed) { lastOnlineCount = -1; renderOnlineBadge() }
                        }
                    }
                }
                cm.registerDefaultNetworkCallback(cb)
                netCallback = cb
            } catch (_: Exception) {}
        }
    }

    private fun stopPresenceMonitor() {
        presenceHandler.removeCallbacks(presencePoll)
        netCallback?.let {
            try { (getSystemService(CONNECTIVITY_SERVICE) as? ConnectivityManager)?.unregisterNetworkCallback(it) } catch (_: Exception) {}
        }
        netCallback = null
    }

    private fun refreshOnlineStatus() {
        if (!AuthApi.hasValidatedInternet(this)) {
            lastOnlineCount = -1
            renderOnlineBadge()
            return
        }
        AuthApi.pingPresence(this) { r ->
            if (r.banned) {
                AuthApi.openBlockedScreen(this)
                finish()
                return@pingPresence
            }
            lastOnlineCount = if (r.ok && r.onlineCount >= 0) r.onlineCount else -1
            renderOnlineBadge()
        }
    }

    private fun renderOnlineBadge() {
        val box = findViewById<View?>(R.id.badgeOnlineStatus) ?: return
        val dot = findViewById<View?>(R.id.dotOnlineStatus)
        val tv = findViewById<TextView?>(R.id.tvOnlineStatus)
        if (lastOnlineCount >= 0) {
            box.setBackgroundResource(R.drawable.bg_pill_badge)
            dot?.setBackgroundResource(R.drawable.bg_dot_online)
            tv?.setTextColor(Color.parseColor("#A7F3D0"))
            tv?.text = if (currentLang == "fa") "${lastOnlineCount} آنلاین" else "${lastOnlineCount} online"
        } else {
            box.setBackgroundResource(R.drawable.bg_status_pill_offline)
            dot?.setBackgroundResource(R.drawable.bg_dot_offline)
            tv?.setTextColor(Color.parseColor("#94A3B8"))
            tv?.text = "Offline"
        }
    }

    override fun onDestroy() {
        dismissForceLoginDialog()
        StudyUiHelper.dismissPopup()
        super.onDestroy()
    }

    private var lastPermSignature: String = ""
    private val permHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val permPollRunnable = object : Runnable {
        override fun run() {
            refreshPermissionBanner(force = false)
            if (!StudyManager.isFocusRunning(this@MainActivity) && StudyManager.hasPendingActiveSession(this@MainActivity)) refreshStudyDashboard()
            permHandler.postDelayed(this, 1800L)
        }
    }

    private fun refreshPermissionBanner(force: Boolean = false) {
        findViewById<android.view.View?>(R.id.layoutPermissions)?.visibility = android.view.View.GONE
        val banner = findViewById<android.widget.LinearLayout?>(R.id.permissionWarningCard) ?: return
        val sig = PermissionHealthHelper.getSignature(this)
        if (force || sig != lastPermSignature) {
            lastPermSignature = sig
            PermissionHealthHelper.renderBanner(this, banner, FocusStateManager.getLanguage(this) == "fa")
        }
    }

    private fun setupBentoDashboard() {
        val ids = intArrayOf(R.id.btnManageApps, R.id.btnOpenWebBlocker, R.id.btnOpenUsage, R.id.btnOpenLogs)
        for (id in ids) {
            val v = findViewById<android.view.View?>(id) ?: continue
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                v.outlineSpotShadowColor = android.graphics.Color.parseColor("#6610B981")
                v.outlineAmbientShadowColor = android.graphics.Color.parseColor("#3310B981")
            }
            v.setOnTouchListener { view, ev ->
                when (ev.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> view.animate().scaleX(0.96f).scaleY(0.96f).setDuration(80).start()
                    android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL ->
                        view.animate().scaleX(1f).scaleY(1f).setDuration(140).setInterpolator(android.view.animation.OvershootInterpolator(1.2f)).start()
                }
                false
            }
        }
        refreshBentoDashboard()
        refreshPermissionBanner(force = true)
    }

    private fun refreshBentoDashboard() {
        val fa = FocusStateManager.getLanguage(this) == "fa"
        val apps = FocusStateManager.getBlockedPackages(this).size
        val webs = FocusStateManager.getBlockedWebsites(this).size
        val logs = FocusStateManager.getBlockLogs(this).size

        findViewById<android.widget.TextView?>(R.id.tvDashAppsTitle)?.text = if (fa) "برنامه‌های مسدود" else "Blocked Apps"
        findViewById<android.widget.TextView?>(R.id.tvDashAppsSub)?.text = if (fa) "$apps برنامه انتخاب شده" else "$apps selected"

        findViewById<android.widget.TextView?>(R.id.tvDashWebTitle)?.text = if (fa) "سایت‌های مسدود" else "Blocked Websites"
        findViewById<android.widget.TextView?>(R.id.tvDashWebSub)?.text = if (fa) "$webs دامنه فعال" else "$webs domains"

        findViewById<android.widget.TextView?>(R.id.tvDashUsageTitle)?.text = if (fa) "آمار مصرف صفحه" else "Screen Time"
        findViewById<android.widget.TextView?>(R.id.tvDashUsageSub)?.text = if (fa) "نمودار و سقف مصرف" else "Charts & daily limits"

        findViewById<android.widget.TextView?>(R.id.tvDashLogsTitle)?.text = if (fa) "گزارش مسدودسازی" else "Block Logs"
        findViewById<android.widget.TextView?>(R.id.tvDashLogsSub)?.text = if (fa) "$logs رویداد ثبت شده" else "$logs recorded events"
    }


    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) refreshPermissionBanner(force = true)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refreshPermissionBanner(force = true)
    }

    private fun setupStudyDashboard() {
        findViewById<android.view.View?>(R.id.btnOpenStudy)?.apply {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                outlineSpotShadowColor = android.graphics.Color.parseColor("#6610B981")
                outlineAmbientShadowColor = android.graphics.Color.parseColor("#3310B981")
            }
            setOnClickListener {
                if (!AuthApi.isLoggedIn(this@MainActivity)) {
                    showForceLoginDialog()
                    return@setOnClickListener
                }
                startActivity(android.content.Intent(this@MainActivity, StudyActivity::class.java))
                overridePendingTransition(R.anim.slide_in_right, R.anim.slide_out_left)
            }
        }
        findViewById<android.view.View?>(R.id.menuItemStudy)?.setOnClickListener {
            closeHamburgerMenu()
            openPageWithSlide(StudyActivity::class.java)
        }
        findViewById<android.view.View?>(R.id.menuItemProfile)?.setOnClickListener {
            closeHamburgerMenu()
            openPageWithSlide(ProfileActivity::class.java)
        }
        refreshStudyDashboard()
    }

    private fun refreshStudyDashboard() {
        lastStudyBindKey = null
        val fa = StudyManager.isPersian(this)
        val enabled = StudyManager.isStudyModeEnabled(this)
        val todayMs = StudyManager.getTodayStudyMillis(this)
        findViewById<android.widget.TextView?>(R.id.tvDashStudyTitle)?.text = if (fa) "حالت مطالعه (Study)" else "Study Mode"
        findViewById<android.widget.TextView?>(R.id.tvDashStudySub)?.text = if (todayMs > 0L) (if (fa) "مطالعه امروز: " else "Today: ") + StudyManager.formatDuration(todayMs, fa) else (if (fa) "مدیریت درس‌ها، نمودار و تایم‌لاین" else "Subjects, charts & daily timeline")
        findViewById<android.widget.TextView?>(R.id.tvDashStudyBadge)?.apply {
            text = if (enabled) (if (fa) "فعال" else "ON") else (if (fa) "خاموش" else "OFF")
            setTextColor(android.graphics.Color.parseColor(if (enabled) "#34D399" else "#94A3B8"))
        }
        findViewById<android.widget.TextView?>(R.id.tvMenuStudy)?.text = if (fa) "حالت مطالعه" else "Study Mode"
        findViewById<android.widget.TextView?>(R.id.tvMenuProfile)?.text = if (fa) "پروفایل" else "Profile"
        if (!StudyManager.isFocusRunning(this) && StudyManager.hasPendingActiveSession(this)) StudyManager.finalizeActiveSession(this)
        StudyUiHelper.bindDashboardSelector(this, findViewById(R.id.studySubjectSelectorCard), findViewById(R.id.studySelectorChips), findViewById(R.id.tvStudySelectorHint))
    }


    private fun setupTodoDashboard() {
        findViewById<android.view.View?>(R.id.btnOpenTodo)?.apply {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                outlineSpotShadowColor = android.graphics.Color.parseColor("#6610B981")
                outlineAmbientShadowColor = android.graphics.Color.parseColor("#3310B981")
            }
            setOnClickListener {
                if (!AuthApi.isLoggedIn(this@MainActivity)) {
                    showForceLoginDialog()
                    return@setOnClickListener
                }
                startActivity(android.content.Intent(this@MainActivity, TodoActivity::class.java))
                @Suppress("DEPRECATION")
                overridePendingTransition(R.anim.slide_in_right, R.anim.slide_out_left)
            }
        }
        findViewById<android.view.View?>(R.id.menuItemTodo)?.setOnClickListener {
            closeHamburgerMenu()
            openPageWithSlide(TodoActivity::class.java)
        }
        refreshTodoDashboard()
    }

    private fun refreshTodoDashboard() {
        val fa = FocusStateManager.getLanguage(this) == "fa"
        val pending = TodoManager.getPendingCount(this)
        val done = TodoManager.getCompletedCount(this)
        val foldersCount = TodoManager.getFolders(this).size
        findViewById<android.widget.TextView?>(R.id.tvDashTodoTitle)?.text = if (fa) "لیست کارها (To-Do)" else "To-Do List"
        findViewById<android.widget.TextView?>(R.id.tvDashTodoSub)?.text = if (pending + done > 0) {
            if (fa) "$pending کار فعال • $done انجام‌شده • $foldersCount پوشه" else "$pending active • $done done • $foldersCount folders"
        } else {
            if (fa) "مدیریت کارها، پوشه‌ها و چک‌لیست" else "Tasks, folders & checklists"
        }
        findViewById<android.widget.TextView?>(R.id.tvDashTodoBadge)?.apply {
            text = if (pending > 0) (if (fa) "$pending فعال" else "$pending") else (if (fa) "خالی" else "0")
            setTextColor(android.graphics.Color.parseColor(if (pending > 0) "#34D399" else "#94A3B8"))
        }
        findViewById<android.widget.TextView?>(R.id.tvMenuTodo)?.text = if (fa) "لیست کارها" else "To-Do List"
    }

    private fun syncSwitchesFromPrefs() {
        suppressSwitchEvents = true
        try {
            val porn = FocusStateManager.isPornBlockerEnabled(this)
            val strict = FocusStateManager.isStrictModeEnabled(this)
            val awake = FocusStateManager.isKeepAwakeEnabled(this)
            if (swPornBlocker.isChecked != porn) swPornBlocker.isChecked = porn
            if (swStrictMode.isChecked != strict) swStrictMode.isChecked = strict
            if (swKeepAwake.isChecked != awake) swKeepAwake.isChecked = awake
            applyKeepAwakeFlag(awake)
            updateSwitchRowAppearance(rowPornBlocker, swPornBlocker, porn, animate = false)
            updateSwitchRowAppearance(rowStrictMode, swStrictMode, strict, animate = false)
            updateSwitchRowAppearance(rowKeepAwake, swKeepAwake, awake, animate = false)
        } finally {
            suppressSwitchEvents = false
        }
    }

    override fun onCloudDataUpdated() {
        if (isFinishing || isDestroyed) return
        val savedLang = FocusStateManager.getLanguage(this)
        if (savedLang != currentLang) {
            currentLang = savedLang
            applyLanguage()
        } else {
            updateStats()
            updateClockAndState()
            refreshStudyDashboard()
            refreshTodoDashboard()
            refreshBentoDashboard()
        }
        syncSwitchesFromPrefs()
        try { WidgetActions.refreshAll(this) } catch (_: Exception) {}
    }

    private fun showForceLoginDialog() {
        if (isFinishing || isDestroyed) return
        if (forceLoginDialog?.isShowing == true) return
        val fa = (FocusStateManager.getLanguage(this) == "fa")
        val dp = { v: Int -> UiUtils.dpToPx(this, v) }
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setCancelable(false)
        dialog.setCanceledOnTouchOutside(false)
        dialog.setOnKeyListener { _, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                moveTaskToBack(true)
                true
            } else keyCode == KeyEvent.KEYCODE_BACK
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_glass_dialog)
            setPadding(dp(22), dp(22), dp(22), dp(22))
            layoutDirection = if (fa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        }

        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val badge = FrameLayout(this).apply {
            setBackgroundResource(R.drawable.bg_avatar_ring)
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
            val ic = ImageView(this@MainActivity).apply {
                setImageResource(R.drawable.ic_lock)
                setColorFilter(Color.parseColor("#34D399"), PorterDuff.Mode.SRC_IN)
                layoutParams = FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER)
            }
            addView(ic)
        }
        val spacer = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        }
        val langBtn = TextView(this).apply {
            text = if (fa) "EN" else "FA"
            textSize = 11.5f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.parseColor("#A7F3D0"))
            setBackgroundResource(R.drawable.bg_pill_badge)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            setOnClickListener {
                val nextLang = if (fa) "en" else "fa"
                FocusStateManager.setLanguage(this@MainActivity, nextLang)
                currentLang = nextLang
                applyLanguage()
                dismissForceLoginDialog()
                showForceLoginDialog()
            }
        }
        topRow.addView(badge)
        topRow.addView(spacer)
        topRow.addView(langBtn)
        root.addView(topRow)

        val tvTitle = TextView(this).apply {
            text = if (fa) "ورود به حساب کاربری الزامی است" else "Account Required"
            textSize = 19f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.parseColor("#ECFDF5"))
            setPadding(0, dp(16), 0, dp(6))
        }
        root.addView(tvTitle)

        val tvDesc = TextView(this).apply {
            text = if (fa) {
                "برای استفاده از NyFocusLock ابتدا باید وارد حساب کاربری شوید یا اکانت بسازید. تمام تایم‌های فوکوس، مطالعه و تسک‌ها روی سرور ذخیره می‌شوند."
            } else {
                "Please sign in or create an account to use NyFocusLock. Your focus time, study stats, and tasks are synced safely with your account."
            }
            textSize = 13.5f
            setLineSpacing(dp(3).toFloat(), 1f)
            setTextColor(Color.parseColor("#CBD5E1"))
        }
        root.addView(tvDesc)

        val noteBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_glass_inner)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(14) }
        }
        val tvNote = TextView(this).apply {
            text = if (fa) {
                "• اگر قبلاً روی این گوشی آمار داشتید، بعد از ورود خودکار با حسابتان ادغام می‌شود.\n• بدون اینترنت نیز داده‌ها موقتاً ذخیره و پس از اتصال ارسال می‌شوند."
            } else {
                "• Existing local stats on this phone merge automatically once signed in.\n• Offline changes queue locally and sync automatically when online."
            }
            textSize = 12f
            setLineSpacing(dp(2).toFloat(), 1f)
            setTextColor(Color.parseColor("#94A3B8"))
        }
        noteBox.addView(tvNote)
        root.addView(noteBox)

        val ctaBtn = Button(this).apply {
            text = if (fa) "ورود / ساخت حساب کاربری" else "Sign In / Create Account"
            isAllCaps = false
            textSize = 14.5f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.parseColor("#022C22"))
            setBackgroundResource(R.drawable.bg_btn_emerald)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(50)).apply {
                topMargin = dp(18)
            }
            setOnClickListener {
                dismissForceLoginDialog()
                openPageWithSlide(ProfileActivity::class.java)
            }
        }
        root.addView(ctaBtn)

        dialog.setContentView(root)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            val w = (resources.displayMetrics.widthPixels * 0.90f).toInt().coerceAtMost(dp(420))
            setLayout(w, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        forceLoginDialog = dialog
        dialog.show()
    }

    private fun dismissForceLoginDialog() {
        try { forceLoginDialog?.dismiss() } catch (_: Exception) {}
        forceLoginDialog = null
    }
}
