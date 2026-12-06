package com.example.focuslock

import android.app.Activity
import android.app.Dialog
import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast

class SettingsActivity : Activity() {

    private var isFa = false
    private var previewPlayer: MediaPlayer? = null
    private var previewingUri: String? = null

    private val alarmStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            updateTestButtonState()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        UiUtils.applySystemBarInsets(findViewById(R.id.settingsRoot))
        findViewById<View>(R.id.btnLangEn).setOnClickListener { setLang("en") }
        findViewById<View>(R.id.btnLangFa).setOnClickListener { setLang("fa") }

        listOf(
            R.id.rowSoonSounds,
            R.id.rowSoonBackup
        ).forEach { id ->
            findViewById<View>(id).isEnabled = false
        }
        findViewById<View>(R.id.rowSoonNotifications).apply {
            isEnabled = true
            isClickable = true
            isFocusable = true
            alpha = 1f
            setOnClickListener { openLiveNotificationSettings() }
        }
        findViewById<View?>(R.id.rowWidgets)?.setOnClickListener { showWidgetHelper() }

        setupAlarmControls()
        render()
    }

    private fun setupAlarmControls() {
        findViewById<View>(R.id.alarmMasterTrack).setOnClickListener {
            val next = !TimerAlarmHelper.isAlarmEnabled(this)
            TimerAlarmHelper.setAlarmEnabled(this, next)
            if (next && FocusStateManager.isRunning(this) && FocusStateManager.getMode(this) == FocusMode.TIMER) {
                TimerAlarmHelper.scheduleTimerAlarm(this, FocusStateManager.getEndTimeMillis(this), FocusStateManager.getTotalDurationMillis(this))
            }
            syncSwitch(
                findViewById(R.id.alarmMasterTrack),
                findViewById(R.id.alarmMasterThumb),
                next,
                shiftDp = 22,
                animate = true
            )
            renderAlarmSection()
        }

        findViewById<View>(R.id.btnExactAlarmBanner).setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                try {
                    val i = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                        data = Uri.parse("package:$packageName")
                    }
                    startActivity(i)
                } catch (_: Exception) {
                    Toast.makeText(this, tr("Open Alarms & Reminders permission in App Info", "دسترسی آلارم دقیق را از تنظیمات برنامه فعال کنید"), Toast.LENGTH_LONG).show()
                }
            }
        }

        findViewById<View>(R.id.rowAlarmSound).setOnClickListener {
            if (!TimerAlarmHelper.isAlarmEnabled(this)) return@setOnClickListener
            showSoundPickerDialog()
        }

        findViewById<View>(R.id.rowCrescendoToggle).setOnClickListener {
            if (!TimerAlarmHelper.isAlarmEnabled(this)) return@setOnClickListener
            val next = !TimerAlarmHelper.isCrescendoEnabled(this)
            TimerAlarmHelper.setCrescendoEnabled(this, next)
            syncSwitch(
                findViewById(R.id.crescendoTrack),
                findViewById(R.id.crescendoThumb),
                next,
                shiftDp = 20,
                animate = true
            )
            renderAlarmSection()
        }

        val sb = findViewById<SeekBar>(R.id.sbAlarmVolume)
        sb.progressTintList = ColorStateList.valueOf(Color.parseColor("#10B981"))
        sb.thumbTintList = ColorStateList.valueOf(Color.parseColor("#34D399"))
        sb.progressBackgroundTintList = ColorStateList.valueOf(Color.parseColor("#33FFFFFF"))
        sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val pct = (progress + 10).coerceIn(10, 100)
                findViewById<TextView>(R.id.tvAlarmMaxVolPct).text = "$pct%"
                if (fromUser) {
                    TimerAlarmHelper.setMaxVolumePercent(this@SettingsActivity, pct)
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        findViewById<View>(R.id.btnTestAlarm).setOnClickListener {
            if (!TimerAlarmHelper.isAlarmEnabled(this)) return@setOnClickListener
            if (TimerAlarmService.isRinging) {
                TimerAlarmHelper.dismissActiveAlarm(this)
            } else {
                TimerAlarmHelper.startTestAlarm(this)
            }
            updateTestButtonState()
        }
    }

    @Suppress("UnspecifiedRegisterReceiverFlag")
    override fun onResume() {
        super.onResume()
        val filter = IntentFilter(TimerAlarmHelper.ACTION_ALARM_STATE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(alarmStateReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(alarmStateReceiver, filter)
        }
        render()
    }

    override fun onPause() {
        stopPreviewSound()
        try { unregisterReceiver(alarmStateReceiver) } catch (_: Exception) {}
        super.onPause()
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_PICK_AUDIO && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            try {
                val takeFlags = (data.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION)
                contentResolver.takePersistableUriPermission(
                    uri,
                    if (takeFlags != 0) takeFlags else Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: Exception) {}
            val title = queryDisplayName(uri) ?: tr("Custom Audio File", "فایل صوتی انتخابی")
            TimerAlarmHelper.setRingtoneSelection(this, uri.toString(), title)
            renderAlarmSection()
            Toast.makeText(this, tr("Alarm sound updated", "صدای آلارم تغییر کرد"), Toast.LENGTH_SHORT).show()
        }
    }

    private fun queryDisplayName(uri: Uri): String? {
        return try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun openLiveNotificationSettings() {
        val intents = mutableListOf<Intent>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
            intents.add(
                Intent(Settings.ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS).apply {
                    putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                }
            )
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            intents.add(
                Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).apply {
                    putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                    putExtra(Settings.EXTRA_CHANNEL_ID, FocusTimerService.CHANNEL_ID)
                }
            )
            intents.add(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                    putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                }
            )
        }
        for (i in intents) {
            try {
                if (i.resolveActivity(packageManager) != null) {
                    startActivity(i)
                    return
                }
            } catch (_: Exception) {}
        }
        Toast.makeText(
            this,
            tr("Open App Info -> Notifications to customize", "تنظیمات برنامه -> اعلان‌ها را بررسی کنید"),
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun showWidgetHelper() {
        val fa = FocusStateManager.getLanguage(this) == "fa"
        val items = arrayOf(
            if (fa) "کنترل کامل فوکوس (زنده + Break)" else "Focus Control (Live + Break)",
            if (fa) "گزارش و نمودار دایره‌ای امروز" else "Today Stats & Study Donut",
            if (fa) "شروع سریع پومودورو (15/25/45/60)" else "Quick Focus (15/25/45/60)",
            if (fa) "انتخاب سریع درس (Study Subjects)" else "Study Subjects Switcher",
            if (fa) "ویجت کپسولی جمع‌وجور (2x1)" else "Compact Lock Pill (2x1)"
        )
        val classes = arrayOf(
            FocusControlWidget::class.java,
            FocusStatsWidget::class.java,
            PomodoroWidget::class.java,
            StudySubjectsWidget::class.java,
            CompactLockWidget::class.java
        )
        android.app.AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(if (fa) "انتخاب ویدجت" else "Choose Widget")
            .setItems(items) { _, idx ->
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        val mgr = AppWidgetManager.getInstance(this)
                        val cn = ComponentName(this, classes[idx])
                        if (mgr.isRequestPinAppWidgetSupported) {
                            mgr.requestPinAppWidget(cn, null, null)
                            Toast.makeText(this, if (fa) "ویدجت را تأیید کنید" else "Confirm widget on home screen", Toast.LENGTH_SHORT).show()
                            return@setItems
                        }
                    }
                } catch (_: Exception) {}
                Toast.makeText(this, if (fa) "از صفحه اصلی → Widgets → FocusLock اضافه کنید" else "Home screen → Widgets → FocusLock", Toast.LENGTH_LONG).show()
            }
            .setNegativeButton(if (fa) "بستن" else "Close", null)
            .show()
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        super.onBackPressed()
        overridePendingTransition(R.anim.slide_in_left, R.anim.slide_out_right)
    }

    private fun tr(en: String, fa: String) = if (isFa) fa else en

    private fun setLang(lang: String) {
        FocusStateManager.setLanguage(this, lang)
        render()
        Toast.makeText(this, tr("Language updated", "زبان به‌روز شد"), Toast.LENGTH_SHORT).show()
    }

    private fun render() {
        isFa = FocusStateManager.getLanguage(this) == "fa"
        window.decorView.layoutDirection =
            if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        findViewById<TextView>(R.id.tvSettingsTitle).text = tr("Settings", "تنظیمات")
        findViewById<TextView>(R.id.tvSettingsSubtitle).text =
            tr("Language, alarm & preferences", "زبان، آلارم و تنظیمات")
        findViewById<TextView>(R.id.tvLangHeading).text = tr("Language", "زبان")
        findViewById<TextView>(R.id.tvSoonHeading).text = tr("More options", "گزینه‌های بیشتر")
        findViewById<TextView>(R.id.tvSoonNotifications).apply {
            text = tr("Dynamic Island & Live Updates", "داینامیک آیلند و اعلان زنده")
            setTextColor(Color.parseColor("#ECFDF5"))
        }
        val rowNotif = findViewById<ViewGroup>(R.id.rowSoonNotifications)
        if (rowNotif.childCount > 1) {
            val badge = rowNotif.getChildAt(1) as? TextView
            val liveReady = Build.VERSION.SDK_INT < Build.VERSION_CODES.BAKLAVA ||
                HyperIslandHelper.canPostLiveUpdates(this)
            badge?.text = if (liveReady) tr("active", "فعال") else tr("enable", "فعال‌سازی")
            badge?.setTextColor(
                Color.parseColor(if (liveReady) "#34D399" else "#FBBF24")
            )
        }
        findViewById<TextView>(R.id.tvSoonSounds).text = tr("Focus sounds", "صداهای فوکوس")
        findViewById<TextView>(R.id.tvSoonBackup).text = tr("Cloud backup", "پشتیبان ابری")

        val lang = FocusStateManager.getLanguage(this)
        styleChip(findViewById(R.id.btnLangEn), lang == "en")
        styleChip(findViewById(R.id.btnLangFa), lang == "fa")
        findViewById<TextView?>(R.id.tvWidgetsTitle)?.text = tr("Home widgets", "ویجت‌های صفحه اصلی")
        findViewById<TextView?>(R.id.tvWidgetsDesc)?.text = tr(
            "Control · Stats · Quick 15/25/45 — tap to add",
            "کنترل · آمار · فوکوس ۱۵/۲۵/۴۵ — برای افزودن لمس کنید"
        )
        findViewById<TextView?>(R.id.tvWidgetsBadge)?.text = "5"

        renderAlarmSection()
    }

    private fun renderAlarmSection() {
        val enabled = TimerAlarmHelper.isAlarmEnabled(this)
        findViewById<TextView>(R.id.tvAlarmHeading).text = tr("Alarm Settings", "تنظیمات آلارم")
        findViewById<TextView>(R.id.tvAlarmMasterDesc).text = tr(
            "Ring when Timer countdown completes",
            "به صدا درآمدن آلارم هنگام پایان تایمر"
        )
        syncSwitch(
            findViewById(R.id.alarmMasterTrack),
            findViewById(R.id.alarmMasterThumb),
            enabled,
            shiftDp = 22,
            animate = false
        )

        val exactMissing = enabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            !TimerAlarmHelper.canScheduleExactAlarmsCompat(this)
        findViewById<TextView>(R.id.btnExactAlarmBanner).apply {
            visibility = if (exactMissing) View.VISIBLE else View.GONE
            text = tr(
                "⚠ Tap to allow Exact Alarms for instant lockscreen ringing",
                "⚠ برای زنگ دقیق در حالت قفل صفحه، دسترسی آلارم دقیق را فعال کنید"
            )
        }

        val body = findViewById<ViewGroup>(R.id.layoutAlarmBody)
        body.alpha = if (enabled) 1f else 0.42f
        setChildrenEnabled(body, enabled)

        findViewById<TextView>(R.id.tvAlarmSoundLbl).text = tr("Default Alarm Sound", "صدای پیش‌فرض آلارم")
        findViewById<TextView>(R.id.tvAlarmSoundVal).text = TimerAlarmHelper.getRingtoneTitle(this, isFa)

        val crescOn = TimerAlarmHelper.isCrescendoEnabled(this)
        findViewById<TextView>(R.id.tvCrescendoLbl).text = tr("Gradual Volume (Xiaomi Style)", "افزایش تدریجی صدا (سبک شیائومی)")
        findViewById<TextView>(R.id.tvCrescendoDesc).text = tr(
            "Starts very quiet & gradually rises until dismissed",
            "شروع از صدای خیلی کم و افزایش آرام تا زمان خاموش کردن"
        )
        syncSwitch(
            findViewById(R.id.crescendoTrack),
            findViewById(R.id.crescendoThumb),
            crescOn,
            shiftDp = 20,
            animate = false
        )

        val durWrap = findViewById<View>(R.id.layoutCrescendoDuration)
        durWrap.visibility = if (crescOn) View.VISIBLE else View.GONE
        findViewById<TextView>(R.id.tvCrescendoDurationLbl).text = tr("Volume ramp duration", "مدت افزایش تدریجی صدا")
        val durRow = findViewById<LinearLayout>(R.id.crescendoChipsRow)
        durRow.removeAllViews()
        val curCrescSec = TimerAlarmHelper.getCrescendoSeconds(this)
        val rampOptions = listOf(10, 20, 30, 45, 60)
        rampOptions.forEachIndexed { idx, sec ->
            val active = sec == curCrescSec
            durRow.addView(TextView(this).apply {
                text = if (isFa) "${sec}ث" else "${sec}s"
                setTextColor(if (active) Color.WHITE else Color.parseColor("#CBD5E1"))
                textSize = 11.5f; setTypeface(null, Typeface.BOLD)
                gravity = Gravity.CENTER
                setBackgroundResource(if (active) R.drawable.bg_chip_active else R.drawable.bg_chip)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                    if (idx < rampOptions.lastIndex) marginEnd = dp(5)
                }
                isEnabled = enabled
                setOnClickListener {
                    if (!enabled) return@setOnClickListener
                    TimerAlarmHelper.setCrescendoSeconds(this@SettingsActivity, sec)
                    renderAlarmSection()
                }
            })
        }

        val maxVol = TimerAlarmHelper.getMaxVolumePercent(this)
        findViewById<TextView>(R.id.tvAlarmMaxVolLbl).text = tr("Max Alarm Volume", "حداکثر بلندی صدای آلارم")
        findViewById<TextView>(R.id.tvAlarmMaxVolPct).text = "$maxVol%"
        findViewById<SeekBar>(R.id.sbAlarmVolume).progress = (maxVol - 10).coerceIn(0, 90)

        val sysAlarmVol = TimerAlarmHelper.getSystemAlarmVolumePercent(this)
        findViewById<TextView>(R.id.tvAlarmSysMutedWarn).apply {
            visibility = if (sysAlarmVol == 0) View.VISIBLE else View.GONE
            text = tr(
                "Note: Phone Alarm stream is at 0% (auto-boost is below)",
                "توجه: صدای آلارم گوشی روی ۰٪ است (تقویت خودکار در پایین فعال است)"
            )
        }

        val togglesHost = findViewById<LinearLayout>(R.id.alarmTogglesHost)
        togglesHost.removeAllViews()
        addToggleRow(
            host = togglesHost,
            title = tr("Vibrate with alarm", "لرزش همراه آلارم"),
            checked = TimerAlarmHelper.isVibrateEnabled(this),
            enabled = enabled,
            showDivider = true
        ) { next -> TimerAlarmHelper.setVibrateEnabled(this, next); renderAlarmSection() }

        addToggleRow(
            host = togglesHost,
            title = tr("Boost sound if alarm is muted", "پخش صدا حتی در سایلنت آلارم"),
            checked = TimerAlarmHelper.isBoostWhenMuted(this),
            enabled = enabled,
            showDivider = true
        ) { next -> TimerAlarmHelper.setBoostWhenMuted(this, next); renderAlarmSection() }

        addToggleRow(
            host = togglesHost,
            title = tr("Full-screen lockscreen alert", "نمایش تمام‌صفحه روی قفل صفحه"),
            checked = TimerAlarmHelper.isFullScreenEnabled(this),
            enabled = enabled,
            showDivider = true
        ) { next -> TimerAlarmHelper.setFullScreenEnabled(this, next); renderAlarmSection() }

        addToggleRow(
            host = togglesHost,
            title = tr("Volume buttons dismiss alarm", "خاموش کردن آلارم با دکمه صدا"),
            checked = TimerAlarmHelper.isVolumeKeyDismiss(this),
            enabled = enabled,
            showDivider = false
        ) { next -> TimerAlarmHelper.setVolumeKeyDismiss(this, next); renderAlarmSection() }

        val timersHost = findViewById<LinearLayout>(R.id.alarmTimersHost)
        timersHost.removeAllViews()

        timersHost.addView(TextView(this).apply {
            text = tr("Quick Extend / Snooze Duration", "مدت تمدید سریع (+دقیقه)")
            setTextColor(Color.WHITE); textSize = 13f; setTypeface(null, Typeface.BOLD)
            setPadding(0, 0, 0, dp(7))
        })
        val snoozeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(32)).apply { bottomMargin = dp(12) }
        }
        val curSnooze = TimerAlarmHelper.getSnoozeMinutes(this)
        val snoozeOpts = listOf(2, 5, 10, 15)
        snoozeOpts.forEachIndexed { idx, mins ->
            val active = mins == curSnooze
            snoozeRow.addView(TextView(this).apply {
                text = if (isFa) "+${mins}د" else "+${mins}m"
                setTextColor(if (active) Color.WHITE else Color.parseColor("#CBD5E1"))
                textSize = 11.5f; setTypeface(null, Typeface.BOLD); gravity = Gravity.CENTER
                setBackgroundResource(if (active) R.drawable.bg_chip_active else R.drawable.bg_chip)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                    if (idx < snoozeOpts.lastIndex) marginEnd = dp(5)
                }
                isEnabled = enabled
                setOnClickListener {
                    if (!enabled) return@setOnClickListener
                    TimerAlarmHelper.setSnoozeMinutes(this@SettingsActivity, mins)
                    renderAlarmSection()
                }
            })
        }
        timersHost.addView(snoozeRow)

        timersHost.addView(TextView(this).apply {
            text = tr("Auto-silence after", "توقف خودکار آلارم بعد از")
            setTextColor(Color.WHITE); textSize = 13f; setTypeface(null, Typeface.BOLD)
            setPadding(0, 0, 0, dp(7))
        })
        val autoRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(32))
        }
        val curAuto = TimerAlarmHelper.getAutoSilenceMinutes(this)
        val autoOpts = listOf(0, 1, 3, 5, 10)
        autoOpts.forEachIndexed { idx, mins ->
            val active = mins == curAuto
            autoRow.addView(TextView(this).apply {
                text = when {
                    mins == 0 && isFa -> "هرگز"
                    mins == 0 -> "Never"
                    isFa -> "${mins}د"
                    else -> "${mins}m"
                }
                setTextColor(if (active) Color.WHITE else Color.parseColor("#CBD5E1"))
                textSize = 11f; setTypeface(null, Typeface.BOLD); gravity = Gravity.CENTER
                setBackgroundResource(if (active) R.drawable.bg_chip_active else R.drawable.bg_chip)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                    if (idx < autoOpts.lastIndex) marginEnd = dp(5)
                }
                isEnabled = enabled
                setOnClickListener {
                    if (!enabled) return@setOnClickListener
                    TimerAlarmHelper.setAutoSilenceMinutes(this@SettingsActivity, mins)
                    renderAlarmSection()
                }
            })
        }
        timersHost.addView(autoRow)

        updateTestButtonState()
    }

    private fun updateTestButtonState() {
        val btn = findViewById<TextView?>(R.id.btnTestAlarm) ?: return
        val ringing = TimerAlarmService.isRinging
        if (ringing) {
            btn.setBackgroundResource(R.drawable.bg_btn_danger)
            btn.setTextColor(Color.WHITE)
            btn.text = tr("Stop Active Alarm", "توقف آلارم فعال")
        } else {
            btn.setBackgroundResource(R.drawable.bg_btn_emerald)
            btn.setTextColor(Color.parseColor("#04120D"))
            btn.text = tr("Test Alarm (Crescendo Preview)", "تست آلارم (پخش تدریجی)")
        }
    }

    private fun addToggleRow(
        host: LinearLayout,
        title: String,
        checked: Boolean,
        enabled: Boolean,
        showDivider: Boolean,
        onToggle: (Boolean) -> Unit
    ) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, dp(6))
            isClickable = enabled
            isEnabled = enabled
        }
        row.addView(TextView(this).apply {
            text = title
            setTextColor(Color.parseColor("#E2E8F0"))
            textSize = 13f
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        val track = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(25))
            setPadding(dp(3), dp(3), dp(3), dp(3))
        }
        val thumb = View(this).apply {
            layoutParams = FrameLayout.LayoutParams(dp(19), dp(19))
            setBackgroundResource(R.drawable.bg_toggle_thumb)
        }
        track.addView(thumb)
        syncSwitch(track, thumb, checked, shiftDp = 19, animate = false)
        row.addView(track)
        row.setOnClickListener {
            if (enabled) onToggle(!checked)
        }
        host.addView(row)

        if (showDivider) {
            host.addView(View(this).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                    topMargin = dp(4); bottomMargin = dp(4)
                }
                setBackgroundColor(Color.parseColor("#16FFFFFF"))
            })
        }
    }

    private fun syncSwitch(track: FrameLayout, thumb: View, on: Boolean, shiftDp: Int, animate: Boolean) {
        track.setBackgroundResource(if (on) R.drawable.bg_toggle_track_on else R.drawable.bg_toggle_track_off)
        val shift = dp(shiftDp).toFloat() * (if (isFa) -1f else 1f)
        val tx = if (on) shift else 0f
        if (animate) thumb.animate().translationX(tx).setDuration(170).setInterpolator(OvershootInterpolator(0.8f)).start()
        else thumb.translationX = tx
    }

    private fun setChildrenEnabled(vg: ViewGroup, enabled: Boolean) {
        for (i in 0 until vg.childCount) {
            val v = vg.getChildAt(i)
            v.isEnabled = enabled
            if (v is ViewGroup) setChildrenEnabled(v, enabled)
        }
    }

    private data class ToneItem(val uri: String?, val title: String)

    private fun loadDeviceAlarmTones(): List<ToneItem> {
        val result = mutableListOf<ToneItem>()
        result.add(ToneItem(null, tr("System Default Alarm", "صدای پیش‌فرض آلارم سیستم")))
        val seen = HashSet<String>()
        val customUri = TimerAlarmHelper.getRingtoneUriString(this)
        fun collect(type: Int) {
            try {
                val rm = RingtoneManager(this)
                rm.setType(type)
                val cursor = rm.cursor ?: return
                var count = 0
                while (cursor.moveToNext() && count < 35) {
                    val title = cursor.getString(RingtoneManager.TITLE_COLUMN_INDEX) ?: continue
                    val uri = rm.getRingtoneUri(cursor.position)?.toString() ?: continue
                    if (seen.add(uri)) {
                        result.add(ToneItem(uri, title))
                        count++
                    }
                }
            } catch (_: Exception) {}
        }
        collect(RingtoneManager.TYPE_ALARM)
        if (result.size < 4) collect(RingtoneManager.TYPE_RINGTONE)
        if (result.size < 4) collect(RingtoneManager.TYPE_NOTIFICATION)
        if (!customUri.isNullOrBlank() && seen.add(customUri)) {
            result.add(1, ToneItem(customUri, TimerAlarmHelper.getRingtoneTitle(this, isFa)))
        }
        return result
    }

    private fun showSoundPickerDialog() {
        val d = Dialog(this)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val tones = loadDeviceAlarmTones()
        var currentUri = TimerAlarmHelper.getRingtoneUriString(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_glass_dialog)
            setPadding(dp(16), dp(16), dp(16), dp(16))
            layoutDirection = if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        }
        root.addView(TextView(this).apply {
            text = tr("Choose Alarm Sound", "انتخاب صدای آلارم")
            setTextColor(Color.WHITE); textSize = 17.5f; setTypeface(null, Typeface.BOLD)
        })
        root.addView(TextView(this).apply {
            text = tr("Tap to select · ▶ to preview", "برای انتخاب لمس کنید · ▶ پیش‌نمایش")
            setTextColor(Color.parseColor("#94A3B8")); textSize = 11.5f
            setPadding(0, dp(3), 0, dp(10))
        })

        root.addView(TextView(this).apply {
            text = tr("+ Pick Audio File (MP3 / OGG / WAV)", "+ انتخاب فایل صوتی از گوشی")
            setTextColor(Color.parseColor("#34D399")); textSize = 13f; setTypeface(null, Typeface.BOLD)
            setBackgroundResource(R.drawable.bg_glass_inner)
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(11), dp(12), dp(11))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10) }
            setOnClickListener {
                stopPreviewSound()
                d.dismiss()
                val pick = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "audio/*"
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                }
                try {
                    @Suppress("DEPRECATION")
                    startActivityForResult(pick, REQ_PICK_AUDIO)
                } catch (_: Exception) {
                    Toast.makeText(this@SettingsActivity, tr("File picker unavailable", "دسترسی به فایل ممکن نیست"), Toast.LENGTH_SHORT).show()
                }
            }
        })

        val listHost = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(310))
            addView(listHost)
        }
        root.addView(scroll)

        lateinit var rebuild: () -> Unit
        rebuild = {
            listHost.removeAllViews()
            tones.forEach { item ->
                val isSelected = (item.uri == null && currentUri == null) ||
                    (item.uri != null && item.uri == currentUri)
                val previewKey = item.uri ?: "__DEFAULT__"
                val isPlayingThis = previewingUri == previewKey && previewPlayer != null

                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    setBackgroundResource(if (isSelected) R.drawable.bg_glass_selected else R.drawable.bg_glass_inner)
                    setPadding(dp(12), dp(9), dp(8), dp(9))
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6) }
                }

                row.addView(View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(10), dp(10)).apply { marginEnd = dp(10) }
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(if (isSelected) Color.parseColor("#34D399") else Color.parseColor("#33FFFFFF"))
                    }
                })

                row.addView(TextView(this).apply {
                    text = item.title
                    setTextColor(if (isSelected) Color.WHITE else Color.parseColor("#CBD5E1"))
                    textSize = 13f
                    if (isSelected) setTypeface(null, Typeface.BOLD)
                    maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                })

                row.addView(TextView(this).apply {
                    text = if (isPlayingThis) "■" else "▶"
                    setTextColor(if (isPlayingThis) Color.parseColor("#EF4444") else Color.parseColor("#34D399"))
                    textSize = 14f; gravity = Gravity.CENTER
                    setBackgroundResource(R.drawable.bg_chip)
                    setPadding(dp(11), dp(5), dp(11), dp(5))
                    setOnClickListener {
                        if (isPlayingThis) {
                            stopPreviewSound()
                        } else {
                            playPreviewSound(item.uri, previewKey) { rebuild() }
                        }
                        rebuild()
                    }
                })

                row.setOnClickListener {
                    currentUri = item.uri
                    TimerAlarmHelper.setRingtoneSelection(this@SettingsActivity, item.uri, item.title)
                    renderAlarmSection()
                    rebuild()
                }
                listHost.addView(row)
            }
        }
        rebuild()

        root.addView(TextView(this).apply {
            text = tr("Done", "تأیید و بستن")
            setTextColor(Color.parseColor("#04120D")); textSize = 14f; setTypeface(null, Typeface.BOLD)
            setBackgroundResource(R.drawable.bg_btn_emerald)
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(11), dp(14), dp(11))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) }
            setOnClickListener {
                stopPreviewSound()
                d.dismiss()
            }
        })

        d.setOnDismissListener { stopPreviewSound() }
        d.setContentView(root)
        val w = (resources.displayMetrics.widthPixels * 0.92f).toInt().coerceAtMost(dp(440))
        d.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(w, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        d.show()
    }

    private fun playPreviewSound(uriStr: String?, key: String, onStopped: () -> Unit) {
        stopPreviewSound()
        val uri = if (uriStr != null) {
            try { Uri.parse(uriStr) } catch (_: Exception) { null }
        } else {
            try {
                RingtoneManager.getActualDefaultRingtoneUri(this, RingtoneManager.TYPE_ALARM)
                    ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                    ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            } catch (_: Exception) { null }
        } ?: return

        try {
            val mp = MediaPlayer()
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            mp.setDataSource(this, uri)
            mp.isLooping = false
            val vol = (TimerAlarmHelper.getMaxVolumePercent(this) / 100f).coerceIn(0.1f, 1.0f)
            mp.setOnCompletionListener {
                stopPreviewSound()
                onStopped()
            }
            mp.prepare()
            mp.setVolume(vol, vol)
            mp.start()
            previewPlayer = mp
            previewingUri = key
        } catch (_: Exception) {
            stopPreviewSound()
            Toast.makeText(this, tr("Cannot play this audio", "امکان پخش این صدا وجود ندارد"), Toast.LENGTH_SHORT).show()
        }
    }

    private fun stopPreviewSound() {
        previewingUri = null
        try {
            previewPlayer?.apply {
                if (isPlaying) stop()
                release()
            }
        } catch (_: Exception) {}
        previewPlayer = null
    }

    private fun styleChip(tv: TextView, active: Boolean) {
        tv.setBackgroundResource(if (active) R.drawable.bg_chip_active else R.drawable.bg_chip)
        tv.setTextColor(if (active) Color.WHITE else Color.parseColor("#CBD5E1"))
    }

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    companion object {
        private const val REQ_PICK_AUDIO = 4091
    }
}
