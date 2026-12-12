package org.ny.focuslock

import android.app.Activity
import android.app.DatePickerDialog
import android.app.Dialog
import android.app.TimePickerDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.inputmethod.EditorInfo
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import java.util.Calendar
import java.util.UUID

class TodoActivity : Activity(), CloudSyncManager.SyncListener {

    private var isFa = false
    private var selectedFolderFilter: String = TodoManager.FOLDER_ALL
    private var filterMode: TodoFilterMode = TodoFilterMode.ACTIVE
    private var sortMode: TodoSortMode = TodoSortMode.SMART
    private var quickPriority: TodoPriority = TodoPriority.MEDIUM
    private var searchQuery: String = ""
    private val expandedSubtasksIds = mutableSetOf<String>()

    private lateinit var todoRoot: LinearLayout
    private lateinit var btnTodoBack: TextView
    private lateinit var tvTodoTitle: TextView
    private lateinit var tvTodoSubtitle: TextView
    private lateinit var tvTodoProgressPill: TextView
    private lateinit var btnManageFolders: TextView
    private lateinit var todoFoldersStrip: LinearLayout

    private lateinit var btnQuickPriority: TextView
    private lateinit var etQuickAdd: EditText
    private lateinit var btnOpenDetailedAdd: TextView
    private lateinit var btnQuickAdd: TextView

    private lateinit var tvStatActiveVal: TextView
    private lateinit var tvStatActiveLbl: TextView
    private lateinit var tvStatTodayVal: TextView
    private lateinit var tvStatTodayLbl: TextView
    private lateinit var tvStatOverdueVal: TextView
    private lateinit var tvStatOverdueLbl: TextView
    private lateinit var tvStatDoneVal: TextView
    private lateinit var tvStatDoneLbl: TextView
    private lateinit var todoProgressBar: ProgressBar
    private lateinit var tvProgressHint: TextView

