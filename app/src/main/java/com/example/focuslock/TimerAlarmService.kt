package com.example.focuslock

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

class TimerAlarmService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private var mediaPlayer: MediaPlayer? = null
    private var toneGen: ToneGenerator? = null
    private var toneTicker: Runnable? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var savedStreamVolume: Int = -1

    private var crescendoStartMs = 0L
    private var crescendoDurationMs = 20_000L
    private var crescendoEnabled = true
    private var targetGain = 0.85f
    private var targetPct = 85

    private val rampRunnable = object : Runnable {
        override fun run() {
            if (!isRinging) return
            val elapsed = (System.currentTimeMillis() - crescendoStartMs).coerceAtLeast(0L)
            val progress = if (crescendoEnabled && crescendoDurationMs > 0L) {
                (elapsed.toFloat() / crescendoDurationMs.toFloat()).coerceIn(0f, 1f)
            } else {
                1f
            }
            val curve = if (crescendoEnabled) 0.03f + 0.97f * (progress * progress) else 1f
            val vol = (curve * targetGain).coerceIn(0.02f, 1.0f)
            try {
                mediaPlayer?.setVolume(vol, vol)
            } catch (_: Exception) {}

            currentVolumePercent = (curve * targetPct).toInt().coerceIn(2, targetPct)
            TimerAlarmHelper.broadcastAlarmState(this@TimerAlarmService)

            if (progress < 1f) {
                handler.postDelayed(this, 150L)
            }
        }
    }

    private val autoSilenceRunnable = Runnable {
        stopAlarmAndSelf()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_DISMISS_ALARM -> {
                stopAlarmAndSelf()
                return START_NOT_STICKY
            }
            ACTION_SNOOZE_ALARM -> {
                stopAlarmAndSelf()
                TimerAlarmHelper.snoozeActiveAlarm(this)
                return START_NOT_STICKY
            }
        }

        val totalMs = intent?.getLongExtra(TimerAlarmHelper.EXTRA_TOTAL_MS, 0L) ?: 0L
        val subj = intent?.getStringExtra(TimerAlarmHelper.EXTRA_SUBJECT_NAME)?.takeIf { it.isNotBlank() }
        val isTest = intent?.getBooleanExtra(TimerAlarmHelper.EXTRA_IS_TEST, false) ?: false

        activeTotalMs = totalMs
        activeSubjectName = subj
        activeIsTest = isTest
        isRinging = true

        acquireWakeLock()
        createAlarmChannel()
        val notif = buildAlarmNotification(totalMs, subj, isTest)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(ALARM_NOTIFICATION_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(ALARM_NOTIFICATION_ID, notif)
        }

        startSoundAndVibration()

        if (TimerAlarmHelper.isFullScreenEnabled(this)) {
            val uiIntent = Intent(this, AlarmActivity::class.java).apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP
                )
            }
            try {
                startActivity(uiIntent)
            } catch (_: Exception) {}
        }

        val autoMin = TimerAlarmHelper.getAutoSilenceMinutes(this)
        handler.removeCallbacks(autoSilenceRunnable)
        if (autoMin > 0) {
            handler.postDelayed(autoSilenceRunnable, autoMin * 60_000L)
        }

        TimerAlarmHelper.broadcastAlarmState(this)
        return START_NOT_STICKY
    }

    private fun startSoundAndVibration() {
        stopAudioAndVibration()

        crescendoEnabled = TimerAlarmHelper.isCrescendoEnabled(this)
        crescendoDurationMs = TimerAlarmHelper.getCrescendoSeconds(this) * 1000L
        targetPct = TimerAlarmHelper.getMaxVolumePercent(this)
        targetGain = (targetPct / 100f).coerceIn(0.1f, 1.0f)
        crescendoStartMs = System.currentTimeMillis()
        currentVolumePercent = if (crescendoEnabled) 3 else targetPct

        if (TimerAlarmHelper.isBoostWhenMuted(this)) {
            try {
                val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
                val cur = am.getStreamVolume(AudioManager.STREAM_ALARM)
                val max = am.getStreamMaxVolume(AudioManager.STREAM_ALARM).coerceAtLeast(1)
                if (cur == 0) {
                    savedStreamVolume = cur
                    val desired = ((max * targetGain).toInt()).coerceAtLeast(1).coerceAtMost(max)
                    am.setStreamVolume(AudioManager.STREAM_ALARM, desired, 0)
                }
            } catch (_: Exception) {}
        }

        val initialGain = if (crescendoEnabled) (0.03f * targetGain).coerceAtLeast(0.02f) else targetGain
        val uri = TimerAlarmHelper.resolveEffectiveRingtoneUri(this)
        var started = false

        if (uri != null) {
            started = tryPrepareAndStart(uri, initialGain)
        }
        if (!started) {
            val fallback = try {
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                    ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            } catch (_: Exception) { null }
            if (fallback != null && fallback != uri) {
                started = tryPrepareAndStart(fallback, initialGain)
            }
        }
        if (!started) {
            startToneFallback()
        }

        handler.removeCallbacks(rampRunnable)
        handler.post(rampRunnable)

        if (TimerAlarmHelper.isVibrateEnabled(this)) {
            startVibration()
        }
    }

    private fun tryPrepareAndStart(uri: android.net.Uri, initialGain: Float): Boolean {
        return try {
            val mp = MediaPlayer()
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            mp.setDataSource(this, uri)
            mp.isLooping = true
            mp.prepare()
            mp.setVolume(initialGain, initialGain)
            mp.start()
            mediaPlayer = mp
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun startToneFallback() {
        try {
            val tg = ToneGenerator(AudioManager.STREAM_ALARM, targetPct.coerceIn(20, 100))
            toneGen = tg
            val r = object : Runnable {
                override fun run() {
                    if (!isRinging) return
                    try {
                        tg.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 450)
                    } catch (_: Exception) {}
                    handler.postDelayed(this, 1000L)
                }
            }
            toneTicker = r
            handler.post(r)
        } catch (_: Exception) {}
    }

    @Suppress("DEPRECATION")
    private fun startVibration() {
        val pattern = longArrayOf(0L, 450L, 300L, 450L, 900L)
        try {
            val vib = getVibratorCompat() ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val effect = VibrationEffect.createWaveform(pattern, 0)
                val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build()
                vib.vibrate(effect, attrs)
            } else {
                vib.vibrate(pattern, 0)
            }
        } catch (_: Exception) {}
    }

    @Suppress("DEPRECATION")
    private fun getVibratorCompat(): Vibrator? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
                vm.defaultVibrator
            } else {
                getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun stopAudioAndVibration() {
        handler.removeCallbacks(rampRunnable)
        handler.removeCallbacks(autoSilenceRunnable)
        toneTicker?.let { handler.removeCallbacks(it) }
        toneTicker = null
        try {
            mediaPlayer?.apply {
                if (isPlaying) stop()
                release()
            }
        } catch (_: Exception) {}
        mediaPlayer = null
        try { toneGen?.release() } catch (_: Exception) {}
        toneGen = null
        try { getVibratorCompat()?.cancel() } catch (_: Exception) {}

        if (savedStreamVolume >= 0) {
            try {
                val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
                am.setStreamVolume(AudioManager.STREAM_ALARM, savedStreamVolume, 0)
            } catch (_: Exception) {}
            savedStreamVolume = -1
        }
    }

    private fun buildAlarmNotification(totalMs: Long, subj: String?, isTest: Boolean): Notification {
        val fa = FocusStateManager.getLanguage(this) == "fa"
        val durLabel = if (totalMs > 0L) StudyManager.formatDuration(totalMs, fa) else ""
        val title = when {
            isTest -> if (fa) "تست آلارم FocusLock" else "FocusLock Test Alarm"
            subj != null -> if (fa) "زمان «$subj» تمام شد!" else "$subj · Timer Complete!"
            else -> if (fa) "زمان تمرکز به پایان رسید!" else "Focus Timer Complete!"
        }
        val body = when {
            isTest -> if (fa) "افزایش تدریجی صدا فعال است — برای توقف بزنید" else "Gradual alarm active — tap Dismiss to stop"
            durLabel.isNotEmpty() -> if (fa) "$durLabel کامل شد · برای خاموش کردن بزنید" else "$durLabel completed · Tap to dismiss"
            else -> if (fa) "تایمر تمام شد · برای خاموش کردن بزنید" else "Time is up · Tap to dismiss"
        }

        val fullScreenIntent = Intent(this, AlarmActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val fullScreenPi = PendingIntent.getActivity(
            this, 901, fullScreenIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val dismissPi = PendingIntent.getBroadcast(
            this, 902,
            Intent(this, FocusActionReceiver::class.java).setAction(ACTION_DISMISS_ALARM),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val snoozeMins = TimerAlarmHelper.getSnoozeMinutes(this)
        val snoozePi = PendingIntent.getBroadcast(
            this, 903,
            Intent(this, FocusActionReceiver::class.java).setAction(ACTION_SNOOZE_ALARM),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, ALARM_CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }

        builder
            .setContentTitle(title)
            .setContentText(body)
            .setSmallIcon(R.drawable.ic_alarm)
            .setColor(Color.parseColor("#10B981"))
            .setOngoing(true)
            .setAutoCancel(false)
            .setCategory(Notification.CATEGORY_ALARM)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentIntent(fullScreenPi)
            .setFullScreenIntent(fullScreenPi, true)
            .addAction(
                Notification.Action.Builder(
                    null,
                    if (fa) "خاموش کردن" else "Dismiss",
                    dismissPi
                ).build()
            )

        if (!isTest) {
            builder.addAction(
                Notification.Action.Builder(
                    null,
                    if (fa) "+$snoozeMins دقیقه" else "+$snoozeMins min",
                    snoozePi
                ).build()
            )
        }

        return builder.build()
    }

    private fun createAlarmChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                ALARM_CHANNEL_ID,
                "FocusLock Timer Alarm",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                setSound(null, null)
                enableVibration(false)
                setBypassDnd(true)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(channel)
        }
    }

    private fun acquireWakeLock() {
        try {
            if (wakeLock?.isHeld == true) return
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "focuslock:TimerAlarmLock").apply {
                acquire(15 * 60_000L)
            }
        } catch (_: Exception) {}
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Exception) {}
        wakeLock = null
    }

    private fun stopAlarmAndSelf() {
        isRinging = false
        stopAudioAndVibration()
        releaseWakeLock()
        try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (_: Exception) {}
        TimerAlarmHelper.broadcastAlarmState(this)
        stopSelf()
    }

    override fun onDestroy() {
        isRinging = false
        stopAudioAndVibration()
        releaseWakeLock()
        TimerAlarmHelper.broadcastAlarmState(this)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ALARM_CHANNEL_ID = "focuslock_alarm_channel_v1"
        const val ALARM_NOTIFICATION_ID = 1002
        const val ACTION_START_ALARM = "com.example.focuslock.ACTION_START_ALARM"
        const val ACTION_DISMISS_ALARM = "com.example.focuslock.ACTION_DISMISS_ALARM"
        const val ACTION_SNOOZE_ALARM = "com.example.focuslock.ACTION_SNOOZE_ALARM"

        @Volatile var isRinging = false
        @Volatile var currentVolumePercent = 0
        @Volatile var activeTotalMs = 0L
        @Volatile var activeSubjectName: String? = null
        @Volatile var activeIsTest = false
    }
}
