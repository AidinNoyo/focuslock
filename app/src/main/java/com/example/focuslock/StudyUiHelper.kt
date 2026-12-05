package com.example.focuslock

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.TextView

object StudyUiHelper {

    private var popup: PopupWindow? = null

    fun bindDashboardSelector(
        activity: Activity,
        container: LinearLayout?,
        chipsRow: LinearLayout?,
        tvHint: TextView?
    ) {
        if (container == null) return
        val isFa = StudyManager.isPersian(activity)
        val enabled = StudyManager.isStudyModeEnabled(activity)
        if (!enabled) {
            container.visibility = View.GONE
            dismissPopup()
            return
        }
        container.visibility = View.VISIBLE
        container.layoutDirection = if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR

        chipsRow?.visibility = View.GONE
        chipsRow?.removeAllViews()

        val subjects = StudyManager.getSubjects(activity)
        val selectedId = StudyManager.getSelectedSubjectId(activity)
        val running = StudyManager.isFocusRunning(activity)
        val onBreak = running && StudyManager.isBreakActive(activity)
        val selected = subjects.firstOrNull { it.id == selectedId }
        val selectedColor = if (onBreak) "#64748B" else (selected?.colorHex ?: "#64748B")

        tvHint?.text = when {
            onBreak -> if (isFa) "استراحت: ${selected?.name ?: "بدون درس"}" else "On Break: ${selected?.name ?: "None"}"
            running -> if (isFa) "در حال مطالعه: ${selected?.name ?: "بدون درس"}" else "Studying: ${selected?.name ?: "None"}"
            selected != null -> selected.name
            else -> if (isFa) "انتخاب درس (اختیاری)" else "Study Subject (optional)"
        }
        tvHint?.setTextColor(
            Color.parseColor(
                when {
                    onBreak -> "#94A3B8"
                    selectedId != null -> "#ECFDF5"
                    else -> "#94A3B8"
                }
            )
        )

        container.findViewById<View?>(R.id.studyDropdownDot)?.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(try { Color.parseColor(selectedColor) } catch (_: Exception) { Color.parseColor("#64748B") })
        }
        container.findViewById<TextView?>(R.id.studyDropdownChevron)?.apply {
            text = "▲"
            setTextColor(Color.parseColor(if (onBreak) "#94A3B8" else "#34D399"))
        }

        val trigger = container.findViewById<View?>(R.id.studyDropdownTrigger) ?: container
        trigger.setOnClickListener {
            if (running) return@setOnClickListener
            if (popup?.isShowing == true) {
                dismissPopup()
            } else {
                showUpwardPopup(activity, trigger, container, chipsRow, tvHint, isFa)
            }
        }
    }

    private fun showUpwardPopup(
        activity: Activity,
        anchor: View,
        container: LinearLayout?,
        chipsRow: LinearLayout?,
        tvHint: TextView?,
        isFa: Boolean
    ) {
        dismissPopup()
        val subjects = StudyManager.getSubjects(activity)
        val selectedId = StudyManager.getSelectedSubjectId(activity)

        val list = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(activity, 8), dp(activity, 8), dp(activity, 8), dp(activity, 8))
            layoutDirection = if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        }

        fun addItem(label: String, colorHex: String, selected: Boolean, onClick: () -> Unit) {
            list.addView(buildDropdownItem(activity, label, colorHex, selected, false, onClick))
        }

        if (subjects.isEmpty()) {
            addItem(if (isFa) "+ افزودن درس در Study" else "+ Add subjects in Study →", "#34D399", false) {
                dismissPopup()
                activity.startActivity(Intent(activity, StudyActivity::class.java))
                activity.overridePendingTransition(R.anim.slide_in_right, R.anim.slide_out_left)
            }
        } else {
            addItem(if (isFa) "هیچکدام" else "None", "#64748B", selectedId == null) {
                StudyManager.setSelectedSubjectId(activity, null)
                dismissPopup()
                bindDashboardSelector(activity, container, chipsRow, tvHint)
            }
            subjects.forEach { subj ->
                addItem(subj.name, subj.colorHex, selectedId == subj.id) {
                    StudyManager.setSelectedSubjectId(activity, subj.id)
                    dismissPopup()
                    bindDashboardSelector(activity, container, chipsRow, tvHint)
                }
            }
        }

        val scroll = ScrollView(activity).apply {
            isVerticalScrollBarEnabled = false
            addView(list)
        }
        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(activity, 14).toFloat()
                setColor(Color.parseColor("#F00B1411"))
                setStroke(dp(activity, 1), Color.parseColor("#5534D399"))
            }
            elevation = dp(activity, 12).toFloat()
            addView(scroll)
        }

        val width = anchor.width.coerceAtLeast(dp(activity, 220))
        card.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(dp(activity, 280), View.MeasureSpec.AT_MOST)
        )
        val popH = card.measuredHeight
        val popW = width

        val pw = PopupWindow(card, popW, popH, true).apply {
            isOutsideTouchable = true
            isFocusable = true
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            elevation = dp(activity, 16).toFloat()
            setOnDismissListener { popup = null }
        }
        popup = pw

        val yOff = -(popH + anchor.height + dp(activity, 6))
        pw.showAsDropDown(anchor, 0, yOff, Gravity.TOP or Gravity.START)

        card.alpha = 0f
        card.translationY = dp(activity, 16).toFloat()
        card.scaleY = 0.92f
        card.pivotY = popH.toFloat()
        card.animate()
            .alpha(1f)
            .translationY(0f)
            .scaleY(1f)
            .setDuration(180L)
            .setInterpolator(DecelerateInterpolator())
            .start()
    }

    fun dismissPopup() {
        try { popup?.dismiss() } catch (_: Exception) {}
        popup = null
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
            setPadding(dp(c, 12), dp(c, 11), dp(c, 12), dp(c, 11))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(c, 3) }
            addView(View(c).apply {
                layoutParams = LinearLayout.LayoutParams(dp(c, 9), dp(c, 9)).apply { marginEnd = dp(c, 10) }
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(col) }
            })
            addView(TextView(c).apply {
                text = label
                setTextColor(if (selected) Color.WHITE else Color.parseColor("#CBD5E1"))
                textSize = 13.5f
                setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
            })
            if (!locked) setOnClickListener { onClick() }
        }
    }

    private fun dp(c: Context, v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), c.resources.displayMetrics).toInt()
}
