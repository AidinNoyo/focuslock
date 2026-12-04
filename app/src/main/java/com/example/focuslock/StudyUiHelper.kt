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

    private var dropdownOpen = false

    fun bindDashboardSelector(
        activity: Activity,
        container: LinearLayout?,
        chipsRow: LinearLayout?,
        tvHint: TextView?
    ) {
        if (container == null || chipsRow == null) return
        val isFa = StudyManager.isPersian(activity)
        val enabled = StudyManager.isStudyModeEnabled(activity)
        if (!enabled) {
            container.visibility = View.GONE
            chipsRow.visibility = View.GONE
            dropdownOpen = false
            return
        }
        container.visibility = View.VISIBLE
        container.layoutDirection = if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR

        val subjects = StudyManager.getSubjects(activity)
        val selectedId = StudyManager.getSelectedSubjectId(activity)
        val running = StudyManager.isFocusRunning(activity)
        val selectedName = subjects.firstOrNull { it.id == selectedId }?.name
        val selectedColor = subjects.firstOrNull { it.id == selectedId }?.colorHex ?: "#64748B"

        tvHint?.text = when {
            running -> if (isFa) "در حال مطالعه: ${selectedName ?: "بدون درس"}" else "Studying: ${selectedName ?: "None"}"
            selectedName != null -> selectedName
            else -> if (isFa) "انتخاب درس (اختیاری)" else "Study Subject (optional)"
        }
        tvHint?.setTextColor(Color.parseColor(if (selectedId != null) "#ECFDF5" else "#94A3B8"))

        container.findViewById<View?>(R.id.studyDropdownDot)?.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(try { Color.parseColor(selectedColor) } catch (_: Exception) { Color.parseColor("#64748B") })
        }

        val chevron = container.findViewById<TextView?>(R.id.studyDropdownChevron)
        chevron?.text = if (dropdownOpen) "▼" else "▲"
        chevron?.setTextColor(Color.parseColor("#34D399"))

        chipsRow.removeAllViews()
        chipsRow.orientation = LinearLayout.VERTICAL

        if (subjects.isEmpty()) {
            chipsRow.addView(buildDropdownItem(activity, if (isFa) "+ افزودن درس در Study" else "+ Add subjects in Study →", "#34D399", false, false) {
                activity.startActivity(Intent(activity, StudyActivity::class.java))
                activity.overridePendingTransition(R.anim.slide_in_right, R.anim.slide_out_left)
            })
        } else {
            chipsRow.addView(buildDropdownItem(activity, if (isFa) "هیچکدام" else "None", "#64748B", selectedId == null, running) {
                StudyManager.setSelectedSubjectId(activity, null)
                dropdownOpen = false
                bindDashboardSelector(activity, container, chipsRow, tvHint)
            })
            subjects.forEach { subj ->
                chipsRow.addView(buildDropdownItem(activity, subj.name, subj.colorHex, selectedId == subj.id, running) {
                    StudyManager.setSelectedSubjectId(activity, subj.id)
                    dropdownOpen = false
                    bindDashboardSelector(activity, container, chipsRow, tvHint)
                })
            }
        }

        chipsRow.visibility = if (dropdownOpen) View.VISIBLE else View.GONE

        container.findViewById<View?>(R.id.studyDropdownTrigger)?.setOnClickListener {
            if (running) return@setOnClickListener
            dropdownOpen = !dropdownOpen
            chipsRow.visibility = if (dropdownOpen) View.VISIBLE else View.GONE
            chevron?.text = if (dropdownOpen) "▼" else "▲"
        }
    }

    private fun buildDropdownItem(
        c: Context, label: String, colorHex: String, selected: Boolean, locked: Boolean, onClick: () -> Unit
    ): View {
        val col = try { Color.parseColor(colorHex) } catch (_: Exception) { Color.parseColor("#10B981") }
        val r = Color.red(col); val g = Color.green(col); val b = Color.blue(col)
        val bg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(c, 10).toFloat()
            setColor(if (selected) Color.argb(55, r, g, b) else Color.parseColor("#2209120F"))
            setStroke(dp(c, if (selected) 1 else 0), if (selected) col else Color.TRANSPARENT)
        }
        return LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = bg
            alpha = if (locked && !selected) 0.45f else 1f
            setPadding(dp(c, 12), dp(c, 10), dp(c, 12), dp(c, 10))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(c, 4) }
            addView(View(c).apply {
                layoutParams = LinearLayout.LayoutParams(dp(c, 9), dp(c, 9)).apply { marginEnd = dp(c, 10) }
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(col) }
            })
            addView(TextView(c).apply {
                text = label
                setTextColor(if (selected) Color.WHITE else Color.parseColor("#CBD5E1"))
                textSize = 13f
                setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
            })
            if (!locked) setOnClickListener { onClick() }
        }
    }

    private fun dp(c: Context, v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), c.resources.displayMetrics).toInt()
}
