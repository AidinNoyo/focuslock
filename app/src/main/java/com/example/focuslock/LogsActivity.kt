package com.example.focuslock

import android.app.Activity
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.transition.TransitionManager
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

class LogsActivity : Activity() {

    private lateinit var rootLogs: LinearLayout
    private lateinit var tvLogsTitle: TextView
    private lateinit var btnClearLogs: Button
    private lateinit var tvSwipeHint: TextView
    private lateinit var tvEmptyLogs: TextView
    private lateinit var logsContainer: LinearLayout

    private var currentLang = "en"
    private val timeFormat = SimpleDateFormat("HH:mm:ss  •  yyyy/MM/dd", Locale.US)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(
                OVERRIDE_TRANSITION_CLOSE,
                R.anim.slide_in_left,
                R.anim.slide_out_right
            )
        }
        setContentView(R.layout.activity_logs)

        rootLogs = findViewById(R.id.rootLogs)
        UiUtils.applySystemBarInsets(rootLogs)

        tvLogsTitle = findViewById(R.id.tvLogsTitle)
        btnClearLogs = findViewById(R.id.btnClearLogs)
        tvSwipeHint = findViewById(R.id.tvSwipeHint)
        tvEmptyLogs = findViewById(R.id.tvEmptyLogs)
        logsContainer = findViewById(R.id.logsContainer)

        currentLang = FocusStateManager.getLanguage(this)
        val strings = AppStrings.get(currentLang)
        window.decorView.layoutDirection =
            if (strings.isRtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR

        tvLogsTitle.text = strings.logsTitle
        btnClearLogs.text = strings.clearLogs
        tvSwipeHint.text = strings.logsSwipeHint
        tvEmptyLogs.text = strings.logsEmpty

        btnClearLogs.setOnClickListener {
            TransitionManager.beginDelayedTransition(logsContainer)
            FocusStateManager.clearBlockLogs(this)
            renderLogs()
        }

        renderLogs()
    }

    override fun finish() {
        super.finish()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            @Suppress("DEPRECATION")
            overridePendingTransition(R.anim.slide_in_left, R.anim.slide_out_right)
        }
    }

    private fun renderLogs() {
        val strings = AppStrings.get(currentLang)
        val logs = FocusStateManager.getBlockLogs(this)
        logsContainer.removeAllViews()

        if (logs.isEmpty()) {
            tvEmptyLogs.visibility = View.VISIBLE
            btnClearLogs.alpha = 0.4f
            btnClearLogs.isEnabled = false
            return
        }

        tvEmptyLogs.visibility = View.GONE
        btnClearLogs.alpha = 1f
        btnClearLogs.isEnabled = true

        val inflater = LayoutInflater.from(this)
        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop

        logs.forEach { log ->
            val card = inflater.inflate(R.layout.item_log, logsContainer, false)
            val tvTitle = card.findViewById<TextView>(R.id.tvLogTitle)
            val tvTime = card.findViewById<TextView>(R.id.tvLogTime)
            val tvReason = card.findViewById<TextView>(R.id.tvLogReason)
            val tvPkg = card.findViewById<TextView>(R.id.tvLogPkg)

            tvTitle.text = log.title
            tvTime.text = timeFormat.format(Date(log.timestamp))
            tvReason.text = when (log.reasonCode) {
                "ADULT_CONTENT" -> strings.reasonAdultContent
                "STRICT_SETTINGS" -> strings.reasonStrictSettings
                "APP_STOPWATCH" -> strings.reasonAppStopwatch
                "SCHEDULE_BLOCK" -> strings.reasonSchedule
                "DAILY_LIMIT" -> strings.reasonDailyLimit
                "WEBSITE_BLOCK" -> strings.reasonWebsite
                else -> strings.reasonAppTimer
            }
            tvPkg.text = log.packageName

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                card.outlineSpotShadowColor = Color.parseColor(
                    if (log.reasonCode == "ADULT_CONTENT") "#EF4444" else "#10B981"
                )
            }

            attachSwipeToDismiss(card, log.id, touchSlop)
            logsContainer.addView(card)
        }
    }

    private fun attachSwipeToDismiss(card: View, logId: Long, touchSlop: Int) {
        var downX = 0f
        var downY = 0f
        var swiping = false

        card.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    swiping = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    if (!swiping && abs(dx) > touchSlop && abs(dx) > abs(dy)) {
                        swiping = true
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                    }
                    if (swiping) {
                        v.translationX = dx
                        v.alpha = (1f - (abs(dx) / (v.width.coerceAtLeast(1) * 0.85f))).coerceIn(0.15f, 1f)
                        true
                    } else {
                        false
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (swiping) {
                        v.parent?.requestDisallowInterceptTouchEvent(false)
                        val dx = event.rawX - downX
                        val threshold = v.width * 0.30f
                        if (abs(dx) > threshold) {
                            val targetX = if (dx > 0) v.width.toFloat() else -v.width.toFloat()
                            v.animate()
                                .translationX(targetX)
                                .alpha(0f)
                                .setDuration(190L)
                                .withEndAction {
                                    FocusStateManager.removeBlockLog(this, logId)
                                    TransitionManager.beginDelayedTransition(logsContainer)
                                    logsContainer.removeView(v)
                                    if (logsContainer.childCount == 0) {
                                        tvEmptyLogs.visibility = View.VISIBLE
                                        btnClearLogs.alpha = 0.4f
                                        btnClearLogs.isEnabled = false
                                    }
                                }
                                .start()
                        } else {
                            v.animate().translationX(0f).alpha(1f).setDuration(180L).start()
                        }
                        true
                    } else {
                        false
                    }
                }
                else -> false
            }
        }
    }
}
