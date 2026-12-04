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
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.widget.OverScroller
import java.util.Calendar
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

class StudyTimelineView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    data class Block(
        val subjectId: String,
        val label: String,
        val colorInt: Int,
        val startMin: Float,
        val endMin: Float,
        val timeRange: String,
        val durLabel: String,
        val isLive: Boolean,
        var col: Int = 0
    )

    private var blocks: List<Block> = emptyList()
    /** Ordered subject columns (stable X position per subject). */
    private var columns: List<Pair<String, String>> = emptyList() // id to name
    private var dayStartHour = 0
    private var dayEndHour = 24
    private var showNowLine = false
    private var isFa = false
    private var emptyMsg = "No sessions"

    private var hourHeightPx = dp(40f)
    private val minHourH = dp(22f)
    private val maxHourH = dp(88f)
    private var scrollY = 0f
    private val topPad = dp(12f)
    private val bottomPad = dp(16f)
    private val gutterW = dp(36f)
    private val colGap = dp(3f)
    private val colW = dp(28f) // NARROW fixed width per subject

    private val scroller = OverScroller(context)
    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            val focusY = detector.focusY
            val oldH = hourHeightPx
            hourHeightPx = (hourHeightPx * detector.scaleFactor).coerceIn(minHourH, maxHourH)
            scrollY = (scrollY + focusY) * (hourHeightPx / oldH) - focusY
            clampScroll(); invalidate(); return true
        }
    })
    private val gestureDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean { scroller.forceFinished(true); return true }
        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            scrollY += dy; clampScroll(); invalidate(); return true
        }
        override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
            scroller.fling(0, scrollY.toInt(), 0, -vy.toInt(), 0, 0, 0, maxScroll().toInt())
            postInvalidateOnAnimation(); return true
        }
        override fun onDoubleTap(e: MotionEvent): Boolean {
            hourHeightPx = if (hourHeightPx < dp(48f)) dp(60f) else dp(34f)
            clampScroll(); invalidate(); return true
        }
    })

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#14FFFFFF"); strokeWidth = dp(1f)
        pathEffect = DashPathEffect(floatArrayOf(dp(4f), dp(6f)), 0f)
    }
    private val hourTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#64748B"); textSize = sp(10f); typeface = Typeface.MONOSPACE
    }
    private val boxFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val headerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#94A3B8"); textSize = sp(9f)
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val nowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#34D399"); strokeWidth = dp(1.8f)
    }
    private val emptyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#64748B"); textSize = sp(13f); textAlign = Paint.Align.CENTER
    }
    private val rect = RectF()

    fun setTimelineData(
        sessions: List<StudySession>,
        dayStartMillis: Long,
        full24h: Boolean,
        isToday: Boolean,
        persian: Boolean
    ) {
        isFa = persian
        showNowLine = isToday
        emptyMsg = if (persian) "جلسه‌ای ثبت نشده" else "No sessions this day"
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
            val solid = Color.rgb(Color.red(col), Color.green(col), Color.blue(col))
            val eh = if (eMin >= 1439.9f) 24 else c2.get(Calendar.HOUR_OF_DAY)
            val em = if (eMin >= 1439.9f) 0 else c2.get(Calendar.MINUTE)
            val range = String.format(Locale.US, "%02d:%02d–%02d:%02d",
                c1.get(Calendar.HOUR_OF_DAY), c1.get(Calendar.MINUTE), eh, em)
            Block(
                subjectId = s.subjectId,
                label = s.subjectName,
                colorInt = solid,
                startMin = sMin,
                endMin = eMin,
                timeRange = range,
                durLabel = StudyManager.formatDuration(b - a, persian),
                isLive = s.isLive
            )
        }

        // Stable X column per subject (not per-overlap lane)
        val order = LinkedHashMap<String, String>()
        parsed.sortedBy { it.startMin }.forEach { b ->
            if (!order.containsKey(b.subjectId)) order[b.subjectId] = b.label
        }
        columns = order.entries.map { it.key to it.value }
        val indexOf = columns.mapIndexed { i, p -> p.first to i }.toMap()
        parsed.forEach { it.col = indexOf[it.subjectId] ?: 0 }
        blocks = parsed

        if (full24h || parsed.isEmpty()) {
            dayStartHour = 0; dayEndHour = 24
        } else {
            val minH = parsed.minOf { (it.startMin / 60f).toInt() }
            val maxH = parsed.maxOf { ((it.endMin / 60f).toInt() + 1).coerceAtMost(24) }
            val nowH = if (isToday) Calendar.getInstance().get(Calendar.HOUR_OF_DAY) else 12
            dayStartHour = max(0, minOf(minH - 1, if (isToday) nowH - 2 else minH - 1))
            dayEndHour = min(24, maxOf(maxH + 1, if (isToday) nowH + 2 else maxH + 1))
        }
        clampScroll()
        invalidate()
    }

    private fun contentHeight(): Float = topPad + (dayEndHour - dayStartHour) * hourHeightPx + bottomPad
    private fun maxScroll(): Float = max(0f, contentHeight() - height)
    private fun clampScroll() { scrollY = scrollY.coerceIn(0f, maxScroll()) }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val hSpecMode = MeasureSpec.getMode(heightMeasureSpec)
        val hSpecSize = MeasureSpec.getSize(heightMeasureSpec)
        val h = when (hSpecMode) {
            MeasureSpec.EXACTLY -> hSpecSize
            MeasureSpec.AT_MOST -> min(hSpecSize, dp(360f).toInt())
            else -> dp(340f).toInt()
        }
        setMeasuredDimension(w, h)
    }

    override fun computeScroll() {
        if (scroller.computeScrollOffset()) {
            scrollY = scroller.currY.toFloat()
            clampScroll()
            postInvalidateOnAnimation()
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)
        gestureDetector.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> parent?.requestDisallowInterceptTouchEvent(true)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> parent?.requestDisallowInterceptTouchEvent(false)
        }
        return true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        if (w <= 0f || height <= 0) return
        canvas.save()
        canvas.translate(0f, -scrollY)

        val rtl = isFa || layoutDirection == LAYOUT_DIRECTION_RTL
        val trackLeft = if (rtl) dp(6f) else gutterW + dp(2f)
        val trackRight = if (rtl) w - gutterW - dp(2f) else w - dp(6f)

        hourTextPaint.textAlign = if (rtl) Paint.Align.LEFT else Paint.Align.RIGHT
        val labelX = if (rtl) w - gutterW + dp(4f) else gutterW - dp(4f)

        val labelEvery = if (hourHeightPx < dp(28f)) 2 else 1
        for (h in dayStartHour..dayEndHour) {
            val y = topPad + (h - dayStartHour) * hourHeightPx
            canvas.drawLine(trackLeft, y, trackRight, y, gridPaint)
            if ((h - dayStartHour) % labelEvery == 0) {
                canvas.drawText(String.format(Locale.US, "%02d", h), labelX, y + dp(3.5f), hourTextPaint)
            }
        }

        val n = max(1, columns.size)
        val startOffsetMin = dayStartHour * 60f
        val pxPerMin = hourHeightPx / 60f
        val minBlockH = dp(14f)

        // Each subject owns a fixed X column
        blocks.forEach { b ->
            val y1 = topPad + (b.startMin - startOffsetMin) * pxPerMin
            val rawY2 = topPad + (b.endMin - startOffsetMin) * pxPerMin
            val y2 = max(rawY2, y1 + minBlockH)

            val left = if (rtl) {
                trackRight - (b.col + 1) * colW - b.col * colGap
            } else {
                trackLeft + b.col * (colW + colGap)
            }
            val right = left + colW

            rect.set(left, y1 + dp(0.5f), right, y2 - dp(0.5f))
            boxFillPaint.color = b.colorInt // solid 100%
            canvas.drawRoundRect(rect, dp(4f), dp(4f), boxFillPaint)
        }

        // Tiny subject dots/legend under top
        if (columns.isNotEmpty()) {
            columns.forEachIndexed { i, (_, name) ->
                val cx = if (rtl) {
                    trackRight - i * (colW + colGap) - colW / 2f
                } else {
                    trackLeft + i * (colW + colGap) + colW / 2f
                }
                val short = if (name.length <= 3) name else name.take(2)
                canvas.drawText(short, cx, topPad - dp(2f), headerPaint)
            }
        }

        if (blocks.isEmpty()) {
            canvas.drawText(emptyMsg, (trackLeft + trackRight) / 2f, topPad + dp(48f), emptyPaint)
        }

        if (showNowLine) {
            val now = Calendar.getInstance()
            val nowMin = now.get(Calendar.HOUR_OF_DAY) * 60f + now.get(Calendar.MINUTE) + now.get(Calendar.SECOND) / 60f
            if (nowMin >= startOffsetMin && nowMin <= dayEndHour * 60f) {
                val ny = topPad + (nowMin - startOffsetMin) * pxPerMin
                canvas.drawLine(trackLeft, ny, trackRight, ny, nowPaint)
                canvas.drawCircle(if (rtl) trackRight else trackLeft, ny, dp(3.5f), nowPaint)
            }
        }

        canvas.restore()
    }

    private fun dp(v: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)
    private fun sp(v: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)
}
