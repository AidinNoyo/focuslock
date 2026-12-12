package org.ny.focuslock

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID

enum class TodoPriority(
    val level: Int,
    val colorHex: String,
    val labelEn: String,
    val labelFa: String,
    val badgeText: String
) {
    LOW(0, "#64748B", "Low", "کم", "L"),
    MEDIUM(1, "#38BDF8", "Medium", "متوسط", "M"),
    HIGH(2, "#F59E0B", "High", "زیاد", "H"),
    URGENT(3, "#F43F5E", "Urgent", "فوری", "!");

    companion object {
        fun fromLevel(level: Int): TodoPriority = values().firstOrNull { it.level == level } ?: MEDIUM
        fun fromName(name: String?): TodoPriority =
            values().firstOrNull { it.name.equals(name, ignoreCase = true) } ?: MEDIUM
    }
}

enum class TodoFilterMode {
    ACTIVE,
    ALL,
    TODAY,
    HIGH_PRIORITY,
    COMPLETED
}

enum class TodoSortMode {
    SMART,
    DUE_DATE,
    PRIORITY,
    NEWEST
}

data class TodoFolder(
    val id: String,
    val name: String,
    val colorHex: String = "#10B981",
    val createdAt: Long = System.currentTimeMillis()
)

data class TodoSubtask(
    val id: String,
    val title: String,
    val isDone: Boolean = false
)

data class TodoItem(
    val id: String,
    val folderId: String? = null,
    val title: String,
    val note: String = "",
    val priority: TodoPriority = TodoPriority.MEDIUM,
    val isDone: Boolean = false,
    val isPinned: Boolean = false,
    val dueAtMillis: Long? = null,
    val hasDueTime: Boolean = false,
    val subtasks: List<TodoSubtask> = emptyList(),
    val focusMinutes: Int = 25,
    val linkedSubjectId: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val completedAt: Long? = null,
    val updatedAt: Long = System.currentTimeMillis()
)

object TodoManager {
    private const val PREFS_NAME = "focuslock_todo_prefs"
    private const val KEY_FOLDERS = "todo_folders_json"
    private const val KEY_ITEMS = "todo_items_json"
    private const val KEY_SELECTED_FOLDER = "todo_selected_folder"

    const val FOLDER_ALL = "__ALL__"
    const val FOLDER_UNGROUPED = "__UNGROUPED__"

    val FOLDER_COLORS = listOf(
        "#10B981", "#38BDF8", "#A78BFA", "#F59E0B",
        "#F43F5E", "#EC4899", "#2DD4BF", "#60A5FA",
        "#FB923C", "#84CC16", "#E879F9", "#94A3B8"
    )

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isPersian(context: Context): Boolean = FocusStateManager.getLanguage(context) == "fa"

    fun getSelectedFolderFilter(context: Context): String =
        prefs(context).getString(KEY_SELECTED_FOLDER, FOLDER_ALL) ?: FOLDER_ALL

    fun setSelectedFolderFilter(context: Context, filter: String) {
        prefs(context).edit().putString(KEY_SELECTED_FOLDER, filter).apply()
        if (!CloudSyncManager.isSuppressed()) {
            CloudSyncManager.onLocalMutation(context)
        }
    }

