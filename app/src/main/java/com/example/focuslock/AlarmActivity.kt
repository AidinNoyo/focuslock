package com.example.focuslock

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.ProgressBar
import android.widget.TextView

class AlarmActivity : Activity() {

    private var bellAnimator: ObjectAnimator? = null
    private lateinit var pbVolume: ProgressBar
    private lateinit var tvVolumePct: TextView
    private var isFa = false

    private val stateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (!TimerAlarmService.isRinging) {
                finish()
            } else {
                updateVolumeMeter()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        setContentView(R.layout.activity_alarm)
        UiUtils.applySystemBarInsets(findViewById(R.id.alarmRoot))

        isFa = FocusStateManager.getLanguage(this) == "fa"
        window.decorView.layoutDirection = if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR

        pbVolume = findViewById(R.id.pbAlarmVolume)
        tvVolumePct = findViewById(R.id.tvAlarmRampPercent)

        bindInfo()
        startPulseAnimation()

        findViewById<View>(R.id.btnAlarmDismiss).setOnClickListener {
            TimerAlarmHelper.dismissActiveAlarm(this)
            finish()
        }
        findViewById<View>(R.id.btnAlarmSnooze).setOnClickListener {
            TimerAlarmHelper.snoozeActiveAlarm(this)
            finish()
        }
    }

    private fun bindInfo() {
        val isTest = TimerAlarmService.activeIsTest
        val subj = TimerAlarmService.activeSubjectName
        val totalMs = TimerAlarmService.activeTotalMs
        val dur = if (totalMs > 0L) StudyManager.formatDuration(totalMs, isFa) else ""
        val snoozeMin = TimerAlarmHelper.getSnoozeMinutes(this)

        findViewById<TextView>(R.id.tvAlarmTopBadge).text = when {
            isTest -> if (isFa) "تست آلارم شیائومی" else "ALARM TEST"
            else -> if (isFa) "پایان تایمر تمرکز" else "TIMER COMPLETE"
        }

        val tvSubj = findViewById<TextView>(R.id.tvAlarmSubject)
        if (!subj.isNullOrBlank()) {
            tvSubj.text = subj
            tvSubj.visibility = View.VISIBLE
        } else {
            tvSubj.visibility = View.GONE
        }

        findViewById<TextView>(R.id.tvAlarmSubtitle).text = when {
            isTest -> if (isFa) "پخش آزمایشی با افزایش تدریجی صدا" else "Testing gradual crescendo alarm"
            dur.isNotEmpty() -> if (isFa) "$dur مطالعه و تمرکز کامل شد!" else "$dur focus session completed!"
            else -> if (isFa) "زمان تمرکز به پایان رسید" else "Focus session finished"
        }

        val crescendoOn = TimerAlarmHelper.isCrescendoEnabled(this)
        findViewById<TextView>(R.id.tvAlarmRampLabel).text = if (crescendoOn) {
            if (isFa) "افزایش تدریجی صدا (${TimerAlarmHelper.getCrescendoSeconds(this)} ثانیه)"
            else "Gradual Volume (${TimerAlarmHelper.getCrescendoSeconds(this)}s)"
        } else {
            if (isFa) "حداکثر صدا" else "Alarm Volume"
        }

        val btnSnooze = findViewById<TextView>(R.id.btnAlarmSnooze)
        if (isTest) {
            btnSnooze.visibility = View.GONE
        } else {
            btnSnooze.visibility = View.VISIBLE
            btnSnooze.text = if (isFa) "+$snoozeMin دقیقه ادامه تمرکز" else "+$snoozeMin min More Focus"
        }

        findViewById<TextView>(R.id.btnAlarmDismiss).text =
            if (isFa) "خاموش کردن آلارم" else "Dismiss Alarm"

        updateVolumeMeter()
    }

    private fun updateVolumeMeter() {
        val pct = TimerAlarmService.currentVolumePercent.coerceIn(0, 100)
        pbVolume.progress = pct
        tvVolumePct.text = "$pct%"
    }

    private fun startPulseAnimation() {
        val halo = findViewById<View>(R.id.alarmBellHalo)
        bellAnimator = ObjectAnimator.ofFloat(halo, View.SCALE_X, 1f, 1.09f).apply {
            duration = 650L
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener { anim ->
                val v = anim.animatedValue as Float
                halo.scaleY = v
            }
            start()
        }
    }

    @Suppress("UnspecifiedRegisterReceiverFlag")
    override fun onStart() {
        super.onStart()
        if (!TimerAlarmService.isRinging) {
            finish()
            return
        }
        val filter = IntentFilter(TimerAlarmHelper.ACTION_ALARM_STATE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(stateReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(stateReceiver, filter)
        }
        updateVolumeMeter()
    }

    override fun onStop() {
        try { unregisterReceiver(stateReceiver) } catch (_: Exception) {}
        super.onStop()
    }

    override fun onDestroy() {
        bellAnimator?.cancel()
        super.onDestroy()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if ((keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || keyCode == KeyEvent.KEYCODE_VOLUME_UP) &&
            TimerAlarmHelper.isVolumeKeyDismiss(this)
        ) {
            TimerAlarmHelper.dismissActiveAlarm(this)
            finish()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }
}
