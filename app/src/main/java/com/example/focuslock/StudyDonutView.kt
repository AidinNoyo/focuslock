package com.example.focuslock

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import android.view.animation.DecelerateInterpolator

class StudyDonutView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    data class Slice(val label: String, val colorInt: Int, val millis: Long)

    private var slices: List<Slice> = emptyList()
    private var centerText = "0m"
    private var subText = "Study"
    private var animFraction = 1f
    private var hasLoadedOnce = false
    private var animator: ValueAnimator? = null

    private val rect = RectF()
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.parseColor("#1AFFFFFF")
    }
    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.BUTT
    }
    private val valPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#94A3B8")
        textAlign = Paint.Align.CENTER
    }

    fun setData(newSlices: List<Slice>, totalLabel: String, subtitle: String) {
        val filtered = newSlices.filter { it.millis > 0L }
        val sameStructure = filtered.size == slices.size &&
            filtered.zip(slices).all { (a, b) -> a.label == b.label && a.colorInt == b.colorInt }

        centerText = totalLabel
        subText = subtitle
        slices = filtered

        if (!hasLoadedOnce) {
            hasLoadedOnce = true
            animFraction = 0f
            animator?.cancel()
            animator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 560L
                interpolator = DecelerateInterpolator()
                addUpdateListener {
                    animFraction = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
            return
        }

        // After first load: no replay animation — only quiet redraw
        animFraction = 1f
        animator?.cancel()
        invalidate()
        // sameStructure unused but kept for future morph if needed
        if (!sameStructure) {
            // still no intro animation; just draw new slices fully
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val size = minOf(width, height).toFloat()
        if (size <= 0f) return
        val stroke = size * 0.135f
        bgPaint.strokeWidth = stroke
        arcPaint.strokeWidth = stroke

        val pad = stroke * 0.7f
        val left = (width - size) / 2f + pad
        val top = (height - size) / 2f + pad
        rect.set(left, top, left + size - pad * 2f, top + size - pad * 2f)

        canvas.drawArc(rect, 0f, 360f, false, bgPaint)

        val total = slices.sumOf { it.millis }.toFloat()
        if (total > 0f) {
            val gap = if (slices.size > 1) 3f else 0f
            var start = -90f
            slices.forEach { s ->
                val fullSweep = (s.millis / total) * 360f * animFraction
                val drawSweep = (fullSweep - gap).coerceAtLeast(1.2f)
                arcPaint.color = s.colorInt
                canvas.drawArc(rect, start + gap / 2f, drawSweep, false, arcPaint)
                start += fullSweep
            }
        }

        val cx = width / 2f
        val cy = height / 2f
        valPaint.textSize = size * 0.13f
        subPaint.textSize = size * 0.07f
        canvas.drawText(centerText, cx, cy + valPaint.textSize * 0.18f, valPaint)
        canvas.drawText(subText, cx, cy + valPaint.textSize * 0.65f, subPaint)
    }
}
