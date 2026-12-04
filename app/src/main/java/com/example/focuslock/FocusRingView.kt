package com.example.focuslock

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.util.AttributeSet
import android.view.View
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

class FocusRingView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var progress: Float = 1f
        set(value) {
            field = value.coerceIn(0f, 1f)
            invalidate()
        }

    var isActive: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    var isStopwatchMode: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    var stopwatchStartMillis: Long = 0L

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 16f
        color = Color.parseColor("#1A10B981")
    }

    private val outerHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 28f
        strokeCap = Paint.Cap.ROUND
        color = Color.parseColor("#2E10B981")
    }

    private val progressPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 16f
        strokeCap = Paint.Cap.ROUND
    }

    private val tipGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#7334D399")
    }

    private val tipCorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#ECFDF5")
    }

    private val arcRect = RectF()

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val cx = w / 2f
        val cy = h / 2f
        val r = min(w, h) / 2f
        if (r <= 0f) return

        glowPaint.shader = RadialGradient(
            cx,
            cy,
            r,
            intArrayOf(
                Color.parseColor("#3310B981"),
                Color.parseColor("#1210B981"),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.65f, 1f),
            Shader.TileMode.CLAMP
        )

        progressPaint.shader = SweepGradient(
            cx,
            cy,
            intArrayOf(
                Color.parseColor("#059669"),
                Color.parseColor("#10B981"),
                Color.parseColor("#6EE7B7"),
                Color.parseColor("#059669")
            ),
            null
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val radius = min(width, height) / 2f - 24f
        if (radius <= 0f) return

        canvas.drawCircle(cx, cy, radius + 14f, glowPaint)
        arcRect.set(cx - radius, cy - radius, cx + radius, cy + radius)
        canvas.drawOval(arcRect, trackPaint)

        if (isActive && isStopwatchMode) {
            // چرخه ۳۰ ثانیه‌ای: ۱۵ ثانیه پر شدن از -90، ۱۵ ثانیه خالی شدن از همان نقطه -90
            val elapsed = (System.currentTimeMillis() - stopwatchStartMillis).coerceAtLeast(0L)
            val cycleMs = 30_000L
            val pos = (elapsed % cycleMs).toFloat() / cycleMs.toFloat() // 0..1

            val startAngle: Float
            val sweepAngle: Float
            val tipDeg: Float

            if (pos < 0.5f) {
                val fillFraction = pos * 2f // 0 -> 1
                startAngle = -90f
                sweepAngle = 360f * fillFraction
                tipDeg = startAngle + sweepAngle
            } else {
                val emptyFraction = (pos - 0.5f) * 2f // 0 -> 1
                startAngle = -90f + (360f * emptyFraction)
                sweepAngle = 360f * (1f - emptyFraction)
                tipDeg = startAngle
            }

            if (sweepAngle > 0.5f) {
                canvas.drawArc(arcRect, startAngle, sweepAngle, false, outerHaloPaint)
                canvas.drawArc(arcRect, startAngle, sweepAngle, false, progressPaint)
            }

            val rad = Math.toRadians(tipDeg.toDouble())
            val tipX = cx + (radius * cos(rad)).toFloat()
            val tipY = cy + (radius * sin(rad)).toFloat()
            canvas.drawCircle(tipX, tipY, 13f, tipGlowPaint)
            canvas.drawCircle(tipX, tipY, 6f, tipCorePaint)

            postInvalidateOnAnimation()
        } else {
            val sweep = 360f * progress
            if (sweep > 0.5f) {
                if (isActive) {
                    canvas.drawArc(arcRect, -90f, sweep, false, outerHaloPaint)
                }
                canvas.drawArc(arcRect, -90f, sweep, false, progressPaint)

                if (isActive && sweep < 359.5f) {
                    val tipDeg = -90f + sweep
                    val rad = Math.toRadians(tipDeg.toDouble())
                    val tipX = cx + (radius * cos(rad)).toFloat()
                    val tipY = cy + (radius * sin(rad)).toFloat()
                    canvas.drawCircle(tipX, tipY, 12f, tipGlowPaint)
                    canvas.drawCircle(tipX, tipY, 5.5f, tipCorePaint)
                }
            }
        }
    }
}
