package com.example.focuslock

import android.app.Activity
import android.app.AlertDialog
import android.app.TimePickerDialog
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.transition.TransitionManager
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.util.Calendar

class RulesActivity : Activity() {

    private lateinit var rootRules: LinearLayout
    private lateinit var tvRulesTitle: TextView
    private lateinit var btnTabSchedules: Button
    private lateinit var btnTabGroups: Button
    private lateinit var btnTabLimits: Button
    private lateinit var btnAddRuleAction: Button
    private lateinit var tvRulesEmpty: TextView
    private lateinit var rulesContainer: LinearLayout

    private var currentLang = "en"
    private var activeTab = 0 // 0: Schedules, 1: Groups, 2: Limits
    private var allApps: List<AppInfo> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(
                OVERRIDE_TRANSITION_CLOSE,
                R.anim.slide_in_left,
                R.anim.slide_out_right
            )
        }
        setContentView(R.layout.activity_rules)

        rootRules = findViewById(R.id.rootRules)
        UiUtils.applySystemBarInsets(rootRules)

        tvRulesTitle = findViewById(R.id.tvRulesTitle)
        btnTabSchedules = findViewById(R.id.btnTabSchedules)
        btnTabGroups = findViewById(R.id.btnTabGroups)
        btnTabLimits = findViewById(R.id.btnTabLimits)
        btnAddRuleAction = findViewById(R.id.btnAddRuleAction)
        tvRulesEmpty = findViewById(R.id.tvRulesEmpty)
        rulesContainer = findViewById(R.id.rulesContainer)

        currentLang = FocusStateManager.getLanguage(this)
        val strings = AppStrings.get(currentLang)
        window.decorView.layoutDirection =
            if (strings.isRtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR

        tvRulesTitle.text = strings.rulesTitle
        btnTabSchedules.text = strings.tabSchedules
        btnTabGroups.text = strings.tabGroups
        btnTabLimits.text = strings.tabLimits

        btnTabSchedules.setOnClickListener { switchTab(0) }
        btnTabGroups.setOnClickListener { switchTab(1) }
        btnTabLimits.setOnClickListener { switchTab(2) }

        btnAddRuleAction.setOnClickListener {
            when (activeTab) {
                0 -> openNewScheduleFlow()
                1 -> openGroupEditorDialog(null)
                2 -> openAddLimitFlow()
            }
        }

        Thread {
            val apps = FocusStateManager.getInstalledUserApps(this)
            runOnUiThread {
                allApps = apps
                renderCurrentTab()
            }
        }.start()

        switchTab(0)
    }

    override fun finish() {
        super.finish()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            @Suppress("DEPRECATION")
            overridePendingTransition(R.anim.slide_in_left, R.anim.slide_out_right)
        }
    }

    private fun switchTab(tab: Int) {
        activeTab = tab
        val strings = AppStrings.get(currentLang)
        val tabs = listOf(btnTabSchedules, btnTabGroups, btnTabLimits)
        tabs.forEachIndexed { idx, btn ->
            if (idx == tab) {
                btn.setBackgroundResource(R.drawable.bg_btn_emerald)
                btn.setTextColor(Color.parseColor("#022C22"))
            } else {
                btn.setBackgroundColor(Color.TRANSPARENT)
                btn.setTextColor(Color.parseColor("#94A3B8"))
            }
        }
        btnAddRuleAction.text = when (tab) {
            0 -> strings.addSchedule
            1 -> strings.addGroup
            else -> strings.addLimit
        }
        renderCurrentTab()
    }

    private fun renderCurrentTab() {
        TransitionManager.beginDelayedTransition(rulesContainer)
        rulesContainer.removeAllViews()
        when (activeTab) {
            0 -> renderSchedules()
            1 -> renderGroups()
            2 -> renderLimits()
        }
    }

    private fun renderSchedules() {
        val strings = AppStrings.get(currentLang)
        val schedules = FocusStateManager.getSchedules(this)
        val groupsMap = FocusStateManager.getGroups(this).associateBy { it.id.toString() }

        if (schedules.isEmpty()) {
            tvRulesEmpty.text = strings.noSchedules
            tvRulesEmpty.visibility = View.VISIBLE
            return
        }
        tvRulesEmpty.visibility = View.GONE

        schedules.forEach { rule ->
            val targetLabel = if (rule.targetType == "GROUP") {
                groupsMap[rule.targetId]?.name ?: "Group"
            } else {
                FocusStateManager.resolveAppName(this, rule.targetId)
            }
            val timeRange = "${FocusStateManager.formatTimeOfDay(rule.startMinute)} - ${FocusStateManager.formatTimeOfDay(rule.endMinute)}"
            val card = buildGlassRuleCard(
                title = rule.name,
                subtitle = "$targetLabel  •  $timeRange",
                isEnabled = rule.enabled,
                onToggle = { checked ->
                    val updated = FocusStateManager.getSchedules(this).map {
                        if (it.id == rule.id) it.copy(enabled = checked) else it
                    }
                    FocusStateManager.saveSchedules(this, updated)
                },
                onDelete = {
                    val updated = FocusStateManager.getSchedules(this).filterNot { it.id == rule.id }
                    FocusStateManager.saveSchedules(this, updated)
                    renderCurrentTab()
                }
            )
            rulesContainer.addView(card)
        }
    }

    private fun renderGroups() {
        val strings = AppStrings.get(currentLang)
        val groups = FocusStateManager.getGroups(this)

        if (groups.isEmpty()) {
            tvRulesEmpty.text = strings.noGroups
            tvRulesEmpty.visibility = View.VISIBLE
            return
        }
        tvRulesEmpty.visibility = View.GONE

        groups.forEach { group ->
            val card = buildGlassRuleCard(
                title = group.name,
                subtitle = strings.selectAppsCount(group.packages.size),
                isEnabled = null,
                onToggle = null,
                onDelete = {
                    val updated = FocusStateManager.getGroups(this).filterNot { it.id == group.id }
                    FocusStateManager.saveGroups(this, updated)
                    renderCurrentTab()
                },
                onClick = { openGroupEditorDialog(group) }
            )
            rulesContainer.addView(card)
        }
    }

    private fun renderLimits() {
        val strings = AppStrings.get(currentLang)
        val limits = FocusStateManager.getUsageLimits(this)
        val usageMap = FocusStateManager.getAppUsageMap(this, days = 1)

        if (limits.isEmpty()) {
            tvRulesEmpty.text = strings.noLimits
            tvRulesEmpty.visibility = View.VISIBLE
            return
        }
        tvRulesEmpty.visibility = View.GONE

        limits.forEach { limit ->
            val appName = FocusStateManager.resolveAppName(this, limit.packageName)
            val usedMs = usageMap[limit.packageName] ?: 0L
            val card = buildGlassRuleCard(
                title = appName,
                subtitle = "${FocusStateManager.formatUsageShort(usedMs)} / ${limit.limitMinutes}${strings.minuteUnit}",
                isEnabled = limit.enabled,
                onToggle = { checked ->
                    val updated = FocusStateManager.getUsageLimits(this).map {
                        if (it.packageName == limit.packageName) it.copy(enabled = checked) else it
                    }
                    FocusStateManager.saveUsageLimits(this, updated)
                },
                onDelete = {
                    val updated = FocusStateManager.getUsageLimits(this).filterNot { it.packageName == limit.packageName }
                    FocusStateManager.saveUsageLimits(this, updated)
                    renderCurrentTab()
                }
            )
            rulesContainer.addView(card)
        }
    }

    private fun buildGlassRuleCard(
        title: String,
        subtitle: String,
        isEnabled: Boolean?,
        onToggle: ((Boolean) -> Unit)?,
        onDelete: () -> Unit,
        onClick: (() -> Unit)? = null
    ): LinearLayout {
        val strings = AppStrings.get(currentLang)
        val dp12 = UiUtils.dpToPx(this, 12)
        val dp10 = UiUtils.dpToPx(this, 10)

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundResource(R.drawable.bg_glass_card)
            setPadding(dp12, dp12, dp12, dp12)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp10 }
            if (onClick != null) setOnClickListener { onClick() }
        }

        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val tvTitle = TextView(this).apply {
            text = title
            setTextColor(Color.parseColor("#ECFDF5"))
            textSize = 15f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        val tvSub = TextView(this).apply {
            text = subtitle
            setTextColor(Color.parseColor("#6EE7B7"))
            textSize = 12f
        }
        textCol.addView(tvTitle)
        textCol.addView(tvSub)
        card.addView(textCol)

        if (isEnabled != null && onToggle != null) {
            val sw = Switch(this).apply {
                isChecked = isEnabled
                thumbTintList = ColorStateList.valueOf(
                    Color.parseColor(if (isEnabled) "#34D399" else "#64748B")
                )
                trackTintList = ColorStateList.valueOf(
                    Color.parseColor(if (isEnabled) "#059669" else "#1E293B")
                )
                setOnCheckedChangeListener { _, checked ->
                    thumbTintList = ColorStateList.valueOf(
                        Color.parseColor(if (checked) "#34D399" else "#64748B")
                    )
                    trackTintList = ColorStateList.valueOf(
                        Color.parseColor(if (checked) "#059669" else "#1E293B")
                    )
                    onToggle(checked)
                }
            }
            card.addView(sw)
        }

        val delBtn = Button(this).apply {
            text = strings.delete
            isAllCaps = false
            setTextColor(Color.parseColor("#FCA5A5"))
            setBackgroundResource(R.drawable.bg_chip)
            textSize = 11f
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                UiUtils.dpToPx(this@RulesActivity, 34)
            ).apply { marginStart = UiUtils.dpToPx(this@RulesActivity, 8) }
            setOnClickListener { onDelete() }
        }
        card.addView(delBtn)
        return card
    }

    private fun openNewScheduleFlow() {
        val strings = AppStrings.get(currentLang)
        val options = arrayOf(strings.singleApp, strings.appGroup)
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(strings.chooseTargetType)
            .setItems(options) { _, which ->
                if (which == 0) {
                    pickSingleApp { app ->
                        pickTimeRangeAndSave(app.name, "APP", app.packageName)
                    }
                } else {
                    val groups = FocusStateManager.getGroups(this)
                    if (groups.isEmpty()) {
                        Toast.makeText(this, strings.toastCreateGroupFirst, Toast.LENGTH_SHORT).show()
                        return@setItems
                    }
                    val names = groups.map { it.name }.toTypedArray()
                    AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                        .setTitle(strings.appGroup)
                        .setItems(names) { _, idx ->
                            val g = groups[idx]
                            pickTimeRangeAndSave(g.name, "GROUP", g.id.toString())
                        }
                        .show()
                }
            }
            .show()
    }

    private fun pickTimeRangeAndSave(defaultName: String, targetType: String, targetId: String) {
        val strings = AppStrings.get(currentLang)
        val nameInput = EditText(this).apply {
            hint = strings.scheduleNameHint
            setText(defaultName)
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
        }
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(strings.addSchedule)
            .setView(nameInput)
            .setPositiveButton(strings.pickStartTime) { _, _ ->
                val ruleName = nameInput.text.toString().ifBlank { defaultName }
                TimePickerDialog(this, { _, startH, startM ->
                    TimePickerDialog(this, { _, endH, endM ->
                        val allDays = setOf(
                            Calendar.SUNDAY, Calendar.MONDAY, Calendar.TUESDAY,
                            Calendar.WEDNESDAY, Calendar.THURSDAY, Calendar.FRIDAY, Calendar.SATURDAY
                        )
                        val rule = ScheduleRule(
                            id = System.currentTimeMillis(),
                            name = ruleName,
                            targetType = targetType,
                            targetId = targetId,
                            startMinute = startH * 60 + startM,
                            endMinute = endH * 60 + endM,
                            days = allDays,
                            enabled = true
                        )
                        val current = FocusStateManager.getSchedules(this).toMutableList()
                        current.add(0, rule)
                        FocusStateManager.saveSchedules(this, current)
                        renderCurrentTab()
                    }, 17, 0, true).apply { setTitle(strings.pickEndTime) }.show()
                }, 9, 0, true).apply { setTitle(strings.pickStartTime) }.show()
            }
            .setNegativeButton(strings.cancel, null)
            .show()
    }

    private fun openGroupEditorDialog(existing: AppGroup?) {
        val strings = AppStrings.get(currentLang)
        if (allApps.isEmpty()) return

        val names = allApps.map { it.name }.toTypedArray()
        val checked = BooleanArray(allApps.size) { idx ->
            existing?.packages?.contains(allApps[idx].packageName) == true
        }

        val nameInput = EditText(this).apply {
            hint = strings.groupNameHint
            setText(existing?.name.orEmpty())
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
        }

        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(strings.addGroup)
            .setView(nameInput)
            .setPositiveButton(strings.ok) { _, _ ->
                val groupName = nameInput.text.toString().trim().ifEmpty { "Group" }
                AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                    .setTitle(groupName)
                    .setMultiChoiceItems(names, checked) { _, which, isChecked ->
                        checked[which] = isChecked
                    }
                    .setPositiveButton(strings.ok) { _, _ ->
                        val selectedPkgs = allApps.filterIndexed { i, _ -> checked[i] }
                            .map { it.packageName }.toSet()
                        if (selectedPkgs.isEmpty()) return@setPositiveButton

                        val groups = FocusStateManager.getGroups(this).toMutableList()
                        if (existing != null) {
                            val idx = groups.indexOfFirst { it.id == existing.id }
                            if (idx >= 0) groups[idx] = existing.copy(name = groupName, packages = selectedPkgs)
                        } else {
                            groups.add(0, AppGroup(System.currentTimeMillis(), groupName, selectedPkgs))
                        }
                        FocusStateManager.saveGroups(this, groups)
                        renderCurrentTab()
                    }
                    .setNegativeButton(strings.cancel, null)
                    .show()
            }
            .setNegativeButton(strings.cancel, null)
            .show()
    }

    private fun openAddLimitFlow() {
        val strings = AppStrings.get(currentLang)
        if (!FocusStateManager.hasUsageStatsPermission(this)) {
            Toast.makeText(this, strings.toastNeedUsagePerm, Toast.LENGTH_SHORT).show()
            startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
            return
        }
        pickSingleApp { app ->
            val input = EditText(this).apply {
                inputType = InputType.TYPE_CLASS_NUMBER
                hint = strings.limitMinutesHint
                setText("30")
                setTextColor(Color.WHITE)
                setHintTextColor(Color.GRAY)
            }
            AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle(app.name)
                .setView(input)
                .setPositiveButton(strings.ok) { _, _ ->
                    val mins = input.text.toString().toIntOrNull() ?: return@setPositiveButton
                    if (mins <= 0) return@setPositiveButton
                    val limits = FocusStateManager.getUsageLimits(this)
                        .filterNot { it.packageName == app.packageName }
                        .toMutableList()
                    limits.add(0, AppUsageLimit(app.packageName, mins, enabled = true))
                    FocusStateManager.saveUsageLimits(this, limits)
                    renderCurrentTab()
                }
                .setNegativeButton(strings.cancel, null)
                .show()
        }
    }

    private fun pickSingleApp(onPicked: (AppInfo) -> Unit) {
        if (allApps.isEmpty()) return
        val names = allApps.map { it.name }.toTypedArray()
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setItems(names) { _, which -> onPicked(allApps[which]) }
            .show()
    }
}
