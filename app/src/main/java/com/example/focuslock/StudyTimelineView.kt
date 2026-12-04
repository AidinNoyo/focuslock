package com.example.focuslock

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import java.util.Calendar
import java.util.Locale

class StudyTimelineView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    data class Block(
        val label: String,
        val colorInt: Int,
        val startMin: Float,
        val endMin: Float,
        val timeRange: String,
        val durLabel: String
    )

    private var blocks: List<Block> = emptyList()
    private var startHour = 6
    private var endHour = 24
    private var showNowLine = false
    private var isFa = false
    private var emptyMsg = "No study sessions on this day"

    private val hourHeightPx = dp(48f)
    private val topPad = dp(14f)
    private val bottomPad = dp(18f)
    private val gutterW = dp(52f)

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#1FFFFFFF")
        strokeWidth = dp(1f)
        pathEffect = DashPathEffect(floatArrayOf(dp(5f), dp(5f)), 0f)
    }
    private val spinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#3310B981")
        strokeWidth = dp(2f)
    }
    private val hourTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#64748B")
        textSize = sp(11f)
        typeface = Typeface.MONOSPACE
    }
    private val boxFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val boxStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.3f)
    }
    private val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = sp(12.5f)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val metaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#CBD5E1")
        textSize = sp(10.5f)
    }
    private val nowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF34D399")
        strokeWidth = dp(1.8f)
    }
    private val emptyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#64748B")
        textSize = sp(13f)
        textAlign = Paint.Align.CENTER
    }
    private val rect = RectF()
    private val accentRect = RectF()

    fun setTimelineData(
        sessions: List<StudySession>,
        dayStartMillis: Long,
        full24h: Boolean,
        isToday: Boolean,
        persian: Boolean
    ) {
        isFa = persian
        showNowLine = isToday
        emptyMsg = if (persian) "در این روز جلسه‌ای ثبت نشده است" else "No study sessions recorded on this day"
        val dayEndMillis = dayStartMillis + 86_400_000L

        val parsed = sessions.mapNotNull { s ->
            val a = maxOf(s.startMillis, dayStartMillis)
            val b = minOf(s.endMillis, dayEndMillis)
            if (b <= a) return@mapNotNull null
            val c1 = Calendar.getInstance().apply { timeInMillis = a }
            val c2 = Calendar.getInstance().apply { timeInMillis = b }
            val sMin = c1.get(Calendar.HOUR_OF_DAY) * 60f + c1.get(Calendar.MINUTE) + c1.get(Calendar.SECOND) / 60f
            var eMin = c2.get(Calendar.HOUR_OF_DAY) * 60f + c2.get(Calendar.MINUTE) + c2.get(Calendar.SECOND) / 60f
            if (b >= dayEndMillis - 1000L) eMin = 1440f
            val col = try { Color.parseColor(s.colorHex) } catch (_: Exception) { Color.parseColor("#10B981") }
            val range = String.format(
                Locale.US, "%02d:%02d – %02d:%02d",
                c1.get(Calendar.HOUR_OF_DAY), c1.get(Calendar.MINUTE),
                if (eMin >= 1439.9f) 24 else c2.get(Calendar.HOUR_OF_DAY),
                if (eMin >= 1439.9f) 0 else c2.get(Calendar.HOUR_OF_DAY * 0 + Calendar.MINUTE)
            )
            Block(s.subjectName, col, sMin, eMin, range, StudyManager.formatDuration(b - a, persian))
        }
        blocks = parsed

        if (full24h) {
            startHour = 0; endHour = 24
        } else {
            val minH = parsed.minOfOrNull { (it.startMin / 60f).toInt() } ?: 7
            val maxH = parsed.maxOfOrNull { ((it.endMin / 60f).toInt() + 1) } ?: 22
            val nowH = if (isToday) Calendar.getInstance().get(Calendar.HOUR_OF_DAY) else 12
            startHour = minOf(7, minH, if (isToday) (nowH - 1).coerceAtLeast(0) else 7)
            endHour = maxOf(22, maxH, if (isToday) (nowH + 2).coerceAtMost(24) else 22)
        }
        requestLayout()
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val totalH = (topPad + (endHour - startHour) * hourHeightPx + bottomPad).toInt()
        setMeasuredDimension(w, totalH)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        if (w <= 0f) return
        val rtl = isFa || layoutDirection == LAYOUT_DIRECTION_RTL
        val trackLeft = if (rtl) dp(10f) else gutterW + dp(10f)
        val trackRight = if (rtl) w - gutterW - dp(10f) else w - dp(10f)
        val spineX = if (rtl) w - gutterW else gutterW

        canvas.drawLine(spineX, topPad, spineX, height - bottomPad, spinePaint)

        hourTextPaint.textAlign = if (rtl) Paint.Align.LEFT else Paint.Align.RIGHT
        val labelX = if (rtl) w - gutterW + dp(8f) else gutterW - dp(8f)

        for (h in startHour..endHour) {
            val y = topPad + (h - startHour) * hourHeightPx
            canvas.drawLine(trackLeft, y, trackRight, y, gridPaint)
            val txt = String.format(Locale.US, "%02d:00", h)
            canvas.drawText(txt, labelX, y + dp(4f), hourTextPaint)
        }

        val minHpx = dp(28f)
        val startOffsetMin = startHour * 60f
        val pxPerMin = hourHeightPx / 60f

        blocks.forEach { b ->
            val y1 = topPad + (b.startMin - startOffsetMin) * pxPerMin
            val rawY2 = topPad + (b.endMin - startOffsetMin) * pxPerMin
            val y2 = maxOf(rawY2, y1 + minHpx)

            rect.set(trackLeft + dp(4f), y1 + dp(1.5f), trackRight, y2 - dp(1.5f))
            val r = Color.red(b.colorInt); val g = Color.green(b.colorInt); val bl = Color.blue(b.colorInt)
            boxFillPaint.color = Color.argb(56, r, g, bl)
            boxStrokePaint.color = Color.argb(185, r, g, bl)
            accentPaint.color = b.colorInt

            val rad = dp(10f)
            canvas.drawRoundRect(rect, rad, rad, boxFillPaint)
            canvas.drawRoundRect(rect, rad, rad, boxStrokePaint)

            val barW = dp(4f)
            if (rtl) accentRect.set(rect.right - barW, rect.top + dp(3f), rect.right, rect.bottom - dp(3f))
            else accentRect.set(rect.left, rect.top + dp(3f), rect.left + barW, rect.bottom - dp(3f))
            canvas.drawRoundRect(accentRect, dp(4f), dp(4f), accentPaint)

            // Timeline dot on spine
            canvas.drawCircle(spineX, (y1 + y2) / 2f, dp(4f), accentPaint)

            val boxH = rect.height()
            titlePaint.textAlign = if (rtl) Paint.Align.RIGHT else Paint.Align.LEFT
            metaPaint.textAlign = if (rtl) Paint.Align.RIGHT else Paint.Align.LEFT
            val textX = if (rtl) rect.right - dp(12f) else rect.left + dp(12f)

            if (boxH >= dp(44f)) {
                canvas.drawText(b.label, textX, rect.top + dp(18f), titlePaint)
                canvas.drawText("${b.timeRange}  •  ${b.durLabel}", textX, rect.top + dp(34f), metaPaint)
            } else {
                canvas.drawText("${b.label} (${b.durLabel})  •  ${b.timeRange}", textX, rect.centerY() + dp(4f), titlePaint)
            }
        }

        if (blocks.isEmpty()) {
            canvas.drawText(emptyMsg, (trackLeft + trackRight) / 2f, topPad + dp(60f), emptyPaint)
        }

        if (showNowLine) {
            val now = Calendar.getInstance()
            val nowMin = now.get(Calendar.HOUR_OF_DAY) * 60f + now.get(Calendar.MINUTE)
            if (nowMin >= startOffsetMin && nowMin <= endHour * 60f) {
                val ny = topPad + (nowMin - startOffsetMin) * pxPerMin
                canvas.drawLine(spineX, ny, if (rtl) trackLeft else trackRight, ny, nowPaint)
                canvas.drawCircle(spineX, ny, dp(4.5f), nowPaint)
            }
        }
    }

    private fun dp(v: Float): Float = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)
    private fun sp(v: Float): Float = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)
}
