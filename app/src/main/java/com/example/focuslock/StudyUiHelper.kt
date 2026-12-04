package com.example.focuslock

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView

object StudyUiHelper {

    fun bindDashboardSelector(activity: Activity, container: LinearLayout?, chipsRow: LinearLayout?, tvHint: TextView?) {
        if (container == null || chipsRow == null) return
        val isFa = StudyManager.isPersian(activity)
        val enabled = StudyManager.isStudyModeEnabled(activity)
        if (!enabled) {
            container.visibility = View.GONE
            return
        }
        container.visibility = View.VISIBLE
        container.layoutDirection = if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR

        val subjects = StudyManager.getSubjects(activity)
        val selectedId = StudyManager.getSelectedSubjectId(activity)
        val running = StudyManager.isFocusRunning(activity)

        tvHint?.text = if (running) {
            val activeName = subjects.firstOrNull { it.id == selectedId }?.name ?: if (isFa) "بدون درس" else "None"
            if (isFa) "در حال مطالعه: $activeName" else "Studying: $activeName"
        } else {
            if (isFa) "انتخاب درس برای ثبت در تایم‌لاین (اختیاری):" else "Study Subject (optional):"
        }

        chipsRow.removeAllViews()

        if (subjects.isEmpty()) {
            val addChip = TextView(activity).apply {
                text = if (isFa) "+ افزودن درس در بخش Study" else "+ Add subjects in Study →"
                setTextColor(Color.parseColor("#34D399"))
                textSize = 12f
                setTypeface(null, Typeface.BOLD)
                setBackgroundResource(R.drawable.bg_chip)
                setPadding(dp(activity, 12), dp(activity, 7), dp(activity, 12), dp(activity, 7))
                setOnClickListener {
                    activity.startActivity(Intent(activity, StudyActivity::class.java))
                    activity.overridePendingTransition(R.anim.slide_in_right, R.anim.slide_out_left)
                }
            }
            chipsRow.addView(addChip)
            return
        }

        // "None" chip (optional choice)
        chipsRow.addView(buildSubjectChip(
            activity,
            label = if (isFa) "هیچکدام" else "None",
            colorHex = "#64748B",
            selected = selectedId == null,
            locked = running
        ) {
            StudyManager.setSelectedSubjectId(activity, null)
            bindDashboardSelector(activity, container, chipsRow, tvHint)
        })

        subjects.forEach { subj ->
            chipsRow.addView(buildSubjectChip(
                activity,
                label = subj.name,
                colorHex = subj.colorHex,
                selected = selectedId == subj.id,
                locked = running
            ) {
                StudyManager.setSelectedSubjectId(activity, subj.id)
                bindDashboardSelector(activity, container, chipsRow, tvHint)
            })
        }
    }

    private fun buildSubjectChip(
        c: Context, label: String, colorHex: String, selected: Boolean, locked: Boolean, onClick: () -> Unit
    ): View {
        val col = try { Color.parseColor(colorHex) } catch (_: Exception) { Color.parseColor("#10B981") }
        val r = Color.red(col); val g = Color.green(col); val b = Color.blue(col)
        val bg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(c, 99).toFloat()
            setColor(if (selected) Color.argb(65, r, g, b) else Color.parseColor("#9909120F"))
            setStroke(dp(c, if (selected) 2 else 1), if (selected) col else Color.parseColor("#33FFFFFF"))
        }
        return LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = bg
            alpha = if (locked && !selected) 0.5f else 1f
            setPadding(dp(c, 11), dp(c, 6), dp(c, 12), dp(c, 6))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(c, 7)
            }
            addView(View(c).apply {
                layoutParams = LinearLayout.LayoutParams(dp(c, 9), dp(c, 9)).apply { marginEnd = dp(c, 6) }
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(col) }
            })
            addView(TextView(c).apply {
                text = label
                setTextColor(if (selected) Color.WHITE else Color.parseColor("#CBD5E1"))
                textSize = 12f
                setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
            })
            if (!locked) setOnClickListener { onClick() }
        }
    }

    private fun dp(c: Context, v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), c.resources.displayMetrics).toInt()
}