    fun getFolders(context: Context): List<TodoFolder> {
        val raw = prefs(context).getString(KEY_FOLDERS, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val id = o.optString("id", "").trim()
                val name = o.optString("name", "").trim()
                if (id.isEmpty() || name.isEmpty()) return@mapNotNull null
                TodoFolder(
                    id = id,
                    name = name,
                    colorHex = o.optString("color", "#10B981"),
                    createdAt = o.optLong("createdAt", System.currentTimeMillis())
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveFolders(context: Context, list: List<TodoFolder>) {
        val prevIds = getFolders(context).map { it.id }.toSet()
        val arr = JSONArray()
        list.forEach { f ->
            arr.put(JSONObject().apply {
                put("id", f.id)
                put("name", f.name)
                put("color", f.colorHex)
                put("createdAt", f.createdAt)
            })
        }
        prefs(context).edit().putString(KEY_FOLDERS, arr.toString()).apply()
        if (!CloudSyncManager.isSuppressed()) {
            val newIds = list.map { it.id }.toSet()
            CloudSyncManager.recordChanges(context, "todo_folders", prevIds - newIds, newIds - prevIds)
        }
    }

    fun addOrUpdateFolder(context: Context, folder: TodoFolder): TodoFolder {
        val current = getFolders(context).toMutableList()
        val idx = current.indexOfFirst { it.id == folder.id }
        if (idx >= 0) {
            current[idx] = folder
        } else {
            current.add(folder)
        }
        saveFolders(context, current)
        return folder
    }

    fun moveFolder(context: Context, folderId: String, delta: Int) {
        val list = getFolders(context).toMutableList()
        val idx = list.indexOfFirst { it.id == folderId }
        val target = idx + delta
        if (idx < 0 || target !in list.indices) return
        val item = list.removeAt(idx)
        list.add(target, item)
        saveFolders(context, list)
    }

    fun deleteFolder(context: Context, folderId: String, deleteTasksInside: Boolean) {
        val folders = getFolders(context).filterNot { it.id == folderId }
        saveFolders(context, folders)
        val items = getItems(context)
        val now = System.currentTimeMillis()
        val updatedItems = if (deleteTasksInside) {
            items.filterNot { it.folderId == folderId }
        } else {
            items.map { if (it.folderId == folderId) it.copy(folderId = null, updatedAt = now) else it }
        }
        saveItems(context, updatedItems)
        if (getSelectedFolderFilter(context) == folderId) {
            setSelectedFolderFilter(context, FOLDER_ALL)
        }
    }

    fun getItems(context: Context): List<TodoItem> {
        val raw = prefs(context).getString(KEY_ITEMS, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val id = o.optString("id", "").trim()
                val title = o.optString("title", "").trim()
                if (id.isEmpty() || title.isEmpty()) return@mapNotNull null
                val subArr = o.optJSONArray("subtasks")
                val subtasks = if (subArr != null) {
                    (0 until subArr.length()).mapNotNull { j ->
                        val so = subArr.optJSONObject(j) ?: return@mapNotNull null
                        val sid = so.optString("id", UUID.randomUUID().toString())
                        val st = so.optString("title", "").trim()
                        if (st.isEmpty()) null else TodoSubtask(sid, st, so.optBoolean("done", false))
                    }
                } else emptyList()
                val folderStr = o.optString("folderId", "").trim()
                val subjectStr = o.optString("linkedSubjectId", "").trim()
                val due = if (o.has("dueAtMillis") && !o.isNull("dueAtMillis")) o.optLong("dueAtMillis", -1L).takeIf { it > 0L } else null
                val completed = if (o.has("completedAt") && !o.isNull("completedAt")) o.optLong("completedAt", -1L).takeIf { it > 0L } else null
                val createdAt = o.optLong("createdAt", System.currentTimeMillis())
                val updatedAt = o.optLong("updatedAt", createdAt)
                TodoItem(
                    id = id,
                    folderId = folderStr.takeIf { it.isNotEmpty() },
                    title = title,
                    note = o.optString("note", ""),
                    priority = TodoPriority.fromName(o.optString("priority", "MEDIUM")),
                    isDone = o.optBoolean("isDone", false),
                    isPinned = o.optBoolean("isPinned", false),
                    dueAtMillis = due,
                    hasDueTime = o.optBoolean("hasDueTime", false),
                    subtasks = subtasks,
                    focusMinutes = o.optInt("focusMinutes", 25).coerceIn(1, 720),
                    linkedSubjectId = subjectStr.takeIf { it.isNotEmpty() },
                    createdAt = createdAt,
                    completedAt = completed,
                    updatedAt = updatedAt
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveItems(context: Context, list: List<TodoItem>) {
        val prevIds = getItems(context).map { it.id }.toSet()
        val arr = JSONArray()
        list.forEach { item ->
            arr.put(JSONObject().apply {
                put("id", item.id)
                put("folderId", item.folderId ?: "")
                put("title", item.title)
                put("note", item.note)
                put("priority", item.priority.name)
                put("isDone", item.isDone)
                put("isPinned", item.isPinned)
                if (item.dueAtMillis != null) put("dueAtMillis", item.dueAtMillis) else put("dueAtMillis", JSONObject.NULL)
                put("hasDueTime", item.hasDueTime)
                val subArr = JSONArray()
                item.subtasks.forEach { st ->
                    subArr.put(JSONObject().apply {
                        put("id", st.id)
                        put("title", st.title)
                        put("done", st.isDone)
                    })
                }
                put("subtasks", subArr)
                put("focusMinutes", item.focusMinutes)
                put("linkedSubjectId", item.linkedSubjectId ?: "")
                put("createdAt", item.createdAt)
                if (item.completedAt != null) put("completedAt", item.completedAt) else put("completedAt", JSONObject.NULL)
                put("updatedAt", item.updatedAt)
            })
        }
        prefs(context).edit().putString(KEY_ITEMS, arr.toString()).apply()
        if (!CloudSyncManager.isSuppressed()) {
            val newIds = list.map { it.id }.toSet()
            CloudSyncManager.recordTodayStats(context)
            CloudSyncManager.recordChanges(context, "todo_items", prevIds - newIds, newIds - prevIds)
        }
    }

    fun addOrUpdateItem(context: Context, item: TodoItem): TodoItem {
        val stamped = item.copy(updatedAt = System.currentTimeMillis())
        val current = getItems(context).toMutableList()
        val idx = current.indexOfFirst { it.id == stamped.id }
        if (idx >= 0) {
            current[idx] = stamped
        } else {
            current.add(0, stamped)
        }
        saveItems(context, current)
        return stamped
    }

    fun toggleItemDone(context: Context, itemId: String): Boolean {
        val list = getItems(context).toMutableList()
        val idx = list.indexOfFirst { it.id == itemId }
        if (idx < 0) return false
        val old = list[idx]
        val nextDone = !old.isDone
        val now = System.currentTimeMillis()
        list[idx] = old.copy(
            isDone = nextDone,
            completedAt = if (nextDone) now else null,
            updatedAt = now
        )
        saveItems(context, list)
        return nextDone
    }

    fun toggleItemPin(context: Context, itemId: String): Boolean {
        val list = getItems(context).toMutableList()
        val idx = list.indexOfFirst { it.id == itemId }
        if (idx < 0) return false
        val old = list[idx]
        val next = !old.isPinned
        list[idx] = old.copy(isPinned = next, updatedAt = System.currentTimeMillis())
        saveItems(context, list)
        return next
    }

    fun toggleSubtaskDone(context: Context, itemId: String, subtaskId: String) {
        val list = getItems(context).toMutableList()
        val idx = list.indexOfFirst { it.id == itemId }
        if (idx < 0) return
        val old = list[idx]
        val updatedSubs = old.subtasks.map { s ->
            if (s.id == subtaskId) s.copy(isDone = !s.isDone) else s
        }
        list[idx] = old.copy(subtasks = updatedSubs, updatedAt = System.currentTimeMillis())
        saveItems(context, list)
    }

    fun deleteItem(context: Context, itemId: String) {
        saveItems(context, getItems(context).filterNot { it.id == itemId })
    }

    fun clearCompleted(context: Context, folderFilter: String?): Int {
        val current = getItems(context)
        val kept = current.filterNot { item ->
            if (!item.isDone) return@filterNot false
            when (folderFilter) {
                null, FOLDER_ALL -> true
                FOLDER_UNGROUPED -> item.folderId == null
                else -> item.folderId == folderFilter
            }
        }
        saveItems(context, kept)
        return current.size - kept.size
    }

    fun getPendingCount(context: Context): Int = getItems(context).count { !it.isDone }

    fun getCompletedCount(context: Context): Int = getItems(context).count { it.isDone }

    fun getTotalCount(context: Context): Int = getItems(context).size

    fun startOfTodayMillis(): Long {
        val c = Calendar.getInstance()
        c.set(Calendar.HOUR_OF_DAY, 0)
        c.set(Calendar.MINUTE, 0)
        c.set(Calendar.SECOND, 0)
        c.set(Calendar.MILLISECOND, 0)
        return c.timeInMillis
    }

    fun endOfTodayMillis(): Long {
        val c = Calendar.getInstance()
        c.set(Calendar.HOUR_OF_DAY, 23)
        c.set(Calendar.MINUTE, 59)
        c.set(Calendar.SECOND, 59)
        c.set(Calendar.MILLISECOND, 999)
        return c.timeInMillis
    }

    fun isDueToday(item: TodoItem): Boolean {
        val d = item.dueAtMillis ?: return false
        return d in startOfTodayMillis()..endOfTodayMillis()
    }

    fun isOverdue(item: TodoItem): Boolean {
        if (item.isDone) return false
        val d = item.dueAtMillis ?: return false
        return if (item.hasDueTime) {
            d < System.currentTimeMillis()
        } else {
            d < startOfTodayMillis()
        }
    }

    fun formatDueLabel(dueAtMillis: Long, hasTime: Boolean, fa: Boolean): String {
        val calDue = Calendar.getInstance().apply { timeInMillis = dueAtMillis }
        val calNow = Calendar.getInstance()
        val sameYear = calDue.get(Calendar.YEAR) == calNow.get(Calendar.YEAR)
        val dayDiff = ((startOfDay(dueAtMillis) - startOfTodayMillis()) / 86_400_000L).toInt()
        val dayStr = when (dayDiff) {
            0 -> if (fa) "امروز" else "Today"
            1 -> if (fa) "فردا" else "Tomorrow"
            -1 -> if (fa) "دیروز" else "Yesterday"
            else -> {
                val pattern = if (sameYear) "MMM d" else "MMM d, yy"
                SimpleDateFormat(pattern, Locale.US).format(Date(dueAtMillis))
            }
        }
        return if (hasTime) {
            val timeStr = SimpleDateFormat("HH:mm", Locale.US).format(Date(dueAtMillis))
            "$dayStr • $timeStr"
        } else {
            dayStr
        }
    }

    private fun startOfDay(millis: Long): Long {
        val c = Calendar.getInstance().apply { timeInMillis = millis }
        c.set(Calendar.HOUR_OF_DAY, 0)
        c.set(Calendar.MINUTE, 0)
        c.set(Calendar.SECOND, 0)
        c.set(Calendar.MILLISECOND, 0)
        return c.timeInMillis
    }

    fun hasAnyUserData(context: Context): Boolean =
        getFolders(context).isNotEmpty() || getItems(context).isNotEmpty()

    fun clearUserDataSilent(context: Context) {
        CloudSyncManager.runSuppressingMutations {
            prefs(context).edit().clear().apply()
        }
    }

    fun exportCloudJson(context: Context): JSONObject {
        val p = prefs(context)
        return JSONObject().apply {
            put("selected_folder", getSelectedFolderFilter(context))
            put("folders", try { JSONArray(p.getString(KEY_FOLDERS, "[]") ?: "[]") } catch (_: Exception) { JSONArray() })
            put("items", try { JSONArray(p.getString(KEY_ITEMS, "[]") ?: "[]") } catch (_: Exception) { JSONArray() })
        }
    }

    fun importCloudJsonSilent(context: Context, obj: JSONObject) {
        CloudSyncManager.runSuppressingMutations {
            val ed = prefs(context).edit()
            val sel = obj.optString("selected_folder", FOLDER_ALL).trim().ifEmpty { FOLDER_ALL }
            ed.putString(KEY_SELECTED_FOLDER, sel)
            ed.putString(KEY_FOLDERS, (obj.optJSONArray("folders") ?: JSONArray()).toString())
            ed.putString(KEY_ITEMS, (obj.optJSONArray("items") ?: JSONArray()).toString())
            ed.apply()
        }
    }
}
