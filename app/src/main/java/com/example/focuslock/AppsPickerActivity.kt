package com.example.focuslock

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import java.util.Locale

class AppsPickerActivity : Activity() {

    private lateinit var rootPicker: LinearLayout
    private lateinit var tvPickerTitle: TextView
    private lateinit var tvPickerCount: TextView
    private lateinit var etSearch: EditText
    private lateinit var btnFilterSelected: Button
    private lateinit var btnSortType: Button
    private lateinit var btnClearAll: Button
    private lateinit var lvApps: ListView

    private var currentLang = "en"
    private var showSelectedOnly = false
    private var sortByUsage = false
    private var allApps: List<AppInfo> = emptyList()
    private var usageMap: Map<String, Long> = emptyMap()
    private var filteredApps: List<AppInfo> = emptyList()
    private var blockedPackages = mutableSetOf<String>()
    private lateinit var adapter: AppsAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(
                OVERRIDE_TRANSITION_CLOSE,
                R.anim.slide_in_left,
                R.anim.slide_out_right
            )
        }
        setContentView(R.layout.activity_apps_picker)

        rootPicker = findViewById(R.id.rootPicker)
        UiUtils.applySystemBarInsets(rootPicker)

        tvPickerTitle = findViewById(R.id.tvPickerTitle)
        tvPickerCount = findViewById(R.id.tvPickerCount)
        etSearch = findViewById(R.id.etSearch)
        btnFilterSelected = findViewById(R.id.btnFilterSelected)
        btnSortType = findViewById(R.id.btnSortType)
        btnClearAll = findViewById(R.id.btnClearAll)
        lvApps = findViewById(R.id.lvApps)

        currentLang = FocusStateManager.getLanguage(this)
        sortByUsage = FocusStateManager.isSortByUsage(this)
        blockedPackages = FocusStateManager.getBlockedPackages(this).toMutableSet()

        val strings = AppStrings.get(currentLang)
        window.decorView.layoutDirection =
            if (strings.isRtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR

        tvPickerTitle.text = strings.pickerTitle
        etSearch.hint = strings.searchHint
        btnClearAll.text = strings.clearAll

        adapter = AppsAdapter()
        lvApps.adapter = adapter

        btnFilterSelected.setOnClickListener {
            showSelectedOnly = !showSelectedOnly
            updateControlStyles()
            filterAndSortApps()
        }

        btnSortType.setOnClickListener {
            if (!sortByUsage && !FocusStateManager.hasUsageStatsPermission(this)) {
                Toast.makeText(this, strings.toastNeedUsagePerm, Toast.LENGTH_SHORT).show()
                startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
                return@setOnClickListener
            }
            sortByUsage = !sortByUsage
            FocusStateManager.setSortByUsage(this, sortByUsage)
            updateControlStyles()
            filterAndSortApps()
        }

        btnClearAll.setOnClickListener {
            if (FocusStateManager.isRunning(this)) {
                Toast.makeText(this, strings.toastCannotEditWhileRunning, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            blockedPackages.clear()
            FocusStateManager.setBlockedPackages(this, blockedPackages)
            updateCount()
            filterAndSortApps()
        }

        etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                filterAndSortApps()
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        lvApps.setOnItemClickListener { _, _, position, _ ->
            if (FocusStateManager.isRunning(this)) {
                Toast.makeText(this, strings.toastCannotEditWhileRunning, Toast.LENGTH_SHORT).show()
                return@setOnItemClickListener
            }
            val app = filteredApps[position]
            if (blockedPackages.contains(app.packageName)) {
                blockedPackages.remove(app.packageName)
            } else {
                blockedPackages.add(app.packageName)
            }
            FocusStateManager.setBlockedPackages(this, blockedPackages)
            updateCount()
            adapter.notifyDataSetChanged()
        }

        updateControlStyles()
        updateCount()
    }

    override fun onResume() {
        super.onResume()
        loadAppsAndUsage()
    }

    override fun finish() {
        super.finish()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            @Suppress("DEPRECATION")
            overridePendingTransition(R.anim.slide_in_left, R.anim.slide_out_right)
        }
    }

    private fun updateControlStyles() {
        val strings = AppStrings.get(currentLang)
        btnFilterSelected.text = if (showSelectedOnly) strings.filterSelectedOnly else strings.filterAll
        btnFilterSelected.setBackgroundResource(
            if (showSelectedOnly) R.drawable.bg_chip_active else R.drawable.bg_chip
        )

        btnSortType.text = if (sortByUsage) strings.sortByUsage else strings.sortByName
        btnSortType.setBackgroundResource(
            if (sortByUsage) R.drawable.bg_chip_active else R.drawable.bg_chip
        )
    }

    private fun updateCount() {
        val strings = AppStrings.get(currentLang)
        tvPickerCount.text = strings.selectedAppsCount(blockedPackages.size)
    }

    private fun loadAppsAndUsage() {
        Thread {
            val apps = FocusStateManager.getInstalledUserApps(this)
            val usage = FocusStateManager.getAppUsageMap(this, days = 1)
            runOnUiThread {
                allApps = apps
                usageMap = usage
                filterAndSortApps()
            }
        }.start()
    }

    private fun filterAndSortApps() {
        val query = etSearch.text?.toString().orEmpty()
        val filtered = allApps.filter { app ->
            val matchesQuery = query.isBlank() || app.name.contains(query, ignoreCase = true)
            val matchesFilter = !showSelectedOnly || blockedPackages.contains(app.packageName)
            matchesQuery && matchesFilter
        }
        filteredApps = if (sortByUsage) {
            filtered.sortedWith(
                compareByDescending<AppInfo> { usageMap[it.packageName] ?: 0L }
                    .thenBy { it.name.lowercase(Locale.getDefault()) }
            )
        } else {
            filtered.sortedBy { it.name.lowercase(Locale.getDefault()) }
        }
        adapter.notifyDataSetChanged()
    }

    inner class AppsAdapter : BaseAdapter() {
        override fun getCount(): Int = filteredApps.size
        override fun getItem(position: Int): AppInfo = filteredApps[position]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val view = convertView ?: LayoutInflater.from(this@AppsPickerActivity)
                .inflate(R.layout.item_app, parent, false)

            val app = getItem(position)
            val isSelected = blockedPackages.contains(app.packageName)
            val strings = AppStrings.get(currentLang)
            val usageMs = usageMap[app.packageName] ?: 0L

            val root = view.findViewById<LinearLayout>(R.id.itemRoot)
            val icon = view.findViewById<ImageView>(R.id.ivAppIcon)
            val name = view.findViewById<TextView>(R.id.tvAppName)
            val pkg = view.findViewById<TextView>(R.id.tvPackageName)
            val badge = view.findViewById<TextView>(R.id.tvSelectedBadge)

            icon.setImageDrawable(app.icon)
            name.text = app.name
            pkg.text = if (usageMs > 0L) {
                "${FocusStateManager.formatUsageShort(usageMs)}  •  ${app.packageName}"
            } else {
                app.packageName
            }
            badge.text = strings.lockedBadge
            badge.visibility = if (isSelected) View.VISIBLE else View.GONE
            root.setBackgroundResource(if (isSelected) R.drawable.bg_glass_selected else R.drawable.bg_glass_card)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                root.outlineSpotShadowColor = Color.parseColor(if (isSelected) "#34D399" else "#064E3B")
            }
            return view
        }
    }
}
