package com.example.focuslock

import android.app.Dialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.util.AttributeSet
import android.util.TypedValue
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.OverScroller
import android.widget.TextView
import android.widget.Toast
import java.util.Calendar
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

class StudyTimelineView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    data class Block(
        val sessionId: String,
        val subjectId: String,
        val label: String,
        val colorInt: Int,
        val startMin: Float,
        val endMin: Float,
        val timeRange: String,
        val totalDurLabel: String,
        val studyDurLabel: String,
        val breakDurLabel: String,
        val hasBreaks: Boolean,
        val breakFraction: Float,
        val breakSpans: List<Pair<Float, Float>>,
        val isLive: Boolean,
        var note: String = "",
        var col: Int = 0,
        var left: Float = 0f,
        var top: Float = 0f,
        var right: Float = 0f,
        var bottom: Float = 0f
    )

    var onNoteChanged: (() -> Unit)? = null

    private var blocks: List<Block> = emptyList()
    private var columns: List<Pair<String, String>> = emptyList()
    private var columnColors: Map<String, Int> = emptyMap()
    private var dayStartHour = 0
    private var dayEndHour = 24
    private var showNowLine = false
    private var isFa = false
    private var horizontalTime = false
    private var emptyMsg = "No sessions"

    private var hourHeightPx = dp(48f)
    private var hourWidthPx = dp(52f)
    private val minHourH = dp(24f)
    private val maxHourH = dp(120f)
    private var scrollY = 0f
    private var scrollX = 0f
    private var scrollRowY = 0f

    private val topPad = dp(18f)
    private val bottomPad = dp(16f)
    private val gutterW = dp(36f)
    private val colGap = dp(3f)
    private val colW = dp(28f)

    private val subjGutterW = dp(94f)
    private val topAxisH = dp(24f)
    private val rowH = dp(28f)
    private val rowGap = dp(8f)

    private val scroller = OverScroller(context)
    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            if (horizontalTime) {
                val fx = (detector.focusX - subjGutterW).coerceAtLeast(0f)
                val oldW = hourWidthPx
                hourWidthPx = (hourWidthPx * detector.scaleFactor).coerceIn(minHourH, maxHourH)
                scrollX = (scrollX + fx) * (hourWidthPx / oldW) - fx
            } else {
                val focusY = detector.focusY
                val oldH = hourHeightPx
                hourHeightPx = (hourHeightPx * detector.scaleFactor).coerceIn(minHourH, maxHourH)
                scrollY = (scrollY + focusY) * (hourHeightPx / oldH) - focusY
            }
            clampScroll(); invalidate(); return true
        }
    })
    private val gestureDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean { scroller.forceFinished(true); return true }
        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            if (horizontalTime) {
                scrollX += dx
                scrollRowY += dy
            } else {
                scrollY += dy
            }
            clampScroll(); invalidate(); return true
        }
        override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
            if (horizontalTime) {
                scroller.fling(scrollX.toInt(), scrollRowY.toInt(), -vx.toInt(), -vy.toInt(), 0, maxScrollX().toInt(), 0, maxScrollRowY().toInt())
            } else {
                scroller.fling(0, scrollY.toInt(), 0, -vy.toInt(), 0, 0, 0, maxScroll().toInt())
            }
            postInvalidateOnAnimation(); return true
        }
        override fun onSingleTapUp(e: MotionEvent): Boolean {
            val hit = blocks.lastOrNull { b ->
                e.x >= b.left && e.x <= b.right && e.y >= b.top && e.y <= b.bottom
            }
            if (hit != null) {
                showBlockDetails(hit)
                return true
            }
            return false
        }
        override fun onDoubleTap(e: MotionEvent): Boolean {
            if (horizontalTime) {
                hourWidthPx = if (hourWidthPx < dp(56f)) dp(72f) else dp(38f)
            } else {
                hourHeightPx = if (hourHeightPx < dp(56f)) dp(72f) else dp(36f)
            }
            clampScroll(); invalidate(); return true
        }
    })

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#14FFFFFF"); strokeWidth = dp(1f)
        pathEffect = DashPathEffect(floatArrayOf(dp(4f), dp(6f)), 0f)
    }
    private val minorGridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#0AFFFFFF"); strokeWidth = dp(0.8f)
    }
    private val hourTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#64748B"); textSize = sp(10f); typeface = Typeface.MONOSPACE
    }
    private val boxFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val breakFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#64748B")
    }
    private val headerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#94A3B8"); textSize = sp(9f)
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val rowLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#E2E8F0"); textSize = sp(10f)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val gutterBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#F008110E")
    }
    private val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#2434D399"); strokeWidth = dp(1f)
    }
    private val nowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#34D399"); strokeWidth = dp(1.8f)
    }
    private val emptyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#64748B"); textSize = sp(13f); textAlign = Paint.Align.CENTER
    }
    private val rect = RectF()
    private val breakRect = RectF()
    private val clipPath = Path()

    fun setTimelineData(
        sessions: List<StudySession>,
        dayStartMillis: Long,
        full24h: Boolean,
        isToday: Boolean,
        persian: Boolean,
        horizontal: Boolean = false
    ) {
        isFa = persian
        horizontalTime = horizontal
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

            val breakSpans = s.breaks.mapNotNull { br ->
                val ba = maxOf(br.startMillis, a)
                val bb = minOf(br.endMillis, b)
                if (bb <= ba) return@mapNotNull null
                val bc1 = Calendar.getInstance().apply { timeInMillis = ba }
                val bc2 = Calendar.getInstance().apply { timeInMillis = bb }
                val bsMin = bc1.get(Calendar.HOUR_OF_DAY) * 60f + bc1.get(Calendar.MINUTE) + bc1.get(Calendar.SECOND) / 60f
                var beMin = bc2.get(Calendar.HOUR_OF_DAY) * 60f + bc2.get(Calendar.MINUTE) + bc2.get(Calendar.SECOND) / 60f
                if (bb >= dayEndMillis - 1000L) beMin = 1440f
                if (beMin > bsMin) bsMin to beMin else null
            }

            val totalMs = (b - a).coerceAtLeast(0L)
            val breakMs = s.breakMillisIn(a, b)
            val studyMs = (totalMs - breakMs).coerceAtLeast(0L)
            val col = try { Color.parseColor(s.colorHex) } catch (_: Exception) { Color.parseColor("#10B981") }
            val solid = Color.rgb(Color.red(col), Color.green(col), Color.blue(col))
            val eh = if (eMin >= 1439.9f) 24 else c2.get(Calendar.HOUR_OF_DAY)
            val em = if (eMin >= 1439.9f) 0 else c2.get(Calendar.MINUTE)
            val range = String.format(
                Locale.US, "%02d:%02d – %02d:%02d",
                c1.get(Calendar.HOUR_OF_DAY), c1.get(Calendar.MINUTE), eh, em
            )
            Block(
                sessionId = s.id,
                subjectId = s.subjectId,
                label = s.subjectName,
                colorInt = solid,
                startMin = sMin,
                endMin = eMin,
                timeRange = range,
                totalDurLabel = StudyManager.formatDuration(totalMs, persian),
                studyDurLabel = StudyManager.formatDuration(studyMs, persian),
                breakDurLabel = StudyManager.formatDuration(breakMs, persian),
                hasBreaks = breakMs > 0L,
                breakFraction = if (totalMs > 0L) (breakMs.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f) else 0f,
                breakSpans = breakSpans,
                isLive = s.isLive,
                note = s.note
            )
        }

        val order = LinkedHashMap<String, String>()
        val colorMap = LinkedHashMap<String, Int>()
        parsed.sortedBy { it.startMin }.forEach { b ->
            if (!order.containsKey(b.subjectId)) {
                order[b.subjectId] = b.label
                colorMap[b.subjectId] = b.colorInt
            }
        }
        columns = order.entries.map { it.key to it.value }
        columnColors = colorMap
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

    private fun chartViewWidth(): Float = max(1f, width.toFloat() - subjGutterW - dp(6f))
    private fun contentWidthH(): Float = dp(10f) + (dayEndHour - dayStartHour) * hourWidthPx + dp(18f)
    private fun maxScrollX(): Float = max(0f, contentWidthH() - chartViewWidth())
    private fun maxScrollRowY(): Float {
        val avail = max(1f, height.toFloat() - topAxisH - dp(8f))
        val total = dp(8f) + columns.size * (rowH + rowGap) + dp(8f)
        return max(0f, total - avail)
    }

    private fun clampScroll() {
        scrollY = scrollY.coerceIn(0f, maxScroll())
        scrollX = scrollX.coerceIn(0f, maxScrollX())
        scrollRowY = scrollRowY.coerceIn(0f, maxScrollRowY())
    }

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
            if (horizontalTime) {
                scrollX = scroller.currX.toFloat()
                scrollRowY = scroller.currY.toFloat()
            } else {
                scrollY = scroller.currY.toFloat()
            }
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
        if (horizontalTime) {
            drawHorizontal(canvas, w)
        } else {
            drawVertical(canvas, w)
        }
    }

    private fun drawVertical(canvas: Canvas, w: Float) {
        canvas.save()
        canvas.translate(0f, -scrollY)

        val rtl = isFa || layoutDirection == LAYOUT_DIRECTION_RTL
        val trackLeft = if (rtl) dp(6f) else gutterW + dp(2f)
        val trackRight = if (rtl) w - gutterW - dp(2f) else w - dp(6f)
        hourTextPaint.textAlign = if (rtl) Paint.Align.LEFT else Paint.Align.RIGHT
        val labelX = if (rtl) w - gutterW + dp(4f) else gutterW - dp(4f)

        val startOffsetMin = dayStartHour * 60f
        val pxPerMin = hourHeightPx / 60f

        for (h in dayStartHour..dayEndHour) {
            val y = topPad + (h - dayStartHour) * hourHeightPx
            canvas.drawLine(trackLeft, y, trackRight, y, gridPaint)
            canvas.drawText(String.format(Locale.US, "%02d", h), labelX, y + dp(3.5f), hourTextPaint)
            if (hourHeightPx >= dp(56f) && h < dayEndHour) {
                for (q in 1..3) {
                    val my = y + q * (hourHeightPx / 4f)
                    canvas.drawLine(trackLeft, my, trackRight, my, minorGridPaint)
                }
            }
        }

        val minBlockH = dp(12f)
        val corner = dp(1.5f)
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

            b.left = left
            b.top = y1 - scrollY
            b.right = right
            b.bottom = y2 - scrollY

            rect.set(left, y1 + dp(0.5f), right, y2 - dp(0.5f))
            boxFillPaint.color = b.colorInt
            canvas.drawRoundRect(rect, corner, corner, boxFillPaint)

            if (b.breakSpans.isNotEmpty()) {
                val rawSpan = max(0.001f, rawY2 - y1)
                val visSpan = rect.height()
                val scale = visSpan / rawSpan
                clipPath.reset()
                clipPath.addRoundRect(rect, corner, corner, Path.Direction.CW)
                canvas.save()
                canvas.clipPath(clipPath)
                b.breakSpans.forEach { (bsMin, beMin) ->
                    val rawBy1 = topPad + (bsMin - startOffsetMin) * pxPerMin
                    val rawBy2 = topPad + (beMin - startOffsetMin) * pxPerMin
                    val by1 = rect.top + (rawBy1 - y1) * scale
                    val by2 = max(by1 + dp(2f), rect.top + (rawBy2 - y1) * scale)
                    breakRect.set(
                        rect.left,
                        by1.coerceIn(rect.top, rect.bottom),
                        rect.right,
                        by2.coerceIn(rect.top, rect.bottom)
                    )
                    canvas.drawRect(breakRect, breakFillPaint)
                }
                canvas.restore()
            }
        }

        if (columns.isNotEmpty()) {
            columns.forEachIndexed { i, (_, name) ->
                val cx = if (rtl) {
                    trackRight - i * (colW + colGap) - colW / 2f
                } else {
                    trackLeft + i * (colW + colGap) + colW / 2f
                }
                val short = if (name.length <= 3) name else name.take(2)
                canvas.drawText(short, cx, topPad - dp(4f), headerPaint)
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

    private fun drawHorizontal(canvas: Canvas, w: Float) {
        val h = height.toFloat()
        val chartLeft = subjGutterW
        val chartRight = w - dp(6f)
        val chartTop = topAxisH
        val chartBottom = h - dp(4f)
        val leftXPad = chartLeft + dp(10f)

        val startOffsetMin = dayStartHour * 60f
        val pxPerMin = hourWidthPx / 60f

        hourTextPaint.textAlign = Paint.Align.CENTER

        // 1. Hour axis + vertical grid lines
        canvas.save()
        canvas.clipRect(chartLeft, 0f, chartRight, chartBottom)
        canvas.translate(-scrollX, 0f)
        for (hr in dayStartHour..dayEndHour) {
            val x = leftXPad + (hr - dayStartHour) * hourWidthPx
            canvas.drawLine(x, chartTop, x, chartBottom, gridPaint)
            canvas.drawText(String.format(Locale.US, "%02d", hr), x, chartTop - dp(6f), hourTextPaint)
            if (hourWidthPx >= dp(56f) && hr < dayEndHour) {
                for (q in 1..3) {
                    val mx = x + q * (hourWidthPx / 4f)
                    canvas.drawLine(mx, chartTop, mx, chartBottom, minorGridPaint)
                }
            }
        }
        canvas.restore()

        // 2. Subject row grid + horizontal blocks
        canvas.save()
        canvas.clipRect(chartLeft, chartTop, chartRight, chartBottom)
        canvas.translate(-scrollX, -scrollRowY)

        columns.forEachIndexed { idx, _ ->
            val ry = chartTop + dp(8f) + idx * (rowH + rowGap) + rowH / 2f
            canvas.drawLine(leftXPad, ry, leftXPad + (dayEndHour - dayStartHour) * hourWidthPx, ry, minorGridPaint)
        }

        val minBlockW = dp(12f)
        val corner = dp(1.5f)
        blocks.forEach { b ->
            val x1 = leftXPad + (b.startMin - startOffsetMin) * pxPerMin
            val rawX2 = leftXPad + (b.endMin - startOffsetMin) * pxPerMin
            val x2 = max(rawX2, x1 + minBlockW)

            val top = chartTop + dp(8f) + b.col * (rowH + rowGap)
            val bottom = top + rowH

            b.left = max(chartLeft, x1 - scrollX)
            b.right = min(chartRight, x2 - scrollX)
            b.top = max(chartTop, top - scrollRowY)
            b.bottom = min(chartBottom, bottom - scrollRowY)

            rect.set(x1 + dp(0.5f), top, x2 - dp(0.5f), bottom)
            boxFillPaint.color = b.colorInt
            canvas.drawRoundRect(rect, corner, corner, boxFillPaint)

            if (b.breakSpans.isNotEmpty()) {
                val rawSpan = max(0.001f, rawX2 - x1)
                val visSpan = rect.width()
                val scale = visSpan / rawSpan
                clipPath.reset()
                clipPath.addRoundRect(rect, corner, corner, Path.Direction.CW)
                canvas.save()
                canvas.clipPath(clipPath)
                b.breakSpans.forEach { (bsMin, beMin) ->
                    val rawBx1 = leftXPad + (bsMin - startOffsetMin) * pxPerMin
                    val rawBx2 = leftXPad + (beMin - startOffsetMin) * pxPerMin
                    val bx1 = rect.left + (rawBx1 - x1) * scale
                    val bx2 = max(bx1 + dp(2f), rect.left + (rawBx2 - x1) * scale)
                    breakRect.set(
                        bx1.coerceIn(rect.left, rect.right),
                        rect.top,
                        bx2.coerceIn(rect.left, rect.right),
                        rect.bottom
                    )
                    canvas.drawRect(breakRect, breakFillPaint)
                }
                canvas.restore()
            }
        }

        if (showNowLine) {
            val now = Calendar.getInstance()
            val nowMin = now.get(Calendar.HOUR_OF_DAY) * 60f + now.get(Calendar.MINUTE) + now.get(Calendar.SECOND) / 60f
            if (nowMin >= startOffsetMin && nowMin <= dayEndHour * 60f) {
                val nx = leftXPad + (nowMin - startOffsetMin) * pxPerMin
                canvas.drawLine(nx, chartTop + scrollRowY, nx, chartBottom + scrollRowY, nowPaint)
                canvas.drawCircle(nx, chartTop + scrollRowY + dp(3.5f), dp(3.5f), nowPaint)
            }
        }
        canvas.restore()

        // 3. Pinned Subject Labels Column
        canvas.drawRect(0f, 0f, chartLeft, h, gutterBgPaint)
        canvas.drawLine(chartLeft, chartTop, chartLeft, chartBottom, dividerPaint)

        canvas.save()
        canvas.clipRect(0f, chartTop, chartLeft, chartBottom)
        canvas.translate(0f, -scrollRowY)
        rowLabelPaint.textAlign = Paint.Align.LEFT
        columns.forEachIndexed { idx, (sid, name) ->
            val top = chartTop + dp(8f) + idx * (rowH + rowGap)
            val cy = top + rowH / 2f
            val dotCol = columnColors[sid] ?: Color.parseColor("#10B981")
            boxFillPaint.color = dotCol
            canvas.drawCircle(dp(7f), cy, dp(3.2f), boxFillPaint)
            val label = if (name.length <= 12) name else name.take(11) + "…"
            canvas.drawText(label, dp(14f), cy + dp(3.5f), rowLabelPaint)
        }
        canvas.restore()

        if (blocks.isEmpty()) {
            canvas.drawText(emptyMsg, (chartLeft + chartRight) / 2f, chartTop + dp(48f), emptyPaint)
        }
    }

    private fun showBlockDetails(b: Block) {
        val d = Dialog(context)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_glass_dialog)
            setPadding(dpInt(16), dpInt(16), dpInt(16), dpInt(16))
            layoutDirection = if (isFa) LAYOUT_DIRECTION_RTL else LAYOUT_DIRECTION_LTR
        }
        val barRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dpInt(5)).apply { bottomMargin = dpInt(12) }
        }
        val studyWeight = (1f - b.breakFraction).coerceAtLeast(0.05f)
        barRow.addView(View(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, studyWeight)
            background = GradientDrawable().apply { cornerRadius = dp(4f); setColor(b.colorInt) }
        })
        if (b.hasBreaks && b.breakFraction > 0.01f) {
            barRow.addView(View(context).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, b.breakFraction).apply { marginStart = dpInt(3) }
                background = GradientDrawable().apply { cornerRadius = dp(4f); setColor(Color.parseColor("#64748B")) }
            })
        }
        card.addView(barRow)

        card.addView(TextView(context).apply {
            text = b.label + if (b.isLive) (if (isFa) "  ● زنده" else "  ● LIVE") else ""
            setTextColor(Color.WHITE); textSize = 17f; setTypeface(null, Typeface.BOLD)
        })
        fun row(k: String, v: String, valueColor: String = "#CBD5E1", bold: Boolean = false) {
            card.addView(TextView(context).apply {
                text = "$k:  $v"
                setTextColor(Color.parseColor(valueColor)); textSize = 13.5f
                if (bold) setTypeface(null, Typeface.BOLD)
                setPadding(0, dpInt(5), 0, 0)
            })
        }
        row(if (isFa) "شروع" else "Start", b.timeRange.substringBefore("–").trim().ifEmpty { b.timeRange.substringBefore("-").trim() })
        row(if (isFa) "پایان" else "End", b.timeRange.substringAfter("–").trim().ifEmpty { b.timeRange.substringAfter("-").trim() })
        row(if (isFa) "مدت کل" else "Total", b.totalDurLabel)
        row(if (isFa) "مطالعه مفید" else "Effective Study", b.studyDurLabel, "#34D399", bold = true)
        row(if (isFa) "استراحت (Break)" else "Break Time", b.breakDurLabel, "#94A3B8", bold = true)

        card.addView(TextView(context).apply {
            text = if (isFa) "یادداشت شخصی (Self Note)" else "Self Note"
            setTextColor(Color.parseColor("#94A3B8")); textSize = 12f; setTypeface(null, Typeface.BOLD)
            setPadding(0, dpInt(12), 0, dpInt(6))
        })

        val noteEt = EditText(context).apply {
            setText(b.note)
            hint = if (isFa) "یادداشتی درباره این مطالعه بنویسید..." else "Write a note about this study session..."
            setHintTextColor(Color.parseColor("#64748B"))
            setTextColor(Color.WHITE)
            textSize = 13f
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 2
            maxLines = 5
            gravity = Gravity.TOP or Gravity.START
            setBackgroundResource(R.drawable.bg_search_bar)
            setPadding(dpInt(12), dpInt(10), dpInt(12), dpInt(10))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        card.addView(noteEt)

        val btnRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dpInt(14) }
        }
        btnRow.addView(TextView(context).apply {
            text = if (isFa) "بستن" else "Close"
            setTextColor(Color.parseColor("#94A3B8")); textSize = 13.5f; setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setBackgroundResource(R.drawable.bg_chip)
            setPadding(dpInt(14), dpInt(10), dpInt(14), dpInt(10))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dpInt(8) }
            setOnClickListener { d.dismiss() }
        })
        btnRow.addView(TextView(context).apply {
            text = if (isFa) "ذخیره یادداشت" else "Save Note"
            setTextColor(Color.parseColor("#04120D")); textSize = 13.5f; setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setBackgroundResource(R.drawable.bg_btn_emerald)
            setPadding(dpInt(14), dpInt(10), dpInt(14), dpInt(10))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.3f)
            setOnClickListener {
                val txt = noteEt.text.toString().trim()
                StudyManager.updateSessionNote(context, b.sessionId, txt, b.isLive)
                b.note = txt
                onNoteChanged?.invoke()
                Toast.makeText(context, if (isFa) "یادداشت ذخیره شد" else "Note saved", Toast.LENGTH_SHORT).show()
                d.dismiss()
            }
        })
        card.addView(btnRow)

        d.setContentView(card)
        d.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            val w = (resources.displayMetrics.widthPixels * 0.86f).toInt().coerceAtMost(dpInt(360))
            setLayout(w, ViewGroup.LayoutParams.WRAP_CONTENT)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        d.show()
    }

    private fun dp(v: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)
    private fun sp(v: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)
    private fun dpInt(v: Int): Int = dp(v.toFloat()).toInt()
}
