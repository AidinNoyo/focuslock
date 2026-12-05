package com.example.focuslock

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import org.json.JSONArray
import org.json.JSONObject

object HyperIslandHelper {

    fun isXiaomiDevice(): Boolean {
        val m = Build.MANUFACTURER ?: ""
        val b = Build.BRAND ?: ""
        return m.equals("Xiaomi", ignoreCase = true) ||
            b.equals("Xiaomi", ignoreCase = true) ||
            b.equals("Redmi", ignoreCase = true) ||
            b.equals("POCO", ignoreCase = true)
    }

    fun hasHyperFocusPermission(context: Context): Boolean {
        if (!isXiaomiDevice()) return false
        return try {
            val bundle = context.contentResolver.call(
                Uri.parse("content://miui.statusbar.notification.public"),
                "canShowFocus",
                null,
                Bundle().apply { putString("package", context.packageName) }
            )
            bundle?.getBoolean("canShowFocus", false) ?: false
        } catch (_: Exception) {
            false
        }
    }

    fun canPostLiveUpdates(context: Context): Boolean {
        if (isXiaomiDevice()) {
            return hasHyperFocusPermission(context) || isDynamicIslandSupported(context)
        }
        if (Build.VERSION.SDK_INT >= 36) {
            return try {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
                nm.javaClass.getMethod("canPostPromotedNotifications").invoke(nm) as? Boolean ?: false
            } catch (_: Throwable) {
                false
            }
        }
        return true
    }

    fun isDynamicIslandSupported(context: Context): Boolean {
        if (!isXiaomiDevice()) return false
        val featureSupported = try {
            val method = Class.forName("android.os.SystemProperties")
                .getDeclaredMethod("getBoolean", String::class.java, Boolean::class.java)
            method.invoke(null, "persist.sys.feature.island", false) as? Boolean ?: false
        } catch (_: Exception) {
            false
        }
        return featureSupported || hasHyperFocusPermission(context)
    }

    private fun pendingActionIntent(context: Context, action: String, reqCode: Int): PendingIntent {
        val intent = Intent(context, FocusActionReceiver::class.java).apply {
            this.action = action
        }
        return PendingIntent.getBroadcast(
            context,
            reqCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun createBadgeBitmap(isBreak: Boolean, strict: Boolean): Bitmap {
        val size = 96
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val cx = size / 2f
        val cy = size / 2f

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = when {
                isBreak -> Color.parseColor("#64748B")
                strict -> Color.parseColor("#EF4444")
                else -> Color.parseColor("#10B981")
            }
        }
        c.drawCircle(cx, cy, size * 0.48f, bgPaint)

        val fgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 6f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        if (isBreak) {
            val fillCup = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                style = Paint.Style.FILL
            }
            val cup = RectF(size * 0.27f, size * 0.37f, size * 0.65f, size * 0.69f)
            c.drawRoundRect(cup, 10f, 10f, fillCup)
            val handle = RectF(size * 0.60f, size * 0.42f, size * 0.76f, size * 0.60f)
            c.drawArc(handle, -90f, 180f, false, fgPaint)
            c.drawLine(size * 0.28f, size * 0.76f, size * 0.64f, size * 0.76f, fgPaint)
        } else {
            val shield = Path().apply {
                moveTo(cx, size * 0.20f)
                lineTo(size * 0.74f, size * 0.31f)
                lineTo(size * 0.74f, size * 0.50f)
                quadTo(size * 0.73f, size * 0.70f, cx, size * 0.81f)
                quadTo(size * 0.27f, size * 0.70f, size * 0.26f, size * 0.50f)
                lineTo(size * 0.26f, size * 0.31f)
                close()
            }
            c.drawPath(shield, fgPaint)
            c.drawLine(cx, size * 0.37f, cx, cy, fgPaint)
            c.drawLine(cx, cy, size * 0.60f, size * 0.56f, fgPaint)
        }
        return bmp
    }

    private fun createBreakActionBitmap(isBreak: Boolean): Bitmap {
        val size = 112
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val cx = size / 2f
        val cy = size / 2f

        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.parseColor(if (isBreak) "#64748B" else "#475569")
        }
        c.drawCircle(cx, cy, size * 0.48f, bg)

