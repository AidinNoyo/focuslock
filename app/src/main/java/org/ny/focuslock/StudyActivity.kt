package org.ny.focuslock

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.animation.OvershootInterpolator
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID

class StudyActivity : Activity(), CloudSyncManager.SyncListener {

    private var isFa = false
    private var rangeMode = 0
    private var dayOffset = 0
    private var full24h = false
    private var horizontalTime = false

    private lateinit var toggleTrack: FrameLayout
    private lateinit var toggleThumb: View
    private lateinit var donutView: StudyDonutView
    private lateinit var legendContainer: LinearLayout
    private lateinit var timelineView: StudyTimelineView
    private lateinit var daySessionsList: LinearLayout

    private val liveHandler = Handler(Looper.getMainLooper())
    private val liveTick = object : Runnable {
        override fun run() {
            if (StudyManager.isFocusRunning(this@StudyActivity)) {
                updateTodayPill()
                renderDonut()
                if (dayOffset == 0) renderTimeline()
            } else if (StudyManager.hasPendingActiveSession(this@StudyActivity)) {
                StudyManager.finalizeActiveSession(this@StudyActivity)
                refreshAll()
            }
            liveHandler.postDelayed(this, 1000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_study)
        UiUtils.applySystemBarInsets(findViewById(R.id.studyRoot))

        toggleTrack = findViewById(R.id.studyToggleTrack)
        toggleThumb = findViewById(R.id.studyToggleThumb)
        donutView = findViewById(R.id.studyDonutView)
        legendContainer = findViewById(R.id.studyLegendContainer)
        timelineView = findViewById(R.id.studyTimelineView)
        daySessionsList = findViewById(R.id.daySessionsList)
        horizontalTime = StudyManager.isTimelineHorizontal(this)

        timelineView.onNoteChanged = { renderTimeline() }

        toggleTrack.setOnClickListener {
            val next = !StudyManager.isStudyModeEnabled(this)
            StudyManager.setStudyModeEnabled(this, next)
            if (FocusStateManager.isRunning(this)) {
                if (next) StudyManager.beginActiveSessionIfIdle(this)
                try {
                    FocusTimerService.syncVisibility(this)
                } catch (_: Exception) {}
            }
            try { WidgetActions.refreshAll(this) } catch (_: Exception) {}
            syncToggleUi(next, animate = true)
            updateTodayPill()
            renderDonut()
            renderTimeline()
        }
        findViewById<View>(R.id.btnSubjectSettings).setOnClickListener { showSubjectSettingsDialog() }

        findViewById<View>(R.id.chipRangeToday).setOnClickListener { selectRange(0) }
        findViewById<View>(R.id.chipRangeWeek).setOnClickListener { selectRange(1) }
        findViewById<View>(R.id.chipRangeAll).setOnClickListener { selectRange(2) }
        findViewById<View>(R.id.btnPrevDay).setOnClickListener { dayOffset--; renderTimeline() }
        findViewById<View>(R.id.btnNextDay).setOnClickListener { if (dayOffset < 0) { dayOffset++; renderTimeline() } }
        findViewById<View>(R.id.btnToggle24h).setOnClickListener { full24h = !full24h; renderTimeline() }
        findViewById<View?>(R.id.btnToggleOrientation)?.setOnClickListener {
            horizontalTime = !horizontalTime
            StudyManager.setTimelineHorizontal(this, horizontalTime)
            renderTimeline()
        }
        refreshAll()
    }

    override fun onResume() {
        CloudSyncManager.addListener(this)
        super.onResume()
        refreshAll()
        liveHandler.removeCallbacks(liveTick)
        liveHandler.postDelayed(liveTick, 1000L)
    }

    override fun onPause() {
        CloudSyncManager.removeListener(this)
        liveHandler.removeCallbacks(liveTick)
        super.onPause()
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        super.onBackPressed()
        overridePendingTransition(R.anim.slide_in_left, R.anim.slide_out_right)
    }

    private fun updateTodayPill() {
        val studyMs = StudyManager.getTodayStudyMillis(this)
        val breakMs = StudyManager.getTodayBreakMillis(this)
        val text = if (breakMs > 0L) {
            "${StudyManager.formatDuration(studyMs, isFa)} · ${StudyManager.formatDuration(breakMs, isFa)} ${tr("break", "استراحت")}"
        } else {
            "${StudyManager.formatDuration(studyMs, isFa)} ${tr("Today", "امروز")}"
        }
        findViewById<TextView?>(R.id.tvStudyTodayPill)?.text = text
    }

    override fun onCloudDataUpdated() {
        if (!isFinishing && !isDestroyed) refreshAll()
    }

    private fun refreshAll() {
        isFa = StudyManager.isPersian(this)
        horizontalTime = StudyManager.isTimelineHorizontal(this)
        window.decorView.layoutDirection = if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        findViewById<TextView>(R.id.tvStudyTitle).text = tr("Study Mode", "حالت مطالعه")
        findViewById<TextView>(R.id.tvStudySubtitle).text = tr("Live timeboxing · charts · subjects", "تایم‌باکس زنده · نمودار · دروس")
        findViewById<TextView>(R.id.tvStudyModeLbl).text = tr("Enable Study Mode", "فعال‌سازی حالت مطالعه")
        findViewById<TextView>(R.id.tvStudyModeDesc).text = tr("Track subjects & breaks while Focus runs", "ثبت درس و استراحت هنگام اجرای تمرکز")
        findViewById<TextView?>(R.id.tvSubjectSettingsLabel)?.text = tr("Subject Settings", "تنظیمات دروس")
        findViewById<TextView>(R.id.chipRangeToday).text = tr("Today", "امروز")
        findViewById<TextView>(R.id.chipRangeWeek).text = tr("7 Days", "۷ روز")
        findViewById<TextView>(R.id.chipRangeAll).text = tr("All Time", "کل زمان")
        findViewById<TextView>(R.id.tvDonutHeading).text = tr("Study Breakdown", "نمودار تحلیل درس‌ها")
        findViewById<TextView>(R.id.tvTimelineHeading).text = tr("Timeboxing", "تایم‌باکسینگ")
        updateTodayPill()

        syncToggleUi(StudyManager.isStudyModeEnabled(this), animate = false)
        selectRange(rangeMode)
        renderTimeline()
    }

    private fun syncToggleUi(on: Boolean, animate: Boolean) {
        toggleTrack.setBackgroundResource(if (on) R.drawable.bg_toggle_track_on else R.drawable.bg_toggle_track_off)
        val shift = dp(22).toFloat() * (if (isFa) -1f else 1f)
        val tx = if (on) shift else 0f
        if (animate) toggleThumb.animate().translationX(tx).setDuration(180).setInterpolator(OvershootInterpolator(0.8f)).start()
        else toggleThumb.translationX = tx
    }

    private fun selectRange(mode: Int) {
        rangeMode = mode
        listOf(R.id.chipRangeToday, R.id.chipRangeWeek, R.id.chipRangeAll).forEachIndexed { idx, id ->
            val tv = findViewById<TextView>(id)
            tv.setBackgroundResource(if (idx == mode) R.drawable.bg_chip_active else R.drawable.bg_chip)
            tv.setTextColor(if (idx == mode) Color.WHITE else Color.parseColor("#CBD5E1"))
        }
        renderDonut()
    }

    private fun renderDonut() {
        val now = System.currentTimeMillis()
        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        val minStart = when (rangeMode) {
            0 -> cal.timeInMillis
            1 -> cal.timeInMillis - 6 * 86_400_000L
            else -> 0L
        }
        val grouped = LinkedHashMap<String, Triple<String, Int, Long>>()
        var totalBreakMs = 0L

        StudyManager.getSessionsWithLive(this).filter { it.endMillis > minStart }.forEach { s ->
            val clippedEnd = minOf(s.endMillis, now)
            val studyMs = s.effectiveStudyMillisIn(minStart, clippedEnd)
            val brkMs = s.breakMillisIn(minStart, clippedEnd)
            totalBreakMs += brkMs
            if (studyMs > 0L) {
                val cInt = try { Color.parseColor(s.colorHex) } catch (_: Exception) { Color.parseColor("#10B981") }
                grouped[s.subjectId] = Triple(s.subjectName, cInt, (grouped[s.subjectId]?.third ?: 0L) + studyMs)
            }
        }

        val subjectSlices = grouped.values.map { StudyDonutView.Slice(it.first, it.second, it.third) }.sortedByDescending { it.millis }
        val breakColor = Color.parseColor("#64748B")
        val breakLabel = tr("Break", "استراحت (Break)")
        val allSlices = if (totalBreakMs > 0L) {
            subjectSlices + StudyDonutView.Slice(breakLabel, breakColor, totalBreakMs)
        } else {
            subjectSlices
        }

        val totalStudy = subjectSlices.sumOf { it.millis }
        val totalAll = totalStudy + totalBreakMs
        donutView.setData(allSlices, StudyManager.formatDuration(totalStudy, isFa), tr("Useful Study", "مطالعه مفید"))

        legendContainer.removeAllViews()
        if (allSlices.isEmpty()) {
            legendContainer.addView(TextView(this).apply {
                text = tr("Start Focus timer with Study Mode on to fill the chart.", "با روشن بودن Study Mode تایمر را استارت بزنید.")
                setTextColor(Color.parseColor("#64748B")); textSize = 12f; gravity = Gravity.CENTER
                setPadding(dp(8), dp(6), dp(8), dp(6))
            })
            return
        }
        allSlices.forEach { s ->
            val isBreakSlice = s.colorInt == breakColor && s.label == breakLabel
            val pct = if (totalAll > 0L) ((s.millis * 100f) / totalAll).toInt() else 0
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setBackgroundResource(R.drawable.bg_glass_inner); setPadding(dp(11), dp(8), dp(11), dp(8))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6) }
            }
            row.addView(View(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(11), dp(11)).apply { marginEnd = dp(9) }
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(s.colorInt) }
            })
            row.addView(TextView(this).apply {
                text = s.label; setTextColor(if (isBreakSlice) Color.parseColor("#CBD5E1") else Color.WHITE)
                textSize = 13f; setTypeface(null, Typeface.BOLD)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            row.addView(TextView(this).apply {
                text = "${StudyManager.formatDuration(s.millis, isFa)}  ($pct%)"
                setTextColor(Color.parseColor(if (isBreakSlice) "#94A3B8" else "#34D399"))
                textSize = 12.5f; setTypeface(null, Typeface.BOLD)
            })
            legendContainer.addView(row)
        }
    }

    private fun renderTimeline() {
        findViewById<TextView?>(R.id.btnToggleOrientation)?.apply {
            setBackgroundResource(if (horizontalTime) R.drawable.bg_chip_active else R.drawable.bg_chip)
            setTextColor(if (horizontalTime) Color.WHITE else Color.parseColor("#CBD5E1"))
            text = if (horizontalTime) tr("⇄ Horizontal", "⇄ افقی") else tr("⇅ Vertical", "⇅ عمودی")
        }

        val btn24 = findViewById<TextView>(R.id.btnToggle24h)
        btn24.setBackgroundResource(if (full24h) R.drawable.bg_chip_active else R.drawable.bg_chip)
        btn24.setTextColor(if (full24h) Color.WHITE else Color.parseColor("#CBD5E1"))
        btn24.text = if (full24h) tr("24h On", "۲۴ ساعته") else tr("24h View", "نمای ۲۴س")

        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            add(Calendar.DAY_OF_YEAR, dayOffset)
        }
        val dayStart = cal.timeInMillis
        val dayEnd = dayStart + 86_400_000L
        val dateFmt = SimpleDateFormat("EEE, MMM d", Locale.ENGLISH).format(Date(dayStart))
        findViewById<TextView>(R.id.tvTimelineDate).text = when (dayOffset) {
            0 -> "${tr("Today", "امروز")} · $dateFmt"
            -1 -> "${tr("Yesterday", "دیروز")} · $dateFmt"
            else -> dateFmt
        }
        findViewById<View>(R.id.btnNextDay).alpha = if (dayOffset < 0) 1f else 0.35f

        val daySessions = StudyManager.getSessionsWithLive(this)
            .filter { it.endMillis > dayStart && it.startMillis < dayEnd }
        timelineView.setTimelineData(daySessions, dayStart, full24h, dayOffset == 0, isFa, horizontalTime)

        daySessionsList.removeAllViews()
        daySessions.sortedByDescending { it.startMillis }.forEach { s ->
            val col = try { Color.parseColor(s.colorHex) } catch (_: Exception) { Color.parseColor("#10B981") }
            val tFmt = SimpleDateFormat("HH:mm", Locale.US)
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setBackgroundResource(R.drawable.bg_glass_inner)
                setPadding(dp(10), dp(8), dp(8), dp(8))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6) }
            }
            row.addView(View(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(9), dp(9)).apply { marginEnd = dp(8) }
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(col) }
            })
            val endLabel = if (s.isLive) tr("now", "الان") else tFmt.format(Date(s.endMillis))
            val liveTag = if (s.isLive) "  ●" else ""
            val studyMs = s.effectiveStudyMillisIn(dayStart, dayEnd)
            val breakMs = s.breakMillisIn(dayStart, dayEnd)
            val durText = if (breakMs > 0L) {
                "${StudyManager.formatDuration(studyMs, isFa)} + ${StudyManager.formatDuration(breakMs, isFa)} ${tr("break", "استراحت")}"
            } else {
                StudyManager.formatDuration(studyMs, isFa)
            }
            val textCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            textCol.addView(TextView(this).apply {
                text = "${s.subjectName}$liveTag  ·  ${tFmt.format(Date(s.startMillis))}–$endLabel  ($durText)"
                setTextColor(if (s.isLive) Color.parseColor("#34D399") else Color.parseColor("#CBD5E1"))
                textSize = 12f
            })
            if (s.note.isNotBlank()) {
                textCol.addView(TextView(this).apply {
                    text = "📝 ${s.note}"
                    setTextColor(Color.parseColor("#94A3B8"))
                    textSize = 11f
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(0, dp(2), 0, 0)
                })
            }
            row.addView(textCol)
            if (!s.isLive) {
                row.addView(ImageView(this).apply {
                    setImageResource(R.drawable.ic_trash)
                    setPadding(dp(6), dp(6), dp(6), dp(6))
                    layoutParams = LinearLayout.LayoutParams(dp(28), dp(28))
                    setOnClickListener {
                        showDeleteConfirmDialog(
                            title = tr("Delete Study Session?", "حذف جلسه مطالعه؟"),
                            message = tr(
                                "Are you sure you want to delete \"${s.subjectName}\" ($durText)?",
                                "آیا از حذف مطالعه «${s.subjectName}» ($durText) مطمئن هستید؟"
                            )
                        ) {
                            StudyManager.deleteSession(this@StudyActivity, s.id)
                            refreshAll()
                            try { WidgetActions.refreshAll(this@StudyActivity) } catch (_: Exception) {}
                        }
                    }
                })
            }
            daySessionsList.addView(row)
        }
    }

    private fun showDeleteConfirmDialog(title: String, message: String, onConfirm: () -> Unit) {
        val d = Dialog(this)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_glass_dialog)
            setPadding(dp(18), dp(18), dp(18), dp(18))
            layoutDirection = if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        }
        card.addView(TextView(this).apply {
            text = title
            setTextColor(Color.WHITE); textSize = 17f; setTypeface(null, Typeface.BOLD)
        })
        card.addView(TextView(this).apply {
            text = message
            setTextColor(Color.parseColor("#CBD5E1")); textSize = 13.5f
            setPadding(0, dp(10), 0, dp(16))
        })
        val ft = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END
        }
        ft.addView(TextView(this).apply {
            text = tr("Cancel", "انصراف")
            setTextColor(Color.parseColor("#CBD5E1")); textSize = 13.5f; setTypeface(null, Typeface.BOLD)
            setBackgroundResource(R.drawable.bg_chip); setPadding(dp(16), dp(9), dp(16), dp(9))
            setOnClickListener { d.dismiss() }
        })
        ft.addView(TextView(this).apply {
            text = tr("Delete", "حذف")
            setTextColor(Color.WHITE); textSize = 13.5f; setTypeface(null, Typeface.BOLD)
            setBackgroundResource(R.drawable.bg_btn_danger); setPadding(dp(18), dp(9), dp(18), dp(9))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(10) }
            setOnClickListener {
                d.dismiss()
                onConfirm()
            }
        })
        card.addView(ft)
        d.setContentView(card)
        val w = (resources.displayMetrics.widthPixels * 0.86f).toInt().coerceAtMost(dp(380))
        d.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(w, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        d.show()
    }

    private fun showSubjectSettingsDialog() {
        val d = Dialog(this)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_glass_dialog)
            setPadding(dp(16), dp(16), dp(16), dp(16))
            layoutDirection = if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        }
        root.addView(TextView(this).apply {
            text = tr("Subject Settings", "تنظیمات دروس")
            setTextColor(Color.WHITE); textSize = 18f; setTypeface(null, Typeface.BOLD)
        })
        root.addView(TextView(this).apply {
            text = tr("Manage presets & personal study subjects", "مدیریت پریست‌های آماده و دروس شخصی")
            setTextColor(Color.parseColor("#94A3B8")); textSize = 12f
            setPadding(0, dp(4), 0, dp(10))
        })

        val listHost = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(380))
            addView(listHost)
        }
        root.addView(scroll)

        fun rebuildList() {
            listHost.removeAllViews()

            // --- 1. Curriculum Presets Section ---
            listHost.addView(TextView(this).apply {
                text = tr("Curriculum Presets (Iran 12th Grade)", "پریست‌های آماده (دوازدهم ایران)")
                setTextColor(Color.parseColor("#34D399")); textSize = 12.5f; setTypeface(null, Typeface.BOLD)
                setPadding(dp(2), dp(2), dp(2), dp(8))
            })

            StudyManager.getPresets(this).forEach { preset ->
                val enabled = StudyManager.isPresetEnabled(this, preset.id)
                val activeCount = preset.courses.count { it.enabled }
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setBackgroundResource(if (enabled) R.drawable.bg_glass_selected else R.drawable.bg_glass_inner)
                    setPadding(dp(12), dp(10), dp(10), dp(10))
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) }
                }
                val topRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                }
                val infoCol = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
                infoCol.addView(TextView(this).apply {
                    text = if (isFa) preset.titleFa else preset.titleEn
                    setTextColor(Color.WHITE); textSize = 13.5f; setTypeface(null, Typeface.BOLD)
                })
                infoCol.addView(TextView(this).apply {
                    text = if (isFa) "$activeCount درس · ${preset.descFa}" else "$activeCount subjects · ${preset.descEn}"
                    setTextColor(Color.parseColor("#94A3B8")); textSize = 11f
                    maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                    setPadding(0, dp(2), 0, 0)
                })
                topRow.addView(infoCol)

                topRow.addView(ImageView(this).apply {
                    setImageResource(R.drawable.ic_edit)
                    setPadding(dp(7), dp(7), dp(7), dp(7))
                    layoutParams = LinearLayout.LayoutParams(dp(32), dp(32)).apply { marginEnd = dp(4) }
                    setOnClickListener {
                        showPresetEditDialog(preset) {
                            rebuildList(); refreshAll()
                            try { WidgetActions.refreshAll(this@StudyActivity) } catch (_: Exception) {}
                        }
                    }
                })

                topRow.addView(TextView(this).apply {
                    text = if (enabled) tr("ON ✓", "فعال ✓") else tr("Enable", "فعالسازی")
                    setTextColor(if (enabled) Color.parseColor("#04120D") else Color.parseColor("#CBD5E1"))
                    textSize = 11.5f; setTypeface(null, Typeface.BOLD)
                    setBackgroundResource(if (enabled) R.drawable.bg_btn_emerald else R.drawable.bg_chip)
                    setPadding(dp(10), dp(6), dp(10), dp(6))
                    setOnClickListener {
                        StudyManager.setPresetEnabled(this@StudyActivity, preset.id, !enabled)
                        rebuildList(); refreshAll()
                        try { WidgetActions.refreshAll(this@StudyActivity) } catch (_: Exception) {}
                    }
                })
                card.addView(topRow)

                val dotsRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(7) }
                }
                preset.courses.filter { it.enabled }.take(12).forEach { c ->
                    val dotColor = try { Color.parseColor(c.colorHex) } catch (_: Exception) { Color.parseColor("#10B981") }
                    dotsRow.addView(View(this).apply {
                        layoutParams = LinearLayout.LayoutParams(dp(8), dp(8)).apply { marginEnd = dp(4) }
                        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(dotColor) }
                    })
                }
                card.addView(dotsRow)
                listHost.addView(card)
            }

            // --- 2. Active Subjects Section ---
            listHost.addView(TextView(this).apply {
                text = tr("Active Subjects", "دروس فعال شما")
                setTextColor(Color.parseColor("#94A3B8")); textSize = 12.5f; setTypeface(null, Typeface.BOLD)
                setPadding(dp(2), dp(8), dp(2), dp(8))
            })

            val subjects = StudyManager.getSubjects(this)
            val sessions = StudyManager.getSessionsWithLive(this)
            if (subjects.isEmpty()) {
                listHost.addView(TextView(this).apply {
                    text = tr("No subjects yet. Enable a preset above or add one below.", "هنوز درسی ندارید. یک پریست فعال کنید یا درس جدید بسازید.")
                    setTextColor(Color.parseColor("#64748B")); textSize = 12.5f; setPadding(dp(4), dp(8), dp(4), dp(12))
                })
                return
            }
            subjects.forEach { subj ->
                val totalMs = sessions.filter { it.subjectId == subj.id }.sumOf { it.studyMillis }
                val col = try { Color.parseColor(subj.colorHex) } catch (_: Exception) { Color.parseColor("#10B981") }
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    setBackgroundResource(R.drawable.bg_glass_inner)
                    setPadding(dp(12), dp(10), dp(8), dp(10))
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) }
                }
                row.addView(View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(14), dp(14)).apply { marginEnd = dp(10) }
                    background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(col) }
                })
                val textCol = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
                textCol.addView(TextView(this).apply { text = subj.name; setTextColor(Color.WHITE); textSize = 14f; setTypeface(null, Typeface.BOLD) })
                textCol.addView(TextView(this).apply {
                    text = StudyManager.formatDuration(totalMs, isFa)
                    setTextColor(Color.parseColor("#94A3B8")); textSize = 11.5f
                })
                row.addView(textCol)
                row.addView(ImageView(this).apply {
                    setImageResource(R.drawable.ic_edit); setPadding(dp(8), dp(8), dp(8), dp(8))
                    layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
                    setOnClickListener { showSubjectEditDialog(subj) { rebuildList(); refreshAll(); try { WidgetActions.refreshAll(this@StudyActivity) } catch (_: Exception) {} } }
                })
                row.addView(ImageView(this).apply {
                    setImageResource(R.drawable.ic_trash); setPadding(dp(8), dp(8), dp(8), dp(8))
                    layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
                    setOnClickListener {
                        showDeleteConfirmDialog(
                            title = tr("Delete Subject?", "حذف درس؟"),
                            message = tr(
                                "Are you sure you want to delete \"${subj.name}\"?",
                                "آیا از حذف درس «${subj.name}» مطمئن هستید؟"
                            )
                        ) {
                            StudyManager.saveSubjects(this@StudyActivity, StudyManager.getSubjects(this@StudyActivity).filterNot { it.id == subj.id })
                            rebuildList(); refreshAll()
                            try { WidgetActions.refreshAll(this@StudyActivity) } catch (_: Exception) {}
                        }
                    }
                })
                listHost.addView(row)
            }
        }
        rebuildList()

        val addBtn = TextView(this).apply {
            text = tr("+ Add Subject", "+ افزودن درس جدید")
            setTextColor(Color.parseColor("#04120D")); textSize = 14f; setTypeface(null, Typeface.BOLD)
            setBackgroundResource(R.drawable.bg_btn_emerald)
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(12), dp(16), dp(12))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) }
            setOnClickListener { showSubjectEditDialog(null) { rebuildList(); refreshAll(); try { WidgetActions.refreshAll(this@StudyActivity) } catch (_: Exception) {} } }
        }
        root.addView(addBtn)

        val closeBtn = TextView(this).apply {
            text = tr("Done", "تمام")
            setTextColor(Color.parseColor("#CBD5E1")); textSize = 13.5f; setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(12), dp(16), dp(4))
            setOnClickListener { d.dismiss() }
        }
        root.addView(closeBtn)

        d.setContentView(root)
        val w = (resources.displayMetrics.widthPixels * 0.92f).toInt().coerceAtMost(dp(440))
        d.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(w, ViewGroup.LayoutParams.WRAP_CONTENT)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        d.show()
    }

    private fun showPresetEditDialog(preset: StudyPreset, onUpdated: () -> Unit) {
        val d = Dialog(this)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val workingCourses = StudyManager.getPresets(this)
            .firstOrNull { it.id == preset.id }?.courses?.toMutableList() ?: preset.courses.toMutableList()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_glass_dialog)
            setPadding(dp(16), dp(16), dp(16), dp(16))
            layoutDirection = if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        }

        val hdr = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10) }
        }
        hdr.addView(TextView(this).apply {
            text = if (isFa) preset.titleFa else preset.titleEn
            setTextColor(Color.WHITE); textSize = 16f; setTypeface(null, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        val listHost = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        lateinit var rebuildCourses: () -> Unit
        hdr.addView(TextView(this).apply {
            text = tr("Reset", "پیش‌فرض")
            setTextColor(Color.parseColor("#F59E0B")); textSize = 11.5f; setTypeface(null, Typeface.BOLD)
            setBackgroundResource(R.drawable.bg_chip)
            setPadding(dp(10), dp(5), dp(10), dp(5))
            setOnClickListener {
                showDeleteConfirmDialog(
                    title = tr("Reset Preset?", "بازگردانی پریست؟"),
                    message = tr("Restore default subjects & colors for this preset?", "درس‌ها و رنگ‌های پیش‌فرض این پریست بازگردانی شوند؟")
                ) {
                    StudyManager.resetPresetToDefault(this@StudyActivity, preset.id)
                    workingCourses.clear()
                    StudyManager.getPresets(this@StudyActivity).firstOrNull { it.id == preset.id }?.courses?.let {
                        workingCourses.addAll(it)
                    }
                    rebuildCourses()
                    onUpdated()
                }
            }
        })
        root.addView(hdr)

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(340))
            addView(listHost)
        }
        root.addView(scroll)

        fun persistCourses() {
            StudyManager.savePresetCourses(this, preset.id, workingCourses)
            onUpdated()
        }

        rebuildCourses = {
            listHost.removeAllViews()
            workingCourses.forEachIndexed { idx, c ->
                val col = try { Color.parseColor(c.colorHex) } catch (_: Exception) { Color.parseColor("#10B981") }
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    setBackgroundResource(R.drawable.bg_glass_inner)
                    setPadding(dp(8), dp(8), dp(8), dp(8))
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6) }
                }
                val nameTv = TextView(this).apply {
                    text = c.name
                    setTextColor(if (c.enabled) Color.WHITE else Color.parseColor("#64748B"))
                    textSize = 13.5f; setTypeface(null, Typeface.BOLD)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
                row.addView(CheckBox(this).apply {
                    isChecked = c.enabled; buttonTintList = ColorStateList.valueOf(Color.parseColor("#34D399"))
                    setOnCheckedChangeListener { _, checked ->
                        workingCourses[idx] = workingCourses[idx].copy(enabled = checked)
                        nameTv.setTextColor(if (checked) Color.WHITE else Color.parseColor("#64748B"))
                        persistCourses()
                    }
                })
                row.addView(View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(12), dp(12)).apply { marginEnd = dp(8) }
                    background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(col) }
                })
                row.addView(nameTv)
                row.addView(ImageView(this).apply {
                    setImageResource(R.drawable.ic_edit); setPadding(dp(7), dp(7), dp(7), dp(7))
                    layoutParams = LinearLayout.LayoutParams(dp(32), dp(32))
                    setOnClickListener {
                        val cur = workingCourses[idx]
                        showCourseEditorDialog(
                            dialogTitle = tr("Edit Preset Course", "ویرایش درس پریست"),
                            initialName = cur.name,
                            initialColor = cur.colorHex
                        ) { newName, newColor ->
                            workingCourses[idx] = workingCourses[idx].copy(name = newName, colorHex = newColor)
                            persistCourses()
                            rebuildCourses()
                        }
                    }
                })
                row.addView(ImageView(this).apply {
                    setImageResource(R.drawable.ic_trash); setPadding(dp(7), dp(7), dp(7), dp(7))
                    layoutParams = LinearLayout.LayoutParams(dp(32), dp(32))
                    setOnClickListener {
                        val cur = workingCourses[idx]
                        showDeleteConfirmDialog(
                            title = tr("Remove from Preset?", "حذف از پریست؟"),
                            message = tr("Remove \"${cur.name}\" from this preset?", "درس «${cur.name}» از این پریست حذف شود؟")
                        ) {
                            workingCourses.removeAt(idx)
                            persistCourses()
                            rebuildCourses()
                        }
                    }
                })
                listHost.addView(row)
            }
        }
        rebuildCourses()

        root.addView(TextView(this).apply {
            text = tr("+ Add Course to Preset", "+ افزودن درس به این پریست")
            setTextColor(Color.parseColor("#04120D")); textSize = 13.5f; setTypeface(null, Typeface.BOLD)
            setBackgroundResource(R.drawable.bg_btn_emerald)
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(10), dp(14), dp(10))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) }
            setOnClickListener {
                showCourseEditorDialog(
                    dialogTitle = tr("Add Course to Preset", "درس جدید در پریست"),
                    initialName = "",
                    initialColor = StudyManager.COLOR_PALETTE.first()
                ) { newName, newColor ->
                    val key = "custom_" + UUID.randomUUID().toString().take(8)
                    workingCourses.add(PresetCourse(key, newName, newColor, true))
                    persistCourses()
                    rebuildCourses()
                }
            }
        })

        root.addView(TextView(this).apply {
            text = tr("Done", "تمام")
            setTextColor(Color.parseColor("#CBD5E1")); textSize = 13.5f; setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(10), dp(14), dp(4))
            setOnClickListener { d.dismiss() }
        })

        d.setContentView(root)
        val w = (resources.displayMetrics.widthPixels * 0.92f).toInt().coerceAtMost(dp(440))
        d.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(w, ViewGroup.LayoutParams.WRAP_CONTENT)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        d.show()
    }

    private fun showSubjectEditDialog(existing: StudySubject?, onDone: () -> Unit) {
        showCourseEditorDialog(
            dialogTitle = if (existing != null) tr("Edit Subject", "ویرایش درس") else tr("New Subject", "درس جدید"),
            initialName = existing?.name ?: "",
            initialColor = existing?.colorHex ?: StudyManager.COLOR_PALETTE.first()
        ) { nm, chosenColor ->
            val list = StudyManager.getSubjects(this@StudyActivity).toMutableList()
            val item = StudySubject(existing?.id ?: UUID.randomUUID().toString(), nm, chosenColor)
            val idx = list.indexOfFirst { it.id == item.id }
            if (idx >= 0) list[idx] = item else list.add(item)
            StudyManager.saveSubjects(this@StudyActivity, list)
            if (StudyManager.getSelectedSubjectId(this@StudyActivity) == null) StudyManager.setSelectedSubjectId(this@StudyActivity, item.id)
            onDone()
        }
    }

    private fun showCourseEditorDialog(
        dialogTitle: String,
        initialName: String,
        initialColor: String,
        onSave: (String, String) -> Unit
    ) {
        val d = Dialog(this)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        var chosenColor = initialColor.uppercase(Locale.US)
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_glass_dialog)
            setPadding(dp(18), dp(18), dp(18), dp(18))
            layoutDirection = if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        }
        card.addView(TextView(this).apply {
            text = dialogTitle
            setTextColor(Color.WHITE); textSize = 18f; setTypeface(null, Typeface.BOLD)
        })
        val et = EditText(this).apply {
            setText(initialName); hint = tr("e.g. Physics, Math", "مثلاً فیزیک، ریاضی")
            setHintTextColor(Color.parseColor("#64748B")); setTextColor(Color.WHITE); textSize = 14f; isSingleLine = true
            setBackgroundResource(R.drawable.bg_search_bar)
            setPadding(dp(12), dp(11), dp(12), dp(11))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) }
        }
        card.addView(et)

        val hdrRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(14); bottomMargin = dp(8) }
        }
        hdrRow.addView(TextView(this).apply {
            text = tr("Color", "رنگ")
            setTextColor(Color.parseColor("#94A3B8")); textSize = 12f
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        val hexBadge = TextView(this).apply {
            text = chosenColor
            setTextColor(Color.parseColor("#CBD5E1")); textSize = 11f; typeface = Typeface.MONOSPACE
            setPadding(dp(8), dp(3), dp(8), dp(3))
            background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(Color.parseColor("#22FFFFFF"))
            }
        }
        hdrRow.addView(hexBadge)
        card.addView(hdrRow)

        val swatchGrid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        card.addView(swatchGrid)

        fun rebuildSwatches() {
            swatchGrid.removeAllViews()
            hexBadge.text = chosenColor
            val palette = StudyManager.getAllPaletteColors(this).toMutableList()
            if (palette.none { it.equals(chosenColor, ignoreCase = true) }) {
                palette.add(chosenColor)
            }
            val customSet = StudyManager.getCustomColors(this).map { it.uppercase(Locale.US) }.toSet()

            val totalItems = palette.size + 1
            val cols = 6
            var idx = 0
            while (idx < totalItems) {
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = dp(8)
                    }
                }
                for (c in 0 until cols) {
                    if (idx >= totalItems) break
                    if (idx < palette.size) {
                        val hex = palette[idx].uppercase(Locale.US)
                        val isSel = hex.equals(chosenColor, ignoreCase = true)
                        val isCustom = customSet.contains(hex)
                        val sw = FrameLayout(this).apply {
                            layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginEnd = dp(9) }
                            background = GradientDrawable().apply {
                                shape = GradientDrawable.OVAL
                                setColor(try { Color.parseColor(hex) } catch (_: Exception) { Color.parseColor("#10B981") })
                                setStroke(dp(if (isSel) 3 else 1), if (isSel) Color.WHITE else Color.parseColor("#33FFFFFF"))
                            }
                            setOnClickListener {
                                chosenColor = hex
                                rebuildSwatches()
                            }
                            if (isCustom) {
                                setOnLongClickListener {
                                    StudyManager.removeCustomColor(this@StudyActivity, hex)
                                    if (chosenColor.equals(hex, ignoreCase = true)) {
                                        chosenColor = StudyManager.COLOR_PALETTE.first()
                                    }
                                    Toast.makeText(this@StudyActivity, tr("Custom color removed", "رنگ سفارشی حذف شد"), Toast.LENGTH_SHORT).show()
                                    rebuildSwatches()
                                    true
                                }
                            }
                        }
                        row.addView(sw)
                    } else {
                        val addBtn = ColorWheelButtonView(this).apply {
                            layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginEnd = dp(9) }
                            setOnClickListener {
                                showCustomColorPickerDialog(chosenColor) { pickedHex, saveToPalette ->
                                    chosenColor = pickedHex
                                    if (saveToPalette) {
                                        StudyManager.addCustomColor(this@StudyActivity, pickedHex)
                                    }
                                    rebuildSwatches()
                                }
                            }
                        }
                        row.addView(addBtn)
                    }
                    idx++
                }
                swatchGrid.addView(row)
            }
        }
        rebuildSwatches()

        val ft = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) }
        }
        ft.addView(TextView(this).apply {
            text = tr("Cancel", "انصراف"); setTextColor(Color.parseColor("#CBD5E1")); textSize = 13.5f; setTypeface(null, Typeface.BOLD)
            setBackgroundResource(R.drawable.bg_chip); setPadding(dp(16), dp(9), dp(16), dp(9))
            setOnClickListener { d.dismiss() }
        })
        ft.addView(TextView(this).apply {
            text = tr("Save", "ذخیره"); setTextColor(Color.parseColor("#04120D")); textSize = 13.5f; setTypeface(null, Typeface.BOLD)
            setBackgroundResource(R.drawable.bg_btn_emerald); setPadding(dp(18), dp(9), dp(18), dp(9))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(10) }
            setOnClickListener {
                val nm = et.text.toString().trim()
                if (nm.isEmpty()) {
                    Toast.makeText(this@StudyActivity, tr("Enter a subject name", "نام درس را بنویسید"), Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                d.dismiss()
                onSave(nm, chosenColor)
            }
        })
        card.addView(ft)
        d.setContentView(card)
        val w = (resources.displayMetrics.widthPixels * 0.90f).toInt().coerceAtMost(dp(440))
        d.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(w, ViewGroup.LayoutParams.WRAP_CONTENT)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        d.show()
    }

    private fun showCustomColorPickerDialog(initialHex: String, onPick: (String, Boolean) -> Unit) {
        val d = Dialog(this)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)

        val hsv = FloatArray(3)
        val initColor = try { Color.parseColor(initialHex) } catch (_: Exception) { Color.parseColor("#10B981") }
        Color.colorToHSV(initColor, hsv)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_glass_dialog)
            setPadding(dp(18), dp(18), dp(18), dp(18))
            layoutDirection = if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        }

        root.addView(TextView(this).apply {
            text = tr("Custom Color Picker", "ساخت رنگ دلخواه")
            setTextColor(Color.WHITE); textSize = 17f; setTypeface(null, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(12) }
        })

        val previewRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setBackgroundResource(R.drawable.bg_glass_inner)
            setPadding(dp(10), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(12) }
        }
        val previewSwatch = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(12) }
        }
        val hexEt = EditText(this).apply {
            setTextColor(Color.WHITE); textSize = 14f; typeface = Typeface.MONOSPACE; isSingleLine = true
            setBackgroundResource(R.drawable.bg_search_bar)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        previewRow.addView(previewSwatch)
        previewRow.addView(hexEt)
        root.addView(previewRow)

        val satValPad = SatValSquareView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(190)).apply { bottomMargin = dp(12) }
        }
        val hueBar = HueSliderView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(30)).apply { bottomMargin = dp(12) }
        }

        fun syncPreview(updateHexField: Boolean = true) {
            val col = Color.HSVToColor(hsv)
            val hex = String.format(Locale.US, "#%06X", 0xFFFFFF and col)
            previewSwatch.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(10).toFloat()
                setColor(col)
                setStroke(dp(1), Color.parseColor("#55FFFFFF"))
            }
            if (updateHexField && hexEt.text.toString().uppercase(Locale.US) != hex) {
                hexEt.setText(hex)
            }
            satValPad.setHsv(hsv[0], hsv[1], hsv[2])
            hueBar.setHue(hsv[0])
        }

        satValPad.onChanged = { s, v ->
            hsv[1] = s
            hsv[2] = v
            syncPreview(true)
        }
        hueBar.onHueChanged = { h ->
            hsv[0] = h
            syncPreview(true)
        }
        syncPreview(true)

        root.addView(satValPad)
        root.addView(hueBar)

        val saveCheck = CheckBox(this).apply {
            isChecked = true; buttonTintList = ColorStateList.valueOf(Color.parseColor("#34D399"))
            text = tr("Save to color palette for later", "ذخیره در لیست رنگ‌ها برای استفاده بعدی")
            setTextColor(Color.parseColor("#CBD5E1"))
            textSize = 12.5f
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(12) }
        }
        root.addView(saveCheck)

        val ft = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END
        }
        ft.addView(TextView(this).apply {
            text = tr("Cancel", "انصراف"); setTextColor(Color.parseColor("#CBD5E1")); textSize = 13.5f; setTypeface(null, Typeface.BOLD)
            setBackgroundResource(R.drawable.bg_chip); setPadding(dp(16), dp(9), dp(16), dp(9))
            setOnClickListener { d.dismiss() }
        })
        ft.addView(TextView(this).apply {
            text = tr("Use Color", "انتخاب رنگ"); setTextColor(Color.parseColor("#04120D")); textSize = 13.5f; setTypeface(null, Typeface.BOLD)
            setBackgroundResource(R.drawable.bg_btn_emerald); setPadding(dp(18), dp(9), dp(18), dp(9))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(10) }
            setOnClickListener {
                val typed = hexEt.text.toString().trim()
                val finalCol = try { Color.parseColor(typed) } catch (_: Exception) { Color.HSVToColor(hsv) }
                val finalHex = String.format(Locale.US, "#%06X", 0xFFFFFF and finalCol)
                d.dismiss()
                onPick(finalHex, saveCheck.isChecked)
            }
        })
        root.addView(ft)

        d.setContentView(root)
        val w = (resources.displayMetrics.widthPixels * 0.92f).toInt().coerceAtMost(dp(420))
        d.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(w, ViewGroup.LayoutParams.WRAP_CONTENT)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        d.show()
    }

    private class ColorWheelButtonView(context: Context) : View(context) {
        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.parseColor("#182420")
        }
        private val plusPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            strokeCap = Paint.Cap.ROUND
            style = Paint.Style.STROKE
        }
        private var lastW = 0

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val cx = w / 2f; val cy = h / 2f
            val sw = w * 0.11f
            ringPaint.strokeWidth = sw
            if (lastW != width) {
                lastW = width
                ringPaint.shader = SweepGradient(
                    cx, cy,
                    intArrayOf(Color.RED, Color.YELLOW, Color.GREEN, Color.CYAN, Color.BLUE, Color.MAGENTA, Color.RED),
                    null
                )
            }
            val r = (minOf(w, h) / 2f) - sw
            canvas.drawCircle(cx, cy, r, bgPaint)
            canvas.drawCircle(cx, cy, r, ringPaint)
            plusPaint.strokeWidth = sw * 0.75f
            val arm = r * 0.42f
            canvas.drawLine(cx - arm, cy, cx + arm, cy, plusPaint)
            canvas.drawLine(cx, cy - arm, cx, cy + arm, plusPaint)
        }
    }

    private class SatValSquareView(context: Context) : View(context) {
        var onChanged: ((Float, Float) -> Unit)? = null
        private var hue = 160f
        private var sat = 0.8f
        private var value = 0.8f

        private val rect = RectF()
        private val satPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val valPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 2.5f; color = Color.parseColor("#33FFFFFF")
        }
        private val thumbOuter = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 4.5f; color = Color.WHITE
        }
        private val thumbInner = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 2f; color = Color.parseColor("#AA000000")
        }

        fun setHsv(h: Float, s: Float, v: Float) {
            hue = h; sat = s.coerceIn(0f, 1f); value = v.coerceIn(0f, 1f)
            invalidate()
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (width <= 0 || height <= 0) return false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    sat = (event.x / width.toFloat()).coerceIn(0f, 1f)
                    value = (1f - (event.y / height.toFloat())).coerceIn(0f, 1f)
                    onChanged?.invoke(sat, value)
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> parent?.requestDisallowInterceptTouchEvent(false)
            }
            return super.onTouchEvent(event)
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            rect.set(0f, 0f, w, h)
            val corner = 24f
            val pureHue = Color.HSVToColor(floatArrayOf(hue, 1f, 1f))
            satPaint.shader = LinearGradient(0f, 0f, w, 0f, Color.WHITE, pureHue, Shader.TileMode.CLAMP)
            valPaint.shader = LinearGradient(0f, 0f, 0f, h, Color.TRANSPARENT, Color.BLACK, Shader.TileMode.CLAMP)
            canvas.drawRoundRect(rect, corner, corner, satPaint)
            canvas.drawRoundRect(rect, corner, corner, valPaint)
            canvas.drawRoundRect(rect, corner, corner, borderPaint)

            val tx = (sat * w).coerceIn(14f, w - 14f)
            val ty = ((1f - value) * h).coerceIn(14f, h - 14f)
            canvas.drawCircle(tx, ty, 14f, thumbInner)
            canvas.drawCircle(tx, ty, 12f, thumbOuter)
        }
    }

    private class HueSliderView(context: Context) : View(context) {
        var onHueChanged: ((Float) -> Unit)? = null
        private var hue = 160f
        private val rect = RectF()
        private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL; color = Color.WHITE
        }
        private val thumbStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 3f; color = Color.parseColor("#88000000")
        }
        private var lastW = 0

        fun setHue(h: Float) {
            hue = h.coerceIn(0f, 360f)
            invalidate()
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (width <= 0) return false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    hue = ((event.x / width.toFloat()).coerceIn(0f, 1f)) * 360f
                    onHueChanged?.invoke(hue)
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> parent?.requestDisallowInterceptTouchEvent(false)
            }
            return super.onTouchEvent(event)
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val padY = h * 0.22f
            rect.set(0f, padY, w, h - padY)
            if (lastW != width) {
                lastW = width
                barPaint.shader = LinearGradient(
                    0f, 0f, w, 0f,
                    intArrayOf(Color.RED, Color.YELLOW, Color.GREEN, Color.CYAN, Color.BLUE, Color.MAGENTA, Color.RED),
                    null, Shader.TileMode.CLAMP
                )
            }
            canvas.drawRoundRect(rect, rect.height() / 2f, rect.height() / 2f, barPaint)
            val r = h * 0.44f
            val tx = ((hue / 360f) * w).coerceIn(r, w - r)
            val cy = h / 2f
            canvas.drawCircle(tx, cy, r, thumbPaint)
            canvas.drawCircle(tx, cy, r, thumbStroke)
        }
    }

    private fun tr(en: String, fa: String): String = if (isFa) fa else en
    private fun dp(v: Int): Int = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()
}
