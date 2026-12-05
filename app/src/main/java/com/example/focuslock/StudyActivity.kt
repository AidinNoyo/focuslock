package com.example.focuslock

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.animation.OvershootInterpolator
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

class StudyActivity : Activity() {

    private var isFa = false
    private var rangeMode = 0
    private var dayOffset = 0
    private var full24h = false

    private lateinit var toggleTrack: FrameLayout
    private lateinit var toggleThumb: View
    private lateinit var donutView: StudyDonutView
    private lateinit var legendContainer: LinearLayout
    private lateinit var timelineView: StudyTimelineView
    private lateinit var daySessionsList: LinearLayout

    private val liveHandler = Handler(Looper.getMainLooper())
    private val liveTick = object : Runnable {
        override fun run() {
            updateTodayPill()
            renderDonut()
            if (dayOffset == 0) renderTimeline()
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

        toggleTrack.setOnClickListener {
            val next = !StudyManager.isStudyModeEnabled(this)
            StudyManager.setStudyModeEnabled(this, next)
            if (FocusStateManager.isRunning(this)) {
                if (next) StudyManager.beginActiveSessionIfIdle(this)
                try {
                    startService(Intent(this, FocusTimerService::class.java).setAction(FocusTimerService.ACTION_REFRESH))
                } catch (_: Exception) {}
            }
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
        refreshAll()
    }

    override fun onResume() {
        super.onResume()
        refreshAll()
        liveHandler.removeCallbacks(liveTick)
        liveHandler.post(liveTick)
    }

    override fun onPause() {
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

    private fun refreshAll() {
        isFa = StudyManager.isPersian(this)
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
        timelineView.setTimelineData(daySessions, dayStart, full24h, dayOffset == 0, isFa)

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
            row.addView(TextView(this).apply {
                text = "${s.subjectName}$liveTag  ·  ${tFmt.format(Date(s.startMillis))}–$endLabel  ($durText)"
                setTextColor(if (s.isLive) Color.parseColor("#34D399") else Color.parseColor("#CBD5E1"))
                textSize = 12f
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            if (!s.isLive) {
                row.addView(ImageView(this).apply {
                    setImageResource(R.drawable.ic_trash)
                    setPadding(dp(6), dp(6), dp(6), dp(6))
                    layoutParams = LinearLayout.LayoutParams(dp(28), dp(28))
                    setOnClickListener { StudyManager.deleteSession(this@StudyActivity, s.id); refreshAll() }
                })
            }
            daySessionsList.addView(row)
        }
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
            text = tr("Add, edit or remove study subjects", "افزودن، ویرایش یا حذف درس‌ها")
            setTextColor(Color.parseColor("#94A3B8")); textSize = 12f
            setPadding(0, dp(4), 0, dp(12))
        })

        val listHost = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(320))
            addView(listHost)
        }
        root.addView(scroll)

        fun rebuildList() {
            listHost.removeAllViews()
            val subjects = StudyManager.getSubjects(this)
            val sessions = StudyManager.getSessionsWithLive(this)
            if (subjects.isEmpty()) {
                listHost.addView(TextView(this).apply {
                    text = tr("No subjects yet.", "هنوز درسی ندارید.")
                    setTextColor(Color.parseColor("#64748B")); textSize = 13f; setPadding(dp(4), dp(12), dp(4), dp(12))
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
                textCol.addView(TextView(this).apply { text = subj.name; setTextColor(Color.WHITE); textSize = 14.5f; setTypeface(null, Typeface.BOLD) })
                textCol.addView(TextView(this).apply {
                    text = StudyManager.formatDuration(totalMs, isFa)
                    setTextColor(Color.parseColor("#94A3B8")); textSize = 11.5f
                })
                row.addView(textCol)
                row.addView(ImageView(this).apply {
                    setImageResource(R.drawable.ic_edit); setPadding(dp(8), dp(8), dp(8), dp(8))
                    layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
                    setOnClickListener { showSubjectEditDialog(subj) { rebuildList(); refreshAll() } }
                })
                row.addView(ImageView(this).apply {
                    setImageResource(R.drawable.ic_trash); setPadding(dp(8), dp(8), dp(8), dp(8))
                    layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
                    setOnClickListener {
                        StudyManager.saveSubjects(this@StudyActivity, StudyManager.getSubjects(this@StudyActivity).filterNot { it.id == subj.id })
                        rebuildList(); refreshAll()
                    }
                })
                listHost.addView(row)
            }
        }
        rebuildList()

        val addBtn = TextView(this).apply {
            text = tr("+ Add Subject", "+ افزودن درس")
            setTextColor(Color.parseColor("#04120D")); textSize = 14f; setTypeface(null, Typeface.BOLD)
            setBackgroundResource(R.drawable.bg_btn_emerald)
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(12), dp(16), dp(12))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) }
            setOnClickListener { showSubjectEditDialog(null) { rebuildList(); refreshAll() } }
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

    private fun showSubjectEditDialog(existing: StudySubject?, onDone: () -> Unit) {
        val d = Dialog(this)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        var chosenColor = existing?.colorHex ?: StudyManager.COLOR_PALETTE.first()
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_glass_dialog)
            setPadding(dp(18), dp(18), dp(18), dp(18))
            layoutDirection = if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        }
        card.addView(TextView(this).apply {
            text = if (existing != null) tr("Edit Subject", "ویرایش درس") else tr("New Subject", "درس جدید")
            setTextColor(Color.WHITE); textSize = 18f; setTypeface(null, Typeface.BOLD)
        })
        val et = EditText(this).apply {
            setText(existing?.name ?: ""); hint = tr("e.g. Physics, Math", "مثلاً فیزیک، ریاضی")
            setHintTextColor(Color.parseColor("#64748B")); setTextColor(Color.WHITE); textSize = 14f; isSingleLine = true
            setBackgroundResource(R.drawable.bg_search_bar)
            setPadding(dp(12), dp(11), dp(12), dp(11))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) }
        }
        card.addView(et)
        card.addView(TextView(this).apply {
            text = tr("Color", "رنگ")
            setTextColor(Color.parseColor("#94A3B8")); textSize = 12f
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(14); bottomMargin = dp(8) }
        })
        val swatchRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val swatchViews = mutableMapOf<String, FrameLayout>()
        fun syncSwatches() {
            swatchViews.forEach { (hex, wrap) ->
                wrap.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL; setColor(Color.parseColor(hex))
                    setStroke(dp(if (hex == chosenColor) 3 else 0), Color.WHITE)
                }
            }
        }
        StudyManager.COLOR_PALETTE.forEach { hex ->
            val sw = FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(30), dp(30)).apply { marginEnd = dp(8) }
                setOnClickListener { chosenColor = hex; syncSwatches() }
            }
            swatchViews[hex] = sw; swatchRow.addView(sw)
        }
        syncSwatches(); card.addView(swatchRow)

        val ft = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(18) }
        }
        ft.addView(TextView(this).apply {
            text = tr("Cancel", "انصراف"); setTextColor(Color.parseColor("#CBD5E1")); textSize = 13.5f; setTypeface(null, Typeface.BOLD)
            setBackgroundResource(R.drawable.bg_chip); setPadding(dp(16), dp(9), dp(16), dp(9)); setOnClickListener { d.dismiss() }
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
                val list = StudyManager.getSubjects(this@StudyActivity).toMutableList()
                val item = StudySubject(existing?.id ?: UUID.randomUUID().toString(), nm, chosenColor)
                val idx = list.indexOfFirst { it.id == item.id }
                if (idx >= 0) list[idx] = item else list.add(item)
                StudyManager.saveSubjects(this@StudyActivity, list)
                if (StudyManager.getSelectedSubjectId(this@StudyActivity) == null) StudyManager.setSelectedSubjectId(this@StudyActivity, item.id)
                d.dismiss(); onDone()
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

    private fun tr(en: String, fa: String): String = if (isFa) fa else en
    private fun dp(v: Int): Int = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()
}