        if (isBreak) {
            val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 4.5f
                color = Color.parseColor("#E2E8F0")
            }
            c.drawCircle(cx, cy, size * 0.44f, ring)
        }

        val whiteFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.WHITE
        }
        val whiteStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 5.5f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            color = Color.WHITE
        }

        val cup = RectF(size * 0.26f, size * 0.38f, size * 0.66f, size * 0.68f)
        c.drawRoundRect(cup, 12f, 12f, whiteFill)
        val handle = RectF(size * 0.61f, size * 0.43f, size * 0.78f, size * 0.60f)
        c.drawArc(handle, -90f, 180f, false, whiteStroke)
        c.drawLine(size * 0.27f, size * 0.75f, size * 0.65f, size * 0.75f, whiteStroke)

        val steam1 = Path().apply {
            moveTo(size * 0.39f, size * 0.31f)
            quadTo(size * 0.35f, size * 0.25f, size * 0.40f, size * 0.20f)
        }
        val steam2 = Path().apply {
            moveTo(size * 0.53f, size * 0.31f)
            quadTo(size * 0.49f, size * 0.25f, size * 0.54f, size * 0.20f)
        }
        c.drawPath(steam1, whiteStroke)
        c.drawPath(steam2, whiteStroke)
        return bmp
    }

    private fun createStopActionBitmap(strictBlocked: Boolean): Bitmap {
        val size = 112
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val cx = size / 2f
        val cy = size / 2f

        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.parseColor(if (strictBlocked) "#334155" else "#DC2626")
        }
        c.drawCircle(cx, cy, size * 0.48f, bg)

        val whiteFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.WHITE
        }
        if (strictBlocked) {
            val shackle = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 6f
                color = Color.WHITE
                strokeCap = Paint.Cap.ROUND
            }
            c.drawArc(RectF(size * 0.37f, size * 0.25f, size * 0.63f, size * 0.52f), 180f, 180f, false, shackle)
            c.drawRoundRect(RectF(size * 0.31f, size * 0.45f, size * 0.69f, size * 0.74f), 9f, 9f, whiteFill)
        } else {
            val stopSq = RectF(size * 0.33f, size * 0.33f, size * 0.67f, size * 0.67f)
            c.drawRoundRect(stopSq, 9f, 9f, whiteFill)
        }
        return bmp
    }

    fun applyBuilderEnhancements(
        context: Context,
        builder: Notification.Builder,
        mode: FocusMode,
        shortText: String,
        statusLabel: String,
        progressPct: Int,
        isBreak: Boolean,
        strictBlocked: Boolean,
        studyModeEnabled: Boolean
    ) {
        if (!isXiaomiDevice()) {
            if (studyModeEnabled) {
                val brTitle = if (isBreak) {
                    if (FocusStateManager.getLanguage(context) == "fa") "پایان استراحت" else "End Break"
                } else {
                    "Break"
                }
                builder.addAction(
                    Notification.Action.Builder(
                        Icon.createWithBitmap(createBreakActionBitmap(isBreak)),
                        brTitle,
                        pendingActionIntent(context, FocusTimerService.ACTION_TOGGLE_BREAK, 202)
                    ).build()
                )
            }
            if (!strictBlocked) {
                val stopTitle = if (FocusStateManager.getLanguage(context) == "fa") "توقف" else "Stop"
                builder.addAction(
                    Notification.Action.Builder(
                        Icon.createWithBitmap(createStopActionBitmap(false)),
                        stopTitle,
                        pendingActionIntent(context, FocusTimerService.ACTION_STOP, 204)
                    ).build()
                )
            }
        }

        if (Build.VERSION.SDK_INT >= 36 && !isXiaomiDevice()) {
            try {
                builder.javaClass.getMethod("setShortCriticalText", String::class.java)
                    .invoke(builder, shortText.take(10))
            } catch (_: Throwable) {}

            try {
                val extra = Bundle().apply { putBoolean("android.requestPromotedOngoing", true) }
                builder.addExtras(extra)
            } catch (_: Throwable) {}

            if (mode == FocusMode.TIMER) {
                try {
                    val psClass = Class.forName("android.app.Notification\$ProgressStyle")
                    val ps = psClass.getDeclaredConstructor().newInstance()
                    psClass.getMethod("setProgress", Int::class.javaPrimitiveType)
                        .invoke(ps, progressPct.coerceIn(0, 100))
                    psClass.getMethod("setStyledByProgress", Boolean::class.javaPrimitiveType)
                        .invoke(ps, true)
                    builder.javaClass.getMethod("setStyle", Notification.Style::class.java)
                        .invoke(builder, ps)
                } catch (_: Throwable) {}
            } else {
                try {
                    val bigText = Notification.BigTextStyle().bigText(statusLabel)
                    builder.setStyle(bigText)
                } catch (_: Throwable) {}
            }
        }
    }

    fun attachHyperOsExtras(
        context: Context,
        notification: Notification,
        mode: FocusMode,
        subjectName: String?,
        isBreak: Boolean,
        strictBlocked: Boolean,
        studyModeEnabled: Boolean,
        remainingMs: Long,
        elapsedMs: Long,
        totalMs: Long,
        shouldFloat: Boolean = false
    ) {
        if (!isXiaomiDevice()) return
        try {
            val now = System.currentTimeMillis()
            val startMs = FocusStateManager.getStartTimeMillis(context).let {
                if (it > 0L) it else now - elapsedMs
            }
            val endMs = FocusStateManager.getEndTimeMillis(context).let {
                if (it > now) it else now + remainingMs
            }

            val accentColor = when {
                isBreak -> "#64748B"
                strictBlocked -> "#EF4444"
                else -> "#10B981"
            }

            val elapsedPct = if (mode == FocusMode.TIMER && totalMs > 0L) {
                (((totalMs - remainingMs).toFloat() / totalMs.toFloat()) * 100f).toInt().coerceIn(0, 100)
            } else {
                100
            }

            val picsBundle = Bundle().apply {
                putParcelable("miui.focus.pic_focus_badge", Icon.createWithBitmap(createBadgeBitmap(isBreak, strictBlocked)))
            }

            val actionsBundle = Bundle()
            val actionsArr = JSONArray()

            if (studyModeEnabled) {
                val breakIcon = Icon.createWithBitmap(createBreakActionBitmap(isBreak))
                val piBreak = pendingActionIntent(context, FocusTimerService.ACTION_TOGGLE_BREAK, 202)
                actionsBundle.putParcelable("miui.focus.action_break", Notification.Action.Builder(breakIcon, "", piBreak).build())
                actionsArr.put(JSONObject().apply {
                    put("type", 0)
                    put("action", "miui.focus.action_break")
                    put("actionIntentType", 2)
                    put("actionBgColor", if (isBreak) "#64748B" else "#475569")
                })
            }

            val stopIcon = Icon.createWithBitmap(createStopActionBitmap(strictBlocked))
            val piStop = pendingActionIntent(context, FocusTimerService.ACTION_STOP, 204)
            actionsBundle.putParcelable("miui.focus.action_stop", Notification.Action.Builder(stopIcon, "", piStop).build())
            actionsArr.put(JSONObject().apply {
                put("type", 0)
                put("action", "miui.focus.action_stop")
                put("actionIntentType", 2)
                put("actionBgColor", if (strictBlocked) "#334155" else "#DC2626")
            })

            val timerInfoObj = JSONObject().apply {
                if (mode == FocusMode.TIMER) {
                    put("timerType", -1)
                    put("timerWhen", endMs)
                    put("timerTotal", now)
                    put("timerSystemCurrent", now)
                } else {
                    put("timerType", 1)
                    put("timerWhen", startMs)
                    put("timerTotal", 0L)
                    put("timerSystemCurrent", now)
                }
            }

            val cleanSubject = subjectName?.trim()?.takeIf { it.isNotEmpty() }
            val highlightInfo = JSONObject().apply {
                put("timerInfo", timerInfoObj)
                put("title", "")
                if (cleanSubject != null) {
                    put("content", cleanSubject)
                    put("colorContent", "#64748B")
                    put("colorContentDark", "#94A3B8")
                } else {
                    put("type", 1)
                }
            }

            val smallIslandArea = if (mode == FocusMode.TIMER) {
                JSONObject().put(
                    "combinePicInfo",
                    JSONObject()
                        .put("picInfo", JSONObject().put("type", 1).put("pic", "miui.focus.pic_focus_badge"))
                        .put(
                            "progressInfo",
                            JSONObject()
                                .put("progress", elapsedPct)
                                .put("colorReach", accentColor)
                                .put("colorUnReach", "#26FFFFFF")
                                .put("isCCW", false)
                        )
                )
            } else {
                JSONObject().put(
                    "picInfo",
                    JSONObject().put("type", 1).put("pic", "miui.focus.pic_focus_badge")
                )
            }

            val bigIslandArea = JSONObject()
                .put(
                    "imageTextInfoLeft",
                    JSONObject()
                        .put("type", 1)
                        .put("picInfo", JSONObject().put("type", 1).put("pic", "miui.focus.pic_focus_badge"))
                )
                .put(
                    "sameWidthDigitInfo",
                    JSONObject()
                        .put("timerInfo", timerInfoObj)
                        .put("showHighlightColor", true)
                )

            val paramIsland = JSONObject()
                .put("islandProperty", 1)
                .put("islandPriority", 2)
                .put("dismissIsland", false)
                .put("needCloseAnimation", true)
                .put("highlightColor", accentColor)
                .put("smallIslandArea", smallIslandArea)
                .put("bigIslandArea", bigIslandArea)

            val tickerText = cleanSubject ?: "FocusLock"
            val paramV2 = JSONObject()
                .put("protocol", 3)
                .put("business", "focus_timer")
                .put("ticker", tickerText)
                .put("updatable", true)
                .put("enableFloat", shouldFloat)
                .put("islandFirstFloat", false)
                .put("isShowNotification", true)
                .put("showSmallIcon", false)
                .put("smallWindowInfo", JSONObject().put("smallWindowTarget", "${context.packageName}.MainActivity"))
                .put("highlightInfo", highlightInfo)
                .put("actions", actionsArr)
                .put("param_island", paramIsland)
            if (shouldFloat) {
                paramV2.put("reopen", true)
            }

            val payload = JSONObject().put("param_v2", paramV2)

            notification.extras.putString("miui.focus.param", payload.toString())
            notification.extras.putString("miui.focus.ticker", tickerText)
            notification.extras.putBundle("miui.focus.pics", picsBundle)
            notification.extras.putBundle("miui.focus.actions", actionsBundle)
        } catch (_: Throwable) {}
    }
}
