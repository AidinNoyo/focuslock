package com.example.focuslock

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import kotlin.math.min

data class UsageChartSegment(
    val label: String,
    val millis: Long,
    val color: Int
)

class UsageChartView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var segments: List<UsageChartSegment> = emptyList()
        set(value) {
            field = value
            invalidate()
        }

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 28f
        color = Color.parseColor("#1A10B981")
    }

    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 28f
        strokeCap = Paint.Cap.BUTT
    }

    private val rect = RectF()

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val cx = w / 2f
        val cy = h / 2f
        val r = min(w, h) / 2f
        if (r > 0f) {
            glowPaint.shader = RadialGradient(
                cx, cy, r,
                intArrayOf(
                    Color.parseColor("#2E10B981"),
                    Color.parseColor("#0D10B981"),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.7f, 1f),
                Shader.TileMode.CLAMP
            )
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val radius = min(width, height) / 2f - 26f
        if (radius <= 0f) return

        canvas.drawCircle(cx, cy, radius + 16f, glowPaint)
        rect.set(cx - radius, cy - radius, cx + radius, cy + radius)
        canvas.drawOval(rect, trackPaint)

        val total = segments.sumOf { it.millis }.toFloat()
        if (total <= 0f) return

        var startAngle = -90f
        val gap = if (segments.size > 1) 2.5f else 0f

        segments.forEach { seg ->
            val sweep = ((seg.millis / total) * 360f - gap).coerceAtLeast(1.5f)
            arcPaint.color = seg.color
            canvas.drawArc(rect, startAngle, sweep, false, arcPaint)
            startAngle += (seg.millis / total) * 360f
        }
    }
}