    private lateinit var etTodoSearch: EditText
    private lateinit var btnClearSearch: TextView
    private lateinit var chipFilterActive: TextView
    private lateinit var chipFilterAll: TextView
    private lateinit var chipFilterToday: TextView
    private lateinit var chipFilterHigh: TextView
    private lateinit var chipFilterDone: TextView
    private lateinit var btnTodoSort: TextView
    private lateinit var btnClearCompleted: TextView
    private lateinit var todoListContainer: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_todo)

        todoRoot = findViewById(R.id.todoRoot)
        UiUtils.applySystemBarInsets(todoRoot)

        selectedFolderFilter = TodoManager.getSelectedFolderFilter(this)

        btnTodoBack = findViewById(R.id.btnTodoBack)
        tvTodoTitle = findViewById(R.id.tvTodoTitle)
        tvTodoSubtitle = findViewById(R.id.tvTodoSubtitle)
        tvTodoProgressPill = findViewById(R.id.tvTodoProgressPill)
        btnManageFolders = findViewById(R.id.btnManageFolders)
        todoFoldersStrip = findViewById(R.id.todoFoldersStrip)

        btnQuickPriority = findViewById(R.id.btnQuickPriority)
        etQuickAdd = findViewById(R.id.etQuickAdd)
        btnOpenDetailedAdd = findViewById(R.id.btnOpenDetailedAdd)
        btnQuickAdd = findViewById(R.id.btnQuickAdd)

        tvStatActiveVal = findViewById(R.id.tvStatActiveVal)
        tvStatActiveLbl = findViewById(R.id.tvStatActiveLbl)
        tvStatTodayVal = findViewById(R.id.tvStatTodayVal)
        tvStatTodayLbl = findViewById(R.id.tvStatTodayLbl)
        tvStatOverdueVal = findViewById(R.id.tvStatOverdueVal)
        tvStatOverdueLbl = findViewById(R.id.tvStatOverdueLbl)
        tvStatDoneVal = findViewById(R.id.tvStatDoneVal)
        tvStatDoneLbl = findViewById(R.id.tvStatDoneLbl)
        todoProgressBar = findViewById(R.id.todoProgressBar)
        tvProgressHint = findViewById(R.id.tvProgressHint)

        etTodoSearch = findViewById(R.id.etTodoSearch)
        btnClearSearch = findViewById(R.id.btnClearSearch)
        chipFilterActive = findViewById(R.id.chipFilterActive)
        chipFilterAll = findViewById(R.id.chipFilterAll)
        chipFilterToday = findViewById(R.id.chipFilterToday)
        chipFilterHigh = findViewById(R.id.chipFilterHigh)
        chipFilterDone = findViewById(R.id.chipFilterDone)
        btnTodoSort = findViewById(R.id.btnTodoSort)
        btnClearCompleted = findViewById(R.id.btnClearCompleted)
        todoListContainer = findViewById(R.id.todoListContainer)

        btnTodoBack.setOnClickListener { finish() }
        btnManageFolders.setOnClickListener { showFoldersManagerDialog() }

        btnQuickPriority.setOnClickListener {
            quickPriority = when (quickPriority) {
                TodoPriority.LOW -> TodoPriority.MEDIUM
                TodoPriority.MEDIUM -> TodoPriority.HIGH
                TodoPriority.HIGH -> TodoPriority.URGENT
                TodoPriority.URGENT -> TodoPriority.LOW
            }
            updateQuickPriorityBadge()
        }

        btnQuickAdd.setOnClickListener { submitQuickAdd() }
        etQuickAdd.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                submitQuickAdd()
                true
            } else {
                false
            }
        }

        btnOpenDetailedAdd.setOnClickListener {
            val draft = etQuickAdd.text?.toString()?.trim().orEmpty()
            val defaultFolder = when (selectedFolderFilter) {
                TodoManager.FOLDER_ALL, TodoManager.FOLDER_UNGROUPED -> null
                else -> selectedFolderFilter
            }
            showTaskEditorDialog(
                existing = null,
                prefillTitle = draft,
                prefillFolderId = defaultFolder,
                prefillPriority = quickPriority
            ) {
                if (draft.isNotEmpty()) etQuickAdd.setText("")
            }
        }

        etTodoSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                searchQuery = s?.toString()?.trim().orEmpty()
                btnClearSearch.visibility = if (searchQuery.isNotEmpty()) View.VISIBLE else View.GONE
                renderTasks()
            }
        })

        btnClearSearch.setOnClickListener { etTodoSearch.setText("") }

        chipFilterActive.setOnClickListener { selectFilter(TodoFilterMode.ACTIVE) }
        chipFilterAll.setOnClickListener { selectFilter(TodoFilterMode.ALL) }
        chipFilterToday.setOnClickListener { selectFilter(TodoFilterMode.TODAY) }
        chipFilterHigh.setOnClickListener { selectFilter(TodoFilterMode.HIGH_PRIORITY) }
        chipFilterDone.setOnClickListener { selectFilter(TodoFilterMode.COMPLETED) }

        btnTodoSort.setOnClickListener {
            sortMode = when (sortMode) {
                TodoSortMode.SMART -> TodoSortMode.DUE_DATE
                TodoSortMode.DUE_DATE -> TodoSortMode.PRIORITY
                TodoSortMode.PRIORITY -> TodoSortMode.NEWEST
                TodoSortMode.NEWEST -> TodoSortMode.SMART
            }
            updateFilterAndSortUi()
            renderTasks()
        }

        btnClearCompleted.setOnClickListener {
            val scopeName = resolveCurrentFolderLabel()
            val count = getCompletedCountInCurrentFolder()
            if (count <= 0) return@setOnClickListener
            showDeleteConfirmDialog(
                title = tr("Clear Completed Tasks", "پاک کردن کارهای انجام‌شده"),
                message = tr(
                    "Remove $count completed task(s) from \"$scopeName\"?",
                    "آیا مطمئن هستید که می‌خواهید $count کار انجام‌شده در «$scopeName» را حذف کنید؟"
                )
            ) {
                TodoManager.clearCompleted(this, selectedFolderFilter)
                refreshAll()
            }
        }

        refreshAll()
    }

    override fun onResume() {
        CloudSyncManager.addListener(this)
        super.onResume()
        refreshAll()
    }

    override fun onPause() {
        CloudSyncManager.removeListener(this)
        super.onPause()
    }

    override fun onCloudDataUpdated() {
        if (!isFinishing && !isDestroyed) refreshAll()
    }

    override fun finish() {
        super.finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(R.anim.slide_in_left, R.anim.slide_out_right)
    }

    private fun tr(en: String, fa: String): String = if (isFa) fa else en
    private fun dp(v: Int): Int = UiUtils.dpToPx(this, v)

    private fun refreshAll() {
        isFa = TodoManager.isPersian(this)
        todoRoot.layoutDirection = if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR

        val folders = TodoManager.getFolders(this)
        if (selectedFolderFilter != TodoManager.FOLDER_ALL &&
            selectedFolderFilter != TodoManager.FOLDER_UNGROUPED &&
            folders.none { it.id == selectedFolderFilter }
        ) {
            selectedFolderFilter = TodoManager.FOLDER_ALL
            TodoManager.setSelectedFolderFilter(this, selectedFolderFilter)
        }

        btnTodoBack.text = if (isFa) "→" else "←"
        tvTodoTitle.text = tr("To-Do List", "لیست کارها")
        btnManageFolders.text = tr("Folders", "پوشه‌ها")
        etQuickAdd.hint = tr("Quick add a task...", "افزودن سریع کار...")
        btnOpenDetailedAdd.text = tr("Details", "جزئیات")
        etTodoSearch.hint = tr("Search tasks, notes, subtasks...", "جستجو در عنوان، یادداشت و زیرکارها...")

        tvStatActiveLbl.text = tr("Active", "فعال")
        tvStatTodayLbl.text = tr("Today", "امروز")
        tvStatOverdueLbl.text = tr("Overdue", "گذشته")
        tvStatDoneLbl.text = tr("Done", "انجام‌شده")
        btnClearCompleted.text = tr("Clear Done", "پاکسازی انجام‌شده‌ها")

        updateQuickPriorityBadge()
        renderFoldersStrip()
        updateStatsAndHeader()
        updateFilterAndSortUi()
        renderTasks()
    }

    private fun updateQuickPriorityBadge() {
        val c = Color.parseColor(quickPriority.colorHex)
        btnQuickPriority.text = quickPriority.badgeText
        btnQuickPriority.setTextColor(c)
        btnQuickPriority.background = GradientDrawable().apply {
            setColor(Color.argb(38, Color.red(c), Color.green(c), Color.blue(c)))
            setStroke(dp(1), Color.argb(140, Color.red(c), Color.green(c), Color.blue(c)))
            cornerRadius = dp(10).toFloat()
        }
    }

    private fun submitQuickAdd() {
        val title = etQuickAdd.text?.toString()?.trim().orEmpty()
        if (title.isEmpty()) {
            Toast.makeText(this, tr("Enter a task title", "عنوان کار را وارد کنید"), Toast.LENGTH_SHORT).show()
            return
        }
        val targetFolderId = when (selectedFolderFilter) {
            TodoManager.FOLDER_ALL, TodoManager.FOLDER_UNGROUPED -> null
            else -> selectedFolderFilter
        }
        val item = TodoItem(
            id = UUID.randomUUID().toString(),
            folderId = targetFolderId,
            title = title,
            priority = quickPriority
        )
        TodoManager.addOrUpdateItem(this, item)
        etQuickAdd.setText("")
        if (filterMode == TodoFilterMode.COMPLETED) {
            filterMode = TodoFilterMode.ACTIVE
        }
        refreshAll()
    }

    private fun selectFilter(mode: TodoFilterMode) {
        filterMode = mode
        updateFilterAndSortUi()
        renderTasks()
    }

    private fun updateFilterAndSortUi() {
        val chipMap = listOf(
            chipFilterActive to TodoFilterMode.ACTIVE,
            chipFilterAll to TodoFilterMode.ALL,
            chipFilterToday to TodoFilterMode.TODAY,
            chipFilterHigh to TodoFilterMode.HIGH_PRIORITY,
            chipFilterDone to TodoFilterMode.COMPLETED
        )
        chipFilterActive.text = tr("Active", "فعال")
        chipFilterAll.text = tr("All", "همه")
        chipFilterToday.text = tr("Today", "امروز")
        chipFilterHigh.text = tr("High+", "مهم")
        chipFilterDone.text = tr("Done", "انجام‌شده")

        chipMap.forEach { (view, mode) ->
            val selected = filterMode == mode
            view.setBackgroundResource(if (selected) R.drawable.bg_chip_active else R.drawable.bg_chip)
            view.setTextColor(Color.parseColor(if (selected) "#34D399" else "#CBD5E1"))
        }

        val sortLabel = when (sortMode) {
            TodoSortMode.SMART -> tr("Sort: Smart", "مرتب: هوشمند")
            TodoSortMode.DUE_DATE -> tr("Sort: Due", "مرتب: موعد")
            TodoSortMode.PRIORITY -> tr("Sort: Priority", "مرتب: اولویت")
            TodoSortMode.NEWEST -> tr("Sort: Newest", "مرتب: جدیدترین")
        }
        btnTodoSort.text = sortLabel

        val completedInScope = getCompletedCountInCurrentFolder()
        btnClearCompleted.visibility = if (completedInScope > 0) View.VISIBLE else View.GONE
    }

    private fun itemsInSelectedFolder(): List<TodoItem> {
        val all = TodoManager.getItems(this)
        return when (selectedFolderFilter) {
            TodoManager.FOLDER_ALL -> all
            TodoManager.FOLDER_UNGROUPED -> all.filter { it.folderId == null }
            else -> all.filter { it.folderId == selectedFolderFilter }
        }
    }

    private fun getCompletedCountInCurrentFolder(): Int = itemsInSelectedFolder().count { it.isDone }

    private fun resolveCurrentFolderLabel(): String {
        return when (selectedFolderFilter) {
            TodoManager.FOLDER_ALL -> tr("All Tasks", "همه کارها")
            TodoManager.FOLDER_UNGROUPED -> tr("General", "عمومی")
            else -> TodoManager.getFolders(this).firstOrNull { it.id == selectedFolderFilter }?.name
                ?: tr("Folder", "پوشه")
        }
    }

    private fun updateStatsAndHeader() {
        val scoped = itemsInSelectedFolder()
        val active = scoped.count { !it.isDone }
        val done = scoped.count { it.isDone }
        val total = scoped.size
        val today = scoped.count { !it.isDone && TodoManager.isDueToday(it) }
        val overdue = scoped.count { !it.isDone && TodoManager.isOverdue(it) }
        val pct = if (total > 0) ((done * 100f) / total).toInt().coerceIn(0, 100) else 0

        tvStatActiveVal.text = active.toString()
        tvStatTodayVal.text = today.toString()
        tvStatOverdueVal.text = overdue.toString()
        tvStatDoneVal.text = done.toString()
        todoProgressBar.progress = pct
        tvTodoProgressPill.text = "$done/$total"
        tvProgressHint.text = tr(
            "$pct% completed ($done of $total in ${resolveCurrentFolderLabel()})",
            "$pct٪ تکمیل شده ($done از $total در «${resolveCurrentFolderLabel()}»)"
        )
        tvTodoSubtitle.text = "${resolveCurrentFolderLabel()} • " + tr("$active pending", "$active کار باقی‌مانده")
    }

    private fun renderFoldersStrip() {
        todoFoldersStrip.removeAllViews()
        val folders = TodoManager.getFolders(this)
        val allItems = TodoManager.getItems(this)

        fun buildChip(
            label: String,
            count: Int,
            colorHex: String?,
            selected: Boolean,
            onClick: () -> Unit,
            onLongClick: (() -> Unit)? = null
        ): LinearLayout {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true
                isFocusable = true
                setPadding(dp(11), dp(7), dp(11), dp(7))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(8) }
                if (colorHex != null) {
                    val c = Color.parseColor(colorHex)
                    background = GradientDrawable().apply {
                        setColor(if (selected) Color.argb(60, Color.red(c), Color.green(c), Color.blue(c)) else Color.parseColor("#B308100D"))
                        setStroke(dp(1), if (selected) c else Color.argb(75, Color.red(c), Color.green(c), Color.blue(c)))
                        cornerRadius = dp(12).toFloat()
                    }
                } else {
                    setBackgroundResource(if (selected) R.drawable.bg_chip_active else R.drawable.bg_chip)
                }
                setOnClickListener { onClick() }
                if (onLongClick != null) {
                    setOnLongClickListener {
                        onLongClick()
                        true
                    }
                }
            }
            if (colorHex != null) {
                row.addView(View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(8), dp(8)).apply { marginEnd = dp(6) }
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(Color.parseColor(colorHex))
                    }
                })
            }
            row.addView(TextView(this).apply {
                text = if (count > 0) "$label ($count)" else label
                textSize = 12f
                setTypeface(null, Typeface.BOLD)
                setTextColor(if (selected) Color.WHITE else Color.parseColor("#CBD5E1"))
            })
            return row
        }

        val allActive = allItems.count { !it.isDone }
        todoFoldersStrip.addView(
            buildChip(
                label = tr("All", "همه"),
                count = allActive,
                colorHex = null,
                selected = selectedFolderFilter == TodoManager.FOLDER_ALL,
                onClick = {
                    selectedFolderFilter = TodoManager.FOLDER_ALL
                    TodoManager.setSelectedFolderFilter(this, selectedFolderFilter)
                    refreshAll()
                }
            )
        )

        val ungroupedActive = allItems.count { it.folderId == null && !it.isDone }
        todoFoldersStrip.addView(
            buildChip(
                label = tr("General", "عمومی"),
                count = ungroupedActive,
                colorHex = null,
                selected = selectedFolderFilter == TodoManager.FOLDER_UNGROUPED,
                onClick = {
                    selectedFolderFilter = TodoManager.FOLDER_UNGROUPED
                    TodoManager.setSelectedFolderFilter(this, selectedFolderFilter)
                    refreshAll()
                }
            )
        )

        folders.forEach { folder ->
            val folderActive = allItems.count { it.folderId == folder.id && !it.isDone }
            todoFoldersStrip.addView(
                buildChip(
                    label = folder.name,
                    count = folderActive,
                    colorHex = folder.colorHex,
                    selected = selectedFolderFilter == folder.id,
                    onClick = {
                        selectedFolderFilter = folder.id
                        TodoManager.setSelectedFolderFilter(this, selectedFolderFilter)
                        refreshAll()
                    },
                    onLongClick = { showFolderEditorDialog(folder) }
                )
            )
        }

        todoFoldersStrip.addView(TextView(this).apply {
            text = tr("+ Folder", "+ پوشه جدید")
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#34D399"))
            setBackgroundResource(R.drawable.bg_chip)
            setPadding(dp(12), dp(7), dp(12), dp(7))
            isClickable = true
            isFocusable = true
            setOnClickListener { showFolderEditorDialog(null) }
        })
    }

    private fun renderTasks() {
        todoListContainer.removeAllViews()
        val foldersById = TodoManager.getFolders(this).associateBy { it.id }
        val subjectsById = StudyManager.getSubjects(this).associateBy { it.id }

        var list = itemsInSelectedFolder()
        list = when (filterMode) {
            TodoFilterMode.ACTIVE -> list.filter { !it.isDone }
            TodoFilterMode.ALL -> list
            TodoFilterMode.TODAY -> list.filter { !it.isDone && (TodoManager.isDueToday(it) || TodoManager.isOverdue(it)) }
            TodoFilterMode.HIGH_PRIORITY -> list.filter { !it.isDone && (it.priority == TodoPriority.HIGH || it.priority == TodoPriority.URGENT) }
            TodoFilterMode.COMPLETED -> list.filter { it.isDone }
        }

        if (searchQuery.isNotEmpty()) {
            val q = searchQuery.lowercase()
            list = list.filter { item ->
                item.title.lowercase().contains(q) ||
                    item.note.lowercase().contains(q) ||
                    item.subtasks.any { it.title.lowercase().contains(q) } ||
                    (item.folderId?.let { foldersById[it]?.name?.lowercase()?.contains(q) } == true)
            }
        }

        val comparator = when (sortMode) {
            TodoSortMode.SMART -> Comparator<TodoItem> { a, b ->
                when {
                    a.isDone != b.isDone -> if (a.isDone) 1 else -1
                    a.isPinned != b.isPinned -> if (a.isPinned) -1 else 1
                    a.priority.level != b.priority.level -> b.priority.level.compareTo(a.priority.level)
                    a.dueAtMillis != null && b.dueAtMillis != null -> a.dueAtMillis.compareTo(b.dueAtMillis)
                    a.dueAtMillis != null -> -1
                    b.dueAtMillis != null -> 1
                    else -> b.createdAt.compareTo(a.createdAt)
                }
            }
            TodoSortMode.DUE_DATE -> Comparator { a, b ->
                when {
                    a.isDone != b.isDone -> if (a.isDone) 1 else -1
                    a.dueAtMillis != null && b.dueAtMillis != null -> a.dueAtMillis.compareTo(b.dueAtMillis)
                    a.dueAtMillis != null -> -1
                    b.dueAtMillis != null -> 1
                    else -> b.priority.level.compareTo(a.priority.level)
                }
            }
            TodoSortMode.PRIORITY -> Comparator { a, b ->
                when {
                    a.isDone != b.isDone -> if (a.isDone) 1 else -1
                    a.priority.level != b.priority.level -> b.priority.level.compareTo(a.priority.level)
                    else -> b.createdAt.compareTo(a.createdAt)
                }
            }
            TodoSortMode.NEWEST -> Comparator { a, b ->
                when {
                    a.isDone != b.isDone -> if (a.isDone) 1 else -1
                    else -> b.createdAt.compareTo(a.createdAt)
                }
            }
        }

        val sorted = list.sortedWith(comparator)
        if (sorted.isEmpty()) {
            todoListContainer.addView(buildEmptyStateView())
            return
        }

        sorted.forEach { item ->
            todoListContainer.addView(
                buildTaskCard(
                    item = item,
                    folder = item.folderId?.let { foldersById[it] },
                    subject = item.linkedSubjectId?.let { subjectsById[it] }
                )
            )
        }
    }

    private fun buildEmptyStateView(): View {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundResource(R.drawable.bg_glass_card)
            setPadding(dp(20), dp(28), dp(20), dp(28))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }

            addView(ImageView(this@TodoActivity).apply {
                setImageResource(R.drawable.ic_todo)
                layoutParams = LinearLayout.LayoutParams(dp(40), dp(40)).apply { bottomMargin = dp(10) }
            })
            addView(TextView(this@TodoActivity).apply {
                text = when {
                    searchQuery.isNotEmpty() -> tr("No matching tasks", "کاری با این جستجو پیدا نشد")
                    filterMode == TodoFilterMode.COMPLETED -> tr("No completed tasks yet", "هنوز کاری انجام نشده است")
                    filterMode == TodoFilterMode.TODAY -> tr("Nothing due today", "برای امروز کاری ثبت نشده است")
                    else -> tr("No tasks here yet", "هنوز کاری در این بخش نیست")
                }
                setTextColor(Color.WHITE)
                textSize = 15f
                setTypeface(null, Typeface.BOLD)
                gravity = Gravity.CENTER
            })
            addView(TextView(this@TodoActivity).apply {
                text = tr(
                    "Use the bar above to quick-add tasks or organize them into folders.",
                    "از کادر بالا سریع کار جدید اضافه کنید یا با پوشه‌ها نظم بدهید."
                )
                setTextColor(Color.parseColor("#94A3B8"))
                textSize = 12f
                gravity = Gravity.CENTER
                setPadding(0, dp(6), 0, dp(14))
            })
            addView(TextView(this@TodoActivity).apply {
                text = tr("+ Create Detailed Task", "+ ایجاد کار جدید با جزئیات")
                setTextColor(Color.parseColor("#022C22"))
                textSize = 12.5f
                setTypeface(null, Typeface.BOLD)
                setBackgroundResource(R.drawable.bg_btn_emerald)
                setPadding(dp(16), dp(9), dp(16), dp(9))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    val defaultFolder = when (selectedFolderFilter) {
                        TodoManager.FOLDER_ALL, TodoManager.FOLDER_UNGROUPED -> null
                        else -> selectedFolderFilter
                    }
                    showTaskEditorDialog(null, "", defaultFolder, quickPriority) {}
                }
            })
        }
    }

    private fun buildTaskCard(
        item: TodoItem,
        folder: TodoFolder?,
        subject: StudySubject?
    ): View {
        val priColor = Color.parseColor(item.priority.colorHex)
        val overdue = TodoManager.isOverdue(item)
        val dueToday = TodoManager.isDueToday(item)

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(if (item.isPinned && !item.isDone) R.drawable.bg_glass_selected else R.drawable.bg_glass_inner)
            alpha = if (item.isDone) 0.72f else 1f
            setPadding(dp(12), dp(11), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(9) }
        }

        val mainRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
        }

        mainRow.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(4), dp(36)).apply {
                marginEnd = dp(10)
                topMargin = dp(2)
            }
            background = GradientDrawable().apply {
                setColor(if (item.isDone) Color.parseColor("#475569") else priColor)
                cornerRadius = dp(4).toFloat()
            }
        })

        val checkBox = TextView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(26), dp(26)).apply {
                marginEnd = dp(10)
                topMargin = dp(2)
            }
            gravity = Gravity.CENTER
            text = if (item.isDone) "✓" else ""
            textSize = 13.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#022C22"))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                if (item.isDone) {
                    setColor(Color.parseColor("#34D399"))
                } else {
                    setColor(Color.TRANSPARENT)
                    setStroke(dp(2), priColor)
                }
            }
            isClickable = true
            isFocusable = true
            setOnClickListener {
                TodoManager.toggleItemDone(this@TodoActivity, item.id)
                refreshAll()
            }
        }
        mainRow.addView(checkBox)

        val contentCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            isClickable = true
            isFocusable = true
            setOnClickListener { showTaskEditorDialog(item) {} }
        }

        contentCol.addView(TextView(this).apply {
            text = item.title
            textSize = 14.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor(if (item.isDone) "#94A3B8" else "#F8FAFC"))
            if (item.isDone) {
                paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
            }
        })

        if (item.note.isNotBlank()) {
            contentCol.addView(TextView(this).apply {
                text = item.note.trim()
                textSize = 12f
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(Color.parseColor("#94A3B8"))
                setPadding(0, dp(3), 0, 0)
            })
        }

        val metaScroll = android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(7) }
        }
        val metaRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        fun addBadge(text: String, textColor: Int, bgColor: Int, borderColor: Int, onTap: (() -> Unit)? = null) {
            metaRow.addView(TextView(this).apply {
                this.text = text
                textSize = 10.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(textColor)
                setPadding(dp(7), dp(3), dp(7), dp(3))
                background = GradientDrawable().apply {
                    setColor(bgColor)
                    setStroke(dp(1), borderColor)
                    cornerRadius = dp(8).toFloat()
                }
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(5) }
                if (onTap != null) {
                    isClickable = true
                    isFocusable = true
                    setOnClickListener { onTap() }
                }
            })
        }

        addBadge(
            text = if (isFa) item.priority.labelFa else item.priority.labelEn,
            textColor = priColor,
            bgColor = Color.argb(30, Color.red(priColor), Color.green(priColor), Color.blue(priColor)),
            borderColor = Color.argb(95, Color.red(priColor), Color.green(priColor), Color.blue(priColor))
        )

        if (folder != null) {
            val fc = Color.parseColor(folder.colorHex)
            addBadge(
                text = folder.name,
                textColor = fc,
                bgColor = Color.argb(32, Color.red(fc), Color.green(fc), Color.blue(fc)),
                borderColor = Color.argb(100, Color.red(fc), Color.green(fc), Color.blue(fc)),
                onTap = {
                    selectedFolderFilter = folder.id
                    TodoManager.setSelectedFolderFilter(this, folder.id)
                    refreshAll()
                }
            )
        }

        if (item.dueAtMillis != null) {
            val label = TodoManager.formatDueLabel(item.dueAtMillis, item.hasDueTime, isFa)
            val dueHex = when {
                item.isDone -> "#64748B"
                overdue -> "#F87171"
                dueToday -> "#FBBF24"
                else -> "#94A3B8"
            }
            val dc = Color.parseColor(dueHex)
            addBadge(
                text = if (overdue && !item.isDone) tr("Overdue: ", "عقب‌افتاده: ") + label else label,
                textColor = dc,
                bgColor = Color.argb(28, Color.red(dc), Color.green(dc), Color.blue(dc)),
                borderColor = Color.argb(95, Color.red(dc), Color.green(dc), Color.blue(dc))
            )
        }

        if (subject != null) {
            val sc = Color.parseColor(subject.colorHex)
            addBadge(
                text = subject.name,
                textColor = sc,
                bgColor = Color.argb(26, Color.red(sc), Color.green(sc), Color.blue(sc)),
                borderColor = Color.argb(90, Color.red(sc), Color.green(sc), Color.blue(sc))
            )
        }

        if (item.subtasks.isNotEmpty()) {
            val subDone = item.subtasks.count { it.isDone }
            val subTot = item.subtasks.size
            val expanded = expandedSubtasksIds.contains(item.id)
            val sc = Color.parseColor(if (subDone == subTot) "#34D399" else "#38BDF8")
            addBadge(
                text = "${if (expanded) "▾" else "▸"} $subDone/$subTot",
                textColor = sc,
                bgColor = Color.argb(30, Color.red(sc), Color.green(sc), Color.blue(sc)),
                borderColor = Color.argb(105, Color.red(sc), Color.green(sc), Color.blue(sc)),
                onTap = {
                    if (expanded) expandedSubtasksIds.remove(item.id) else expandedSubtasksIds.add(item.id)
                    renderTasks()
                }
            )
        }

        metaScroll.addView(metaRow)
        contentCol.addView(metaScroll)
        mainRow.addView(contentCol)
        card.addView(mainRow)

        if (item.subtasks.isNotEmpty() && expandedSubtasksIds.contains(item.id)) {
            val subWrap = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(34), dp(8), dp(4), dp(2))
            }
            item.subtasks.forEach { st ->
                val sRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(6), dp(5), dp(6), dp(5))
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        TodoManager.toggleSubtaskDone(this@TodoActivity, item.id, st.id)
                        refreshAll()
                    }
                }
                sRow.addView(TextView(this).apply {
                    text = if (st.isDone) "☑" else "☐"
                    textSize = 14f
                    setTextColor(Color.parseColor(if (st.isDone) "#34D399" else "#94A3B8"))
                    setPadding(0, 0, dp(8), 0)
                })
                sRow.addView(TextView(this).apply {
                    text = st.title
                    textSize = 12.5f
                    setTextColor(Color.parseColor(if (st.isDone) "#64748B" else "#E2E8F0"))
                    if (st.isDone) paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
                })
                subWrap.addView(sRow)
            }
            card.addView(subWrap)
        }

        val actionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(34), dp(8), 0, 0)
        }

        actionsRow.addView(TextView(this).apply {
            text = if (item.isPinned) "★ " + tr("Pinned", "سنجاق") else "☆ " + tr("Pin", "سنجاق")
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor(if (item.isPinned) "#FBBF24" else "#64748B"))
            setPadding(dp(8), dp(4), dp(8), dp(4))
            background = GradientDrawable().apply {
                setColor(if (item.isPinned) Color.parseColor("#24FBBF24") else Color.parseColor("#14FFFFFF"))
                cornerRadius = dp(8).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(6) }
            isClickable = true
            isFocusable = true
            setOnClickListener {
                TodoManager.toggleItemPin(this@TodoActivity, item.id)
                refreshAll()
            }
        })

        if (!item.isDone) {
            actionsRow.addView(TextView(this).apply {
                text = "▶ ${item.focusMinutes}" + tr("m Focus", "د تمرکز")
                textSize = 11f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#34D399"))
                setPadding(dp(9), dp(4), dp(9), dp(4))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#2210B981"))
                    setStroke(dp(1), Color.parseColor("#4D34D399"))
                    cornerRadius = dp(8).toFloat()
                }
                isClickable = true
                isFocusable = true
                setOnClickListener { startFocusForTask(item) }
            })
        }

        actionsRow.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        })

        actionsRow.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_edit)
            setPadding(dp(7), dp(6), dp(7), dp(6))
            layoutParams = LinearLayout.LayoutParams(dp(30), dp(30)).apply { marginEnd = dp(4) }
            isClickable = true
            isFocusable = true
            setOnClickListener { showTaskEditorDialog(item) {} }
        })

        actionsRow.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_trash)
            setPadding(dp(7), dp(6), dp(7), dp(6))
            layoutParams = LinearLayout.LayoutParams(dp(30), dp(30))
            isClickable = true
            isFocusable = true
            setOnClickListener {
                showDeleteConfirmDialog(
                    title = tr("Delete Task", "حذف کار"),
                    message = tr(
                        "Are you sure you want to delete \"${item.title}\"?",
                        "آیا مطمئن هستید که می‌خواهید کار «${item.title}» را حذف کنید؟"
                    )
                ) {
                    TodoManager.deleteItem(this@TodoActivity, item.id)
                    refreshAll()
                }
            }
        })

        card.addView(actionsRow)
        return card
    }

    private fun startFocusForTask(item: TodoItem) {
        val strings = AppStrings.get(FocusStateManager.getLanguage(this))
        if (FocusStateManager.isRunning(this)) {
            Toast.makeText(
                this,
                tr("A focus session is already running", "یک جلسه تمرکز در حال اجراست"),
                Toast.LENGTH_SHORT
            ).show()
            return
        }
        if (!FocusStateManager.isAccessibilityEnabled(this)) {
            Toast.makeText(this, strings.toastNeedAccessibility, Toast.LENGTH_SHORT).show()
            return
        }
        if (FocusStateManager.getBlockedPackages(this).isEmpty()) {
            Toast.makeText(this, strings.toastSelectApp, Toast.LENGTH_SHORT).show()
            return
        }
        if (!item.linkedSubjectId.isNullOrEmpty()) {
            val subjectExists = StudyManager.getSubjects(this).any { it.id == item.linkedSubjectId }
            if (subjectExists) {
                StudyManager.setStudyModeEnabled(this, true)
                StudyManager.setSelectedSubjectId(this, item.linkedSubjectId)
            }
        }
        val strict = FocusStateManager.isStrictModeEnabled(this)
        FocusStateManager.startTimer(this, item.focusMinutes.coerceIn(1, 720), strict)
        StudyManager.beginActiveSessionIfIdle(this)
        FocusTimerService.startForSession(this)
        try { WidgetActions.refreshAll(this) } catch (_: Exception) {}
        Toast.makeText(
            this,
            tr("Focus started (${item.focusMinutes}m) for \"${item.title}\"", "تمرکز ${item.focusMinutes} دقیقه‌ای برای «${item.title}» شروع شد"),
            Toast.LENGTH_SHORT
        ).show()
        startActivity(Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        })
        finish()
    }

    private fun showTaskEditorDialog(
        existing: TodoItem?,
        prefillTitle: String = "",
        prefillFolderId: String? = null,
        prefillPriority: TodoPriority = TodoPriority.MEDIUM,
        onSaved: () -> Unit
    ) {
        val d = Dialog(this)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)

        var chosenFolderId: String? = existing?.folderId ?: prefillFolderId
        var chosenPriority: TodoPriority = existing?.priority ?: prefillPriority
        var chosenDueMillis: Long? = existing?.dueAtMillis
        var hasDueTime: Boolean = existing?.hasDueTime ?: false
        var chosenPinned: Boolean = existing?.isPinned ?: false
        var chosenFocusMins: Int = existing?.focusMinutes ?: 25
        var chosenSubjectId: String? = existing?.linkedSubjectId
        val draftSubtasks = (existing?.subtasks ?: emptyList()).toMutableList()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_glass_dialog)
            setPadding(dp(18), dp(18), dp(18), dp(16))
            layoutDirection = if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        }

        root.addView(TextView(this).apply {
            text = if (existing == null) tr("New Task", "کار جدید") else tr("Edit Task", "ویرایش کار")
            setTextColor(Color.WHITE)
            textSize = 18f
            setTypeface(null, Typeface.BOLD)
            setPadding(0, 0, 0, dp(10))
        })

        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (resources.displayMetrics.heightPixels * 0.62f).toInt()
            )
        }
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(body)
        root.addView(scroll)

        fun sectionLabel(lbl: String) {
            body.addView(TextView(this).apply {
                text = lbl
                textSize = 12f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#94A3B8"))
                setPadding(0, dp(10), 0, dp(5))
            })
        }

        val etTitle = EditText(this).apply {
            setText(existing?.title ?: prefillTitle)
            hint = tr("What needs to be done?", "چه کاری باید انجام شود؟")
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#64748B"))
            textSize = 14f
            setBackgroundResource(R.drawable.bg_search_bar)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        body.addView(etTitle)

        sectionLabel(tr("Notes", "یادداشت"))
        val etNote = EditText(this).apply {
            setText(existing?.note ?: "")
            hint = tr("Details, links, steps...", "توضیحات، نکات یا جزئیات...")
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#64748B"))
            textSize = 13f
            minLines = 2
            maxLines = 4
            gravity = Gravity.TOP
            setBackgroundResource(R.drawable.bg_search_bar)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        body.addView(etNote)

        sectionLabel(tr("Folder / Group", "پوشه / گروه"))
        val folderScroll = android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val folderChips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        folderScroll.addView(folderChips)
        body.addView(folderScroll)

        fun rebuildFolderChoices() {
            folderChips.removeAllViews()
            fun addFolderChip(id: String?, label: String, colorHex: String?) {
                val sel = chosenFolderId == id
                folderChips.addView(TextView(this).apply {
                    text = label
                    textSize = 12f
                    setTypeface(null, Typeface.BOLD)
                    setPadding(dp(11), dp(7), dp(11), dp(7))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { marginEnd = dp(6) }
                    if (colorHex != null) {
                        val c = Color.parseColor(colorHex)
                        setTextColor(if (sel) Color.WHITE else c)
                        background = GradientDrawable().apply {
                            setColor(if (sel) Color.argb(72, Color.red(c), Color.green(c), Color.blue(c)) else Color.parseColor("#B308100D"))
                            setStroke(dp(1), if (sel) c else Color.argb(90, Color.red(c), Color.green(c), Color.blue(c)))
                            cornerRadius = dp(10).toFloat()
                        }
                    } else {
                        setTextColor(Color.parseColor(if (sel) "#34D399" else "#CBD5E1"))
                        setBackgroundResource(if (sel) R.drawable.bg_chip_active else R.drawable.bg_chip)
                    }
                    setOnClickListener {
                        chosenFolderId = id
                        rebuildFolderChoices()
                    }
                })
            }
            addFolderChip(null, tr("General", "عمومی"), null)
            TodoManager.getFolders(this).forEach { f -> addFolderChip(f.id, f.name, f.colorHex) }
            folderChips.addView(TextView(this).apply {
                text = tr("+ New", "+ پوشه جدید")
                textSize = 12f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#34D399"))
                setBackgroundResource(R.drawable.bg_chip)
                setPadding(dp(11), dp(7), dp(11), dp(7))
                setOnClickListener {
                    showFolderEditorDialog(null) { created ->
                        if (created != null) chosenFolderId = created.id
                        rebuildFolderChoices()
                    }
                }
            })
        }
        rebuildFolderChoices()

        sectionLabel(tr("Priority", "اولویت"))
        val priRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        body.addView(priRow)

        fun rebuildPriorityChips() {
            priRow.removeAllViews()
            TodoPriority.values().forEach { p ->
                val sel = chosenPriority == p
                val c = Color.parseColor(p.colorHex)
                priRow.addView(TextView(this).apply {
                    text = if (isFa) p.labelFa else p.labelEn
                    textSize = 12f
                    setTypeface(null, Typeface.BOLD)
                    gravity = Gravity.CENTER
                    setTextColor(if (sel) Color.WHITE else c)
                    setPadding(dp(6), dp(8), dp(6), dp(8))
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = dp(6)
                    }
                    background = GradientDrawable().apply {
                        setColor(if (sel) Color.argb(80, Color.red(c), Color.green(c), Color.blue(c)) else Color.parseColor("#B308100D"))
                        setStroke(dp(1), if (sel) c else Color.argb(90, Color.red(c), Color.green(c), Color.blue(c)))
                        cornerRadius = dp(10).toFloat()
                    }
                    setOnClickListener {
                        chosenPriority = p
                        rebuildPriorityChips()
                    }
                })
            }
        }
        rebuildPriorityChips()

        sectionLabel(tr("Due Date & Reminder Time", "موعد انجام"))
        val tvDueSummary = TextView(this).apply {
            textSize = 12.5f
            setTypeface(null, Typeface.BOLD)
            setPadding(0, 0, 0, dp(6))
        }
        fun refreshDueSummary() {
            val dm = chosenDueMillis
            if (dm == null) {
                tvDueSummary.text = tr("No due date set", "بدون تاریخ مشخص")
                tvDueSummary.setTextColor(Color.parseColor("#64748B"))
            } else {
                tvDueSummary.text = TodoManager.formatDueLabel(dm, hasDueTime, isFa)
                tvDueSummary.setTextColor(Color.parseColor("#34D399"))
            }
        }
        refreshDueSummary()
        body.addView(tvDueSummary)

        val dueBtnsScroll = android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val dueBtns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        dueBtnsScroll.addView(dueBtns)
        body.addView(dueBtnsScroll)

        fun addDueActionBtn(label: String, accentHex: String = "#CBD5E1", onTap: () -> Unit) {
            dueBtns.addView(TextView(this).apply {
                text = label
                textSize = 11.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor(accentHex))
                setBackgroundResource(R.drawable.bg_chip)
                setPadding(dp(10), dp(7), dp(10), dp(7))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(6) }
                setOnClickListener { onTap() }
            })
        }

        addDueActionBtn(tr("Today", "امروز"), "#34D399") {
            val c = Calendar.getInstance()
            c.set(Calendar.HOUR_OF_DAY, 23)
            c.set(Calendar.MINUTE, 59)
            c.set(Calendar.SECOND, 0)
            chosenDueMillis = c.timeInMillis
            hasDueTime = false
            refreshDueSummary()
        }
        addDueActionBtn(tr("Tomorrow", "فردا"), "#38BDF8") {
            val c = Calendar.getInstance()
            c.add(Calendar.DAY_OF_YEAR, 1)
            c.set(Calendar.HOUR_OF_DAY, 23)
            c.set(Calendar.MINUTE, 59)
            c.set(Calendar.SECOND, 0)
            chosenDueMillis = c.timeInMillis
            hasDueTime = false
            refreshDueSummary()
        }
        addDueActionBtn(tr("Pick Date", "انتخاب تاریخ")) {
            val cal = Calendar.getInstance().apply {
                timeInMillis = chosenDueMillis ?: System.currentTimeMillis()
            }
            DatePickerDialog(
                this,
                { _, y, m, day ->
                    val next = Calendar.getInstance().apply {
                        timeInMillis = chosenDueMillis ?: System.currentTimeMillis()
                        set(Calendar.YEAR, y)
                        set(Calendar.MONTH, m)
                        set(Calendar.DAY_OF_MONTH, day)
                        if (!hasDueTime) {
                            set(Calendar.HOUR_OF_DAY, 23)
                            set(Calendar.MINUTE, 59)
                        }
                    }
                    chosenDueMillis = next.timeInMillis
                    refreshDueSummary()
                },
                cal.get(Calendar.YEAR),
                cal.get(Calendar.MONTH),
                cal.get(Calendar.DAY_OF_MONTH)
            ).show()
        }
        addDueActionBtn(tr("Pick Time", "انتخاب ساعت")) {
            val cal = Calendar.getInstance().apply {
                timeInMillis = chosenDueMillis ?: System.currentTimeMillis()
            }
            TimePickerDialog(
                this,
                { _, hr, min ->
                    val next = Calendar.getInstance().apply {
                        timeInMillis = chosenDueMillis ?: System.currentTimeMillis()
                        set(Calendar.HOUR_OF_DAY, hr)
                        set(Calendar.MINUTE, min)
                        set(Calendar.SECOND, 0)
                    }
                    chosenDueMillis = next.timeInMillis
                    hasDueTime = true
                    refreshDueSummary()
                },
                cal.get(Calendar.HOUR_OF_DAY),
                cal.get(Calendar.MINUTE),
                true
            ).show()
        }
        addDueActionBtn(tr("Clear", "حذف موعد"), "#F87171") {
            chosenDueMillis = null
            hasDueTime = false
            refreshDueSummary()
        }

        sectionLabel(tr("Subtasks / Checklist", "زیرکارها / چک‌لیست"))
        val subListWrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        body.addView(subListWrap)

        fun rebuildSubtaskDrafts() {
            subListWrap.removeAllViews()
            draftSubtasks.forEachIndexed { idx, st ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setBackgroundResource(R.drawable.bg_glass_inner)
                    setPadding(dp(10), dp(6), dp(8), dp(6))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(5) }
                }
                row.addView(TextView(this).apply {
                    text = if (st.isDone) "☑" else "☐"
                    textSize = 15f
                    setTextColor(Color.parseColor(if (st.isDone) "#34D399" else "#94A3B8"))
                    setPadding(0, 0, dp(8), 0)
                    setOnClickListener {
                        draftSubtasks[idx] = st.copy(isDone = !st.isDone)
                        rebuildSubtaskDrafts()
                    }
                })
                row.addView(TextView(this).apply {
                    text = st.title
                    textSize = 12.5f
                    setTextColor(Color.parseColor(if (st.isDone) "#64748B" else "#F8FAFC"))
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    if (st.isDone) paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
                })
                row.addView(TextView(this).apply {
                    text = "✕"
                    textSize = 13f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.parseColor("#F87171"))
                    setPadding(dp(8), dp(2), dp(4), dp(2))
                    setOnClickListener {
                        draftSubtasks.removeAt(idx)
                        rebuildSubtaskDrafts()
                    }
                })
                subListWrap.addView(row)
            }
        }
        rebuildSubtaskDrafts()

        val addSubRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }
        }
        val etSubInput = EditText(this).apply {
            hint = tr("Add checklist step...", "افزودن مرحله / زیرکار...")
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#64748B"))
            textSize = 12.5f
            setBackgroundResource(R.drawable.bg_search_bar)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(6)
            }
        }
        val btnAddSub = TextView(this).apply {
            text = "+"
            textSize = 17f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#022C22"))
            gravity = Gravity.CENTER
            setBackgroundResource(R.drawable.bg_btn_emerald)
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(36))
            setOnClickListener {
                val stTitle = etSubInput.text?.toString()?.trim().orEmpty()
                if (stTitle.isNotEmpty()) {
                    draftSubtasks.add(TodoSubtask(UUID.randomUUID().toString(), stTitle, false))
                    etSubInput.setText("")
                    rebuildSubtaskDrafts()
                }
            }
        }
        addSubRow.addView(etSubInput)
        addSubRow.addView(btnAddSub)
        body.addView(addSubRow)

        sectionLabel(tr("Focus Timer Preset", "زمان تمرکز پیشنهادی"))
        val focusRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        body.addView(focusRow)

        fun rebuildFocusRow() {
            focusRow.removeAllViews()
            listOf(15, 25, 45, 60).forEach { mins ->
                val sel = chosenFocusMins == mins
                focusRow.addView(TextView(this).apply {
                    text = "${mins}m"
                    textSize = 11.5f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.parseColor(if (sel) "#34D399" else "#CBD5E1"))
                    setBackgroundResource(if (sel) R.drawable.bg_chip_active else R.drawable.bg_chip)
                    setPadding(dp(10), dp(6), dp(10), dp(6))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { marginEnd = dp(6) }
                    setOnClickListener {
                        chosenFocusMins = mins
                        rebuildFocusRow()
                    }
                })
            }
            focusRow.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
            focusRow.addView(TextView(this).apply {
                text = if (chosenPinned) "★ " + tr("Pinned", "سنجاق") else "☆ " + tr("Pin", "سنجاق")
                textSize = 11.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor(if (chosenPinned) "#FBBF24" else "#CBD5E1"))
                setBackgroundResource(if (chosenPinned) R.drawable.bg_chip_active else R.drawable.bg_chip)
                setPadding(dp(10), dp(6), dp(10), dp(6))
                setOnClickListener {
                    chosenPinned = !chosenPinned
                    rebuildFocusRow()
                }
            })
        }
        rebuildFocusRow()

        val studySubjects = StudyManager.getSubjects(this)
        if (studySubjects.isNotEmpty()) {
            sectionLabel(tr("Link Study Subject (Optional)", "اتصال به درس (اختیاری)"))
            val subjScroll = android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
            val subjRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            subjScroll.addView(subjRow)
            body.addView(subjScroll)

            fun rebuildSubjectChoices() {
                subjRow.removeAllViews()
                fun addSubjChip(id: String?, name: String, hex: String?) {
                    val sel = chosenSubjectId == id
                    subjRow.addView(TextView(this).apply {
                        text = name
                        textSize = 11.5f
                        setTypeface(null, Typeface.BOLD)
                        setPadding(dp(10), dp(6), dp(10), dp(6))
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { marginEnd = dp(6) }
                        if (hex != null) {
                            val c = Color.parseColor(hex)
                            setTextColor(if (sel) Color.WHITE else c)
                            background = GradientDrawable().apply {
                                setColor(if (sel) Color.argb(72, Color.red(c), Color.green(c), Color.blue(c)) else Color.parseColor("#B308100D"))
                                setStroke(dp(1), if (sel) c else Color.argb(85, Color.red(c), Color.green(c), Color.blue(c)))
                                cornerRadius = dp(10).toFloat()
                            }
                        } else {
                            setTextColor(Color.parseColor(if (sel) "#34D399" else "#CBD5E1"))
                            setBackgroundResource(if (sel) R.drawable.bg_chip_active else R.drawable.bg_chip)
                        }
                        setOnClickListener {
                            chosenSubjectId = id
                            rebuildSubjectChoices()
                        }
                    })
                }
                addSubjChip(null, tr("None", "هیچکدام"), null)
                studySubjects.forEach { s -> addSubjChip(s.id, s.name, s.colorHex) }
            }
            rebuildSubjectChoices()
        }

        val footer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(14), 0, 0)
        }
        if (existing != null) {
            footer.addView(TextView(this).apply {
                text = tr("Delete", "حذف")
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
                setBackgroundResource(R.drawable.bg_btn_danger)
                setPadding(dp(14), dp(9), dp(14), dp(9))
                setOnClickListener {
                    showDeleteConfirmDialog(
                        title = tr("Delete Task", "حذف کار"),
                        message = tr("Delete \"${existing.title}\"?", "کار «${existing.title}» حذف شود؟")
                    ) {
                        TodoManager.deleteItem(this@TodoActivity, existing.id)
                        d.dismiss()
                        refreshAll()
                    }
                }
            })
        }
        footer.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
        footer.addView(TextView(this).apply {
            text = tr("Cancel", "انصراف")
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#CBD5E1"))
            setBackgroundResource(R.drawable.bg_chip)
            setPadding(dp(15), dp(9), dp(15), dp(9))
            setOnClickListener { d.dismiss() }
        })
        footer.addView(TextView(this).apply {
            text = tr("Save", "ذخیره")
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#022C22"))
            setBackgroundResource(R.drawable.bg_btn_emerald)
            setPadding(dp(18), dp(9), dp(18), dp(9))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(8) }
            setOnClickListener {
                val titleText = etTitle.text?.toString()?.trim().orEmpty()
                if (titleText.isEmpty()) {
                    Toast.makeText(this@TodoActivity, tr("Please enter a title", "لطفاً عنوان را وارد کنید"), Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val pendingStep = etSubInput.text?.toString()?.trim().orEmpty()
                if (pendingStep.isNotEmpty()) {
                    draftSubtasks.add(TodoSubtask(UUID.randomUUID().toString(), pendingStep, false))
                }
                val updated = TodoItem(
                    id = existing?.id ?: UUID.randomUUID().toString(),
                    folderId = chosenFolderId,
                    title = titleText,
                    note = etNote.text?.toString()?.trim().orEmpty(),
                    priority = chosenPriority,
                    isDone = existing?.isDone ?: false,
                    isPinned = chosenPinned,
                    dueAtMillis = chosenDueMillis,
                    hasDueTime = hasDueTime && chosenDueMillis != null,
                    subtasks = draftSubtasks.toList(),
                    focusMinutes = chosenFocusMins,
                    linkedSubjectId = chosenSubjectId,
                    createdAt = existing?.createdAt ?: System.currentTimeMillis(),
                    completedAt = existing?.completedAt
                )
                TodoManager.addOrUpdateItem(this@TodoActivity, updated)
                d.dismiss()
                onSaved()
                refreshAll()
            }
        })
        root.addView(footer)

        d.setContentView(root)
        val w = (resources.displayMetrics.widthPixels * 0.92f).toInt().coerceAtMost(dp(430))
        d.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(w, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        d.show()
    }

    private fun showFoldersManagerDialog() {
        val d = Dialog(this)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_glass_dialog)
            setPadding(dp(18), dp(18), dp(18), dp(16))
            layoutDirection = if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        }

        val hd = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(10))
        }
        hd.addView(TextView(this).apply {
            text = tr("Manage Folders & Groups", "مدیریت پوشه‌ها و گروه‌ها")
            setTextColor(Color.WHITE)
            textSize = 17f
            setTypeface(null, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        hd.addView(TextView(this).apply {
            text = tr("+ New", "+ پوشه جدید")
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#022C22"))
            setBackgroundResource(R.drawable.bg_btn_emerald)
            setPadding(dp(12), dp(7), dp(12), dp(7))
        })
        root.addView(hd)

        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (resources.displayMetrics.heightPixels * 0.50f).toInt()
            )
        }
        val listWrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(listWrap)
        root.addView(scroll)

        lateinit var rebuildFoldersList: () -> Unit
        rebuildFoldersList = {
            listWrap.removeAllViews()
            val folders = TodoManager.getFolders(this)
            val allItems = TodoManager.getItems(this)
            if (folders.isEmpty()) {
                listWrap.addView(TextView(this).apply {
                    text = tr(
                        "No folders created yet. Tap \"+ New\" above to organize tasks by category!",
                        "هنوز پوشه‌ای نساخته‌اید. برای دسته‌بندی بهتر کارها «+ پوشه جدید» را بزنید!"
                    )
                    textSize = 13f
                    setTextColor(Color.parseColor("#94A3B8"))
                    setPadding(dp(8), dp(16), dp(8), dp(16))
                })
            } else {
                folders.forEachIndexed { idx, folder ->
                    val inside = allItems.filter { it.folderId == folder.id }
                    val pending = inside.count { !it.isDone }
                    val fc = Color.parseColor(folder.colorHex)

                    val row = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setBackgroundResource(R.drawable.bg_glass_inner)
                        setPadding(dp(12), dp(10), dp(10), dp(10))
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = dp(7) }
                    }
                    row.addView(View(this).apply {
                        layoutParams = LinearLayout.LayoutParams(dp(12), dp(12)).apply { marginEnd = dp(10) }
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(fc)
                        }
                    })
                    val infoCol = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    }
                    infoCol.addView(TextView(this).apply {
                        text = folder.name
                        textSize = 14f
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(Color.WHITE)
                    })
                    infoCol.addView(TextView(this).apply {
                        text = tr("$pending active / ${inside.size} total", "$pending فعال / ${inside.size} کل")
                        textSize = 11f
                        setTextColor(Color.parseColor("#94A3B8"))
                    })
                    row.addView(infoCol)

                    if (idx > 0) {
                        row.addView(TextView(this).apply {
                            text = "↑"
                            textSize = 14f
                            setTypeface(null, Typeface.BOLD)
                            setTextColor(Color.parseColor("#CBD5E1"))
                            setPadding(dp(8), dp(4), dp(8), dp(4))
                            setOnClickListener {
                                TodoManager.moveFolder(this@TodoActivity, folder.id, -1)
                                rebuildFoldersList()
                                refreshAll()
                            }
                        })
                    }
                    if (idx < folders.lastIndex) {
                        row.addView(TextView(this).apply {
                            text = "↓"
                            textSize = 14f
                            setTypeface(null, Typeface.BOLD)
                            setTextColor(Color.parseColor("#CBD5E1"))
                            setPadding(dp(8), dp(4), dp(8), dp(4))
                            setOnClickListener {
                                TodoManager.moveFolder(this@TodoActivity, folder.id, 1)
                                rebuildFoldersList()
                                refreshAll()
                            }
                        })
                    }
                    row.addView(ImageView(this).apply {
                        setImageResource(R.drawable.ic_edit)
                        setPadding(dp(7), dp(6), dp(7), dp(6))
                        layoutParams = LinearLayout.LayoutParams(dp(30), dp(30))
                        setOnClickListener { showFolderEditorDialog(folder) { rebuildFoldersList() } }
                    })
                    row.addView(ImageView(this).apply {
                        setImageResource(R.drawable.ic_trash)
                        setPadding(dp(7), dp(6), dp(7), dp(6))
                        layoutParams = LinearLayout.LayoutParams(dp(30), dp(30))
                        setOnClickListener {
                            showDeleteFolderConfirmDialog(folder, inside.size) {
                                rebuildFoldersList()
                                refreshAll()
                            }
                        }
                    })
                    listWrap.addView(row)
                }
            }
        }
        val refreshHook: () -> Unit = { rebuildFoldersList() }
        hd.getChildAt(1).setOnClickListener { showFolderEditorDialog(null) { refreshHook() } }
        rebuildFoldersList()

        root.addView(TextView(this).apply {
            text = tr("Done", "بستن")
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#022C22"))
            gravity = Gravity.CENTER
            setBackgroundResource(R.drawable.bg_btn_emerald)
            setPadding(dp(18), dp(10), dp(18), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
            setOnClickListener { d.dismiss() }
        })

        d.setContentView(root)
        val w = (resources.displayMetrics.widthPixels * 0.90f).toInt().coerceAtMost(dp(420))
        d.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(w, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        d.show()
    }

    private fun showFolderEditorDialog(
        existing: TodoFolder?,
        onSaved: (TodoFolder?) -> Unit = {}
    ) {
        val d = Dialog(this)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        var chosenColor = existing?.colorHex ?: TodoManager.FOLDER_COLORS.first()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_glass_dialog)
            setPadding(dp(18), dp(18), dp(18), dp(16))
            layoutDirection = if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        }

        root.addView(TextView(this).apply {
            text = if (existing == null) tr("New Folder / Group", "پوشه / گروه جدید") else tr("Edit Folder", "ویرایش پوشه")
            setTextColor(Color.WHITE)
            textSize = 17f
            setTypeface(null, Typeface.BOLD)
            setPadding(0, 0, 0, dp(10))
        })

        val etName = EditText(this).apply {
            setText(existing?.name ?: "")
            hint = tr("Folder name (e.g. Study, Work, Personal)", "نام پوشه (مثلاً درس، کار، شخصی)")
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#64748B"))
            textSize = 14f
            setBackgroundResource(R.drawable.bg_search_bar)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        root.addView(etName)

        var onColorGridRefresh: (() -> Unit)? = null
        if (existing == null) {
            val presetScroll = android.widget.HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
            }
            val presetRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val suggestions = listOf(
                tr("Study", "درسی") to "#10B981",
                tr("Work", "کاری") to "#38BDF8",
                tr("Personal", "شخصی") to "#A78BFA",
                tr("Daily", "روزانه") to "#F59E0B",
                tr("Urgent", "فوری") to "#F43F5E"
            )
            suggestions.forEach { (lbl, col) ->
                presetRow.addView(TextView(this).apply {
                    text = lbl
                    textSize = 11.5f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.parseColor(col))
                    setBackgroundResource(R.drawable.bg_chip)
                    setPadding(dp(10), dp(5), dp(10), dp(5))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { marginEnd = dp(6) }
                    setOnClickListener {
                        etName.setText(lbl)
                        chosenColor = col
                        onColorGridRefresh?.invoke()
                    }
                })
            }
            presetScroll.addView(presetRow)
            root.addView(presetScroll)
        }

        root.addView(TextView(this).apply {
            text = tr("Folder Color", "رنگ پوشه")
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, dp(12), 0, dp(8))
        })

        val paletteWrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(paletteWrap)

        fun rebuildColorGrid() {
            paletteWrap.removeAllViews()
            val colors = (TodoManager.FOLDER_COLORS + StudyManager.getAllPaletteColors(this))
                .distinctBy { it.uppercase() }
            var row: LinearLayout? = null
            colors.forEachIndexed { i, hex ->
                if (i % 6 == 0) {
                    row = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        setPadding(0, 0, 0, dp(8))
                    }
                    paletteWrap.addView(row)
                }
                val sel = chosenColor.equals(hex, ignoreCase = true)
                row?.addView(View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginEnd = dp(8) }
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(Color.parseColor(hex))
                        if (sel) setStroke(dp(3), Color.WHITE)
                    }
                    setOnClickListener {
                        chosenColor = hex
                        rebuildColorGrid()
                    }
                })
            }
            paletteWrap.addView(TextView(this).apply {
                text = tr("🎨 Custom Color...", "🎨 ساخت رنگ دلخواه...")
                textSize = 12f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#34D399"))
                setBackgroundResource(R.drawable.bg_chip)
                setPadding(dp(12), dp(7), dp(12), dp(7))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(2) }
                setOnClickListener {
                    showCustomColorDialog(chosenColor) { picked ->
                        chosenColor = picked
                        rebuildColorGrid()
                    }
                }
            })
        }
        rebuildColorGrid()
        onColorGridRefresh = { rebuildColorGrid() }

        val ft = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, dp(14), 0, 0)
        }
        ft.addView(TextView(this).apply {
            text = tr("Cancel", "انصراف")
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#CBD5E1"))
            setBackgroundResource(R.drawable.bg_chip)
            setPadding(dp(15), dp(9), dp(15), dp(9))
            setOnClickListener { d.dismiss() }
        })
        ft.addView(TextView(this).apply {
            text = tr("Save", "ذخیره")
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#022C22"))
            setBackgroundResource(R.drawable.bg_btn_emerald)
            setPadding(dp(18), dp(9), dp(18), dp(9))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(8) }
            setOnClickListener {
                val name = etName.text?.toString()?.trim().orEmpty()
                if (name.isEmpty()) {
                    Toast.makeText(this@TodoActivity, tr("Enter folder name", "نام پوشه را وارد کنید"), Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val saved = TodoManager.addOrUpdateFolder(
                    this@TodoActivity,
                    TodoFolder(
                        id = existing?.id ?: UUID.randomUUID().toString(),
                        name = name,
                        colorHex = chosenColor,
                        createdAt = existing?.createdAt ?: System.currentTimeMillis()
                    )
                )
                d.dismiss()
                onSaved(saved)
                refreshAll()
            }
        })
        root.addView(ft)

        d.setContentView(root)
        val w = (resources.displayMetrics.widthPixels * 0.88f).toInt().coerceAtMost(dp(390))
        d.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(w, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        d.show()
    }

    private fun showCustomColorDialog(initialHex: String, onPicked: (String) -> Unit) {
        val d = Dialog(this)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val hsv = FloatArray(3)
        Color.colorToHSV(Color.parseColor(initialHex), hsv)

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_glass_dialog)
            setPadding(dp(18), dp(18), dp(18), dp(16))
            layoutDirection = if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        }
        card.addView(TextView(this).apply {
            text = tr("Custom Color", "انتخاب رنگ دلخواه")
            setTextColor(Color.WHITE)
            textSize = 16.5f
            setTypeface(null, Typeface.BOLD)
            setPadding(0, 0, 0, dp(10))
        })

        val preview = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(42)).apply {
                bottomMargin = dp(10)
            }
        }
        val tvHex = TextView(this).apply {
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(8))
        }
        fun syncPreview(): String {
            val c = Color.HSVToColor(hsv)
            val hex = String.format("#%06X", 0xFFFFFF and c)
            preview.background = GradientDrawable().apply {
                setColor(c)
                setStroke(dp(1), Color.WHITE)
                cornerRadius = dp(12).toFloat()
            }
            tvHex.text = hex
            return hex
        }
        card.addView(preview)
        card.addView(tvHex)
        syncPreview()

        fun addSlider(lbl: String, maxVal: Int, initVal: Int, onChange: (Int) -> Unit) {
            card.addView(TextView(this).apply {
                text = lbl
                textSize = 11.5f
                setTextColor(Color.parseColor("#94A3B8"))
            })
            card.addView(SeekBar(this).apply {
                max = maxVal
                progress = initVal
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                        onChange(p)
                        syncPreview()
                    }
                    override fun onStartTrackingTouch(sb: SeekBar?) {}
                    override fun onStopTrackingTouch(sb: SeekBar?) {}
                })
            })
        }

        addSlider(tr("Hue", "طیف رنگ"), 360, hsv[0].toInt()) { hsv[0] = it.toFloat() }
        addSlider(tr("Saturation", "غلظت"), 100, (hsv[1] * 100).toInt()) { hsv[1] = it / 100f }
        addSlider(tr("Brightness", "روشنایی"), 100, (hsv[2] * 100).toInt().coerceAtLeast(25)) {
            hsv[2] = it.coerceAtLeast(25) / 100f
        }

        val ft = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, dp(12), 0, 0)
        }
        ft.addView(TextView(this).apply {
            text = tr("Cancel", "انصراف")
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#CBD5E1"))
            setBackgroundResource(R.drawable.bg_chip)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            setOnClickListener { d.dismiss() }
        })
        ft.addView(TextView(this).apply {
            text = tr("Apply", "اعمال")
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#022C22"))
            setBackgroundResource(R.drawable.bg_btn_emerald)
            setPadding(dp(16), dp(8), dp(16), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(8) }
            setOnClickListener {
                val hex = syncPreview()
                StudyManager.addCustomColor(this@TodoActivity, hex)
                d.dismiss()
                onPicked(hex)
            }
        })
        card.addView(ft)

        d.setContentView(card)
        val w = (resources.displayMetrics.widthPixels * 0.86f).toInt().coerceAtMost(dp(370))
        d.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(w, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        d.show()
    }

    private fun showDeleteFolderConfirmDialog(folder: TodoFolder, taskCount: Int, onDeleted: () -> Unit) {
        val d = Dialog(this)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_glass_dialog)
            setPadding(dp(18), dp(18), dp(18), dp(18))
            layoutDirection = if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        }
        card.addView(TextView(this).apply {
            text = tr("Delete Folder", "حذف پوشه")
            setTextColor(Color.WHITE)
            textSize = 17f
            setTypeface(null, Typeface.BOLD)
        })
        card.addView(TextView(this).apply {
            text = if (taskCount > 0) {
                tr(
                    "Delete folder \"${folder.name}\"? Its $taskCount task(s) will move to General unless checked below.",
                    "پوشه «${folder.name}» حذف شود؟ $taskCount کار داخل آن به بخش عمومی منتقل می‌شوند مگر اینکه گزینه زیر را فعال کنید."
                )
            } else {
                tr("Delete empty folder \"${folder.name}\"?", "پوشه خالی «${folder.name}» حذف شود؟")
            }
            setTextColor(Color.parseColor("#CBD5E1"))
            textSize = 13.5f
            setPadding(0, dp(10), 0, dp(10))
        })

        var cbDeleteInside: CheckBox? = null
        if (taskCount > 0) {
            cbDeleteInside = CheckBox(this).apply {
                text = tr("Also delete $taskCount task(s) inside", "حذف تمام $taskCount کار داخل پوشه")
                setTextColor(Color.parseColor("#FCA5A5"))
                textSize = 12.5f
                isChecked = false
                setPadding(0, 0, 0, dp(12))
            }
            card.addView(cbDeleteInside)
        }

        val ft = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, dp(6), 0, 0)
        }
        ft.addView(TextView(this).apply {
            text = tr("Cancel", "انصراف")
            setTextColor(Color.parseColor("#CBD5E1"))
            textSize = 13.5f
            setTypeface(null, Typeface.BOLD)
            setBackgroundResource(R.drawable.bg_chip)
            setPadding(dp(16), dp(9), dp(16), dp(9))
            setOnClickListener { d.dismiss() }
        })
        ft.addView(TextView(this).apply {
            text = tr("Delete", "حذف")
            setTextColor(Color.WHITE)
            textSize = 13.5f
            setTypeface(null, Typeface.BOLD)
            setBackgroundResource(R.drawable.bg_btn_danger)
            setPadding(dp(18), dp(9), dp(18), dp(9))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(10) }
            setOnClickListener {
                TodoManager.deleteFolder(this@TodoActivity, folder.id, cbDeleteInside?.isChecked == true)
                d.dismiss()
                onDeleted()
            }
        })
        card.addView(ft)

        d.setContentView(card)
        val w = (resources.displayMetrics.widthPixels * 0.86f).toInt().coerceAtMost(dp(380))
        d.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(w, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        d.show()
    }

    private fun showDeleteConfirmDialog(title: String, message: String, onConfirm: () -> Unit) {
        val d = Dialog(this)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_glass_dialog)
            setPadding(dp(18), dp(18), dp(18), dp(18))
            layoutDirection = if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        }
        card.addView(TextView(this).apply {
            text = title
            setTextColor(Color.WHITE)
            textSize = 17f
            setTypeface(null, Typeface.BOLD)
        })
        card.addView(TextView(this).apply {
            text = message
            setTextColor(Color.parseColor("#CBD5E1"))
            textSize = 13.5f
            setPadding(0, dp(10), 0, dp(16))
        })
        val ft = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        ft.addView(TextView(this).apply {
            text = tr("Cancel", "انصراف")
            setTextColor(Color.parseColor("#CBD5E1"))
            textSize = 13.5f
            setTypeface(null, Typeface.BOLD)
            setBackgroundResource(R.drawable.bg_chip)
            setPadding(dp(16), dp(9), dp(16), dp(9))
            setOnClickListener { d.dismiss() }
        })
        ft.addView(TextView(this).apply {
            text = tr("Delete", "حذف")
            setTextColor(Color.WHITE)
            textSize = 13.5f
            setTypeface(null, Typeface.BOLD)
            setBackgroundResource(R.drawable.bg_btn_danger)
            setPadding(dp(18), dp(9), dp(18), dp(9))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(10) }
            setOnClickListener {
                d.dismiss()
                onConfirm()
            }
        })
        card.addView(ft)
        d.setContentView(card)
        val w = (resources.displayMetrics.widthPixels * 0.86f).toInt().coerceAtMost(dp(380))
        d.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(w, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        d.show()
    }
}
