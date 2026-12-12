package org.ny.focuslock

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.UUID

data class StudySubject(
    val id: String,
    val name: String,
    val colorHex: String
)

data class PresetCourse(
    val key: String,
    val name: String,
    val colorHex: String,
    val enabled: Boolean = true
)

data class StudyPreset(
    val id: String,
    val titleFa: String,
    val titleEn: String,
    val descFa: String,
    val descEn: String,
    val courses: List<PresetCourse>
)

data class BreakInterval(
    val startMillis: Long,
    val endMillis: Long,
    val isLive: Boolean = false
) {
    val durationMillis: Long get() = (endMillis - startMillis).coerceAtLeast(0L)
}

data class StudySession(
    val id: String,
    val subjectId: String,
    val subjectName: String,
    val colorHex: String,
    val startMillis: Long,
    val endMillis: Long,
    val isLive: Boolean = false,
    val breaks: List<BreakInterval> = emptyList(),
    val note: String = ""
) {
    val durationMillis: Long get() = (endMillis - startMillis).coerceAtLeast(0L)

    fun breakMillisIn(rangeStart: Long = startMillis, rangeEnd: Long = endMillis): Long {
        val a = maxOf(startMillis, rangeStart)
        val b = minOf(endMillis, rangeEnd)
        if (b <= a) return 0L
        return breaks.sumOf { br ->
            val ba = maxOf(br.startMillis, a)
            val bb = minOf(br.endMillis, b)
            (bb - ba).coerceAtLeast(0L)
        }.coerceAtMost(b - a)
    }

    fun effectiveStudyMillisIn(rangeStart: Long = startMillis, rangeEnd: Long = endMillis): Long {
        val total = (minOf(endMillis, rangeEnd) - maxOf(startMillis, rangeStart)).coerceAtLeast(0L)
        return (total - breakMillisIn(rangeStart, rangeEnd)).coerceAtLeast(0L)
    }

    val breakMillis: Long get() = breakMillisIn()
    val studyMillis: Long get() = effectiveStudyMillisIn()
}

object StudyManager {
    private const val PREF = "focuslock_study_prefs"
    private const val KEY_MODE = "study_mode_enabled"
    private const val KEY_SELECTED = "selected_subject_id"
    private const val KEY_SUBJECTS = "subjects_json"
    private const val KEY_SESSIONS = "sessions_json"
    private const val KEY_CUSTOM_COLORS = "custom_colors_json"
    private const val KEY_TIMELINE_HORIZONTAL = "timeline_horizontal"
    private const val KEY_ACTIVE_PRESETS = "active_presets_json"
    private const val KEY_PRESET_OVERRIDES = "preset_overrides_json"
    private const val KEY_ACTIVE_START = "active_study_start_ms"
    private const val KEY_ACTIVE_SUBJ = "active_study_subj_id"
    private const val KEY_ACTIVE_ID = "active_study_session_id"
    private const val KEY_ACTIVE_BREAKS = "active_study_breaks_json"
    private const val KEY_ACTIVE_BREAK_START = "active_study_break_start_ms"
    private const val KEY_ACTIVE_NOTE = "active_study_note"

    val COLOR_PALETTE = listOf(
        "#10B981", "#06B6D4", "#3B82F6", "#8B5CF6",
        "#EC4899", "#F59E0B", "#EF4444", "#84CC16"
    )

    private val DEFAULT_PRESETS = listOf(
        StudyPreset(
            id = "math12",
            titleFa = "ریاضی و فیزیک (دوازدهم ایران)",
            titleEn = "Math & Physics (12th Grade Iran)",
            descFa = "حسابان، هندسه، گسسته، فیزیک، شیمی و عمومی‌ها",
            descEn = "Calculus, Geometry, Discrete Math, Physics, Chemistry & General",
            courses = listOf(
                PresetCourse("hesaban2", "حسابان ۲", "#10B981"),
                PresetCourse("hendese3", "هندسه ۳", "#06B6D4"),
                PresetCourse("gosaste", "ریاضیات گسسته", "#3B82F6"),
                PresetCourse("fizik3", "فیزیک ۳", "#8B5CF6"),
                PresetCourse("shimi3", "شیمی ۳", "#EC4899"),
                PresetCourse("farsi3", "فارسی ۳", "#F59E0B"),
                PresetCourse("arabi3", "عربی ۳", "#14B8A6"),
                PresetCourse("zaban3", "زبان انگلیسی ۳", "#6366F1"),
                PresetCourse("dini3", "دین و زندگی ۳", "#84CC16"),
                PresetCourse("hoviyat", "هویت اجتماعی", "#F97316"),
                PresetCourse("salamat", "سلامت و بهداشت", "#0EA5E9"),
                PresetCourse("negaresh3", "نگارش ۳", "#A855F7")
            )
        ),
        StudyPreset(
            id = "exp12",
            titleFa = "علوم تجربی (دوازدهم ایران)",
            titleEn = "Experimental Sciences (12th Grade Iran)",
            descFa = "زیست‌شناسی، فیزیک، شیمی، ریاضی و عمومی‌ها",
            descEn = "Biology, Physics, Chemistry, Math & General",
            courses = listOf(
                PresetCourse("zist3", "زیست‌شناسی ۳", "#10B981"),
                PresetCourse("fizik3", "فیزیک ۳", "#8B5CF6"),
                PresetCourse("shimi3", "شیمی ۳", "#EC4899"),
                PresetCourse("riazi3", "ریاضی ۳", "#3B82F6"),
                PresetCourse("farsi3", "فارسی ۳", "#F59E0B"),
                PresetCourse("arabi3", "عربی ۳", "#14B8A6"),
                PresetCourse("zaban3", "زبان انگلیسی ۳", "#6366F1"),
                PresetCourse("dini3", "دین و زندگی ۳", "#84CC16"),
                PresetCourse("hoviyat", "هویت اجتماعی", "#F97316"),
                PresetCourse("salamat", "سلامت و بهداشت", "#0EA5E9"),
                PresetCourse("negaresh3", "نگارش ۳", "#A855F7")
            )
        ),
        StudyPreset(
            id = "hum12",
            titleFa = "علوم انسانی (دوازدهم ایران)",
            titleEn = "Humanities (12th Grade Iran)",
            descFa = "فنون ادبی، عربی، فلسفه، جامعه‌شناسی، ریاضی و تاریخ",
            descEn = "Literature, Arabic, Philosophy, Sociology, Math & History",
            courses = listOf(
                PresetCourse("fonoon3", "علوم و فنون ادبی ۳", "#F59E0B"),
                PresetCourse("arabi3_hum", "عربی ۳ (تخصصی)", "#14B8A6"),
                PresetCourse("riazi_amar3", "ریاضی و آمار ۳", "#3B82F6"),
                PresetCourse("falsafe2", "فلسفه ۲", "#8B5CF6"),
                PresetCourse("jamee3", "جامعه‌شناسی ۳", "#EC4899"),
                PresetCourse("tarikh3", "تاریخ ۳", "#F97316"),
                PresetCourse("joghrafia3", "جغرافیا ۳", "#06B6D4"),
                PresetCourse("farsi3", "فارسی ۳", "#10B981"),
                PresetCourse("zaban3", "زبان انگلیسی ۳", "#6366F1"),
                PresetCourse("dini3", "دین و زندگی ۳", "#84CC16"),
                PresetCourse("hoviyat", "هویت اجتماعی", "#FB7185"),
                PresetCourse("salamat", "سلامت و بهداشت", "#0EA5E9"),
                PresetCourse("negaresh3", "نگارش ۳", "#A855F7")
            )
        )
    )

    fun isPersian(context: Context): Boolean = FocusStateManager.getLanguage(context) == "fa"
    fun isFocusRunning(context: Context): Boolean = FocusStateManager.isRunning(context)

    private fun prefs(context: Context) = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    fun isStudyModeEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_MODE, false)

    fun setStudyModeEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_MODE, enabled).apply()
        if (!enabled) {
            finalizeActiveSession(context)
        }
        CloudSyncManager.onLocalMutation(context)
    }

    fun isTimelineHorizontal(context: Context): Boolean = prefs(context).getBoolean(KEY_TIMELINE_HORIZONTAL, false)

    fun setTimelineHorizontal(context: Context, horizontal: Boolean) {
        prefs(context).edit().putBoolean(KEY_TIMELINE_HORIZONTAL, horizontal).apply()
        CloudSyncManager.onLocalMutation(context)
    }

    fun getSelectedSubjectId(context: Context): String? = prefs(context).getString(KEY_SELECTED, null)

    fun setSelectedSubjectId(context: Context, id: String?) {
        prefs(context).edit().putString(KEY_SELECTED, id).apply()
        CloudSyncManager.onLocalMutation(context)
    }

    fun getSelectedSubject(context: Context): StudySubject? {
        if (!isStudyModeEnabled(context)) return null
        val id = getSelectedSubjectId(context) ?: return null
        return getSubjects(context).firstOrNull { it.id == id }
    }

    fun getCustomColors(context: Context): List<String> {
        val raw = prefs(context).getString(KEY_CUSTOM_COLORS, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                arr.optString(i, "").trim().uppercase(Locale.US).takeIf { it.startsWith("#") && (it.length == 7 || it.length == 9) }
            }.distinct()
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun addCustomColor(context: Context, hex: String) {
        val norm = hex.trim().uppercase(Locale.US)
        if (!norm.startsWith("#") || (norm.length != 7 && norm.length != 9)) return
        if (COLOR_PALETTE.any { it.equals(norm, ignoreCase = true) }) return
        val list = getCustomColors(context).toMutableList()
        if (list.any { it.equals(norm, ignoreCase = true) }) return
        list.add(norm)
        val arr = JSONArray()
        list.forEach { arr.put(it) }
        prefs(context).edit().putString(KEY_CUSTOM_COLORS, arr.toString()).apply()
        CloudSyncManager.onLocalMutation(context)
    }

    fun removeCustomColor(context: Context, hex: String) {
        val norm = hex.trim().uppercase(Locale.US)
        val list = getCustomColors(context).filterNot { it.equals(norm, ignoreCase = true) }
        val arr = JSONArray()
        list.forEach { arr.put(it) }
        prefs(context).edit().putString(KEY_CUSTOM_COLORS, arr.toString()).apply()
        CloudSyncManager.onLocalMutation(context)
    }

    fun getAllPaletteColors(context: Context): List<String> =
        (COLOR_PALETTE + getCustomColors(context)).distinctBy { it.uppercase(Locale.US) }

    fun getSubjects(context: Context): List<StudySubject> {
        val raw = prefs(context).getString(KEY_SUBJECTS, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                StudySubject(o.getString("id"), o.getString("name"), o.optString("color", "#10B981"))
            }
        } catch (_: Exception) { emptyList() }
    }

    fun saveSubjects(context: Context, list: List<StudySubject>) {
        val prevIds = getSubjects(context).map { it.id }.toSet()
        val newIds = list.map { it.id }.toSet()
        val arr = JSONArray()
        list.forEach { s ->
            arr.put(JSONObject().apply {
                put("id", s.id)
                put("name", s.name)
                put("color", s.colorHex)
            })
        }
        prefs(context).edit().putString(KEY_SUBJECTS, arr.toString()).apply()
        val sel = getSelectedSubjectId(context)
        if (sel != null && list.none { it.id == sel }) setSelectedSubjectId(context, null)
        CloudSyncManager.recordChanges(context, "study_subjects", prevIds - newIds, newIds - prevIds)
    }

    // --- Presets Management ---
    private fun presetSubjectId(presetId: String, courseKey: String): String = "preset_${presetId}__${courseKey}"

    private fun getPresetOverridesJson(context: Context): JSONObject {
        val raw = prefs(context).getString(KEY_PRESET_OVERRIDES, null) ?: return JSONObject()
        return try { JSONObject(raw) } catch (_: Exception) { JSONObject() }
    }

    fun getPresets(context: Context): List<StudyPreset> {
        val overrides = getPresetOverridesJson(context)
        return DEFAULT_PRESETS.map { base ->
            val arr = overrides.optJSONArray(base.id)
            if (arr == null) {
                base
            } else {
                val parsed = (0 until arr.length()).mapNotNull { i ->
                    val o = arr.optJSONObject(i) ?: return@mapNotNull null
                    val k = o.optString("key", "").trim()
                    val n = o.optString("name", "").trim()
                    val c = o.optString("color", "#10B981").trim()
                    val e = o.optBoolean("enabled", true)
                    if (k.isEmpty() || n.isEmpty()) null else PresetCourse(k, n, c, e)
                }
                base.copy(courses = parsed)
            }
        }
    }

    fun getActivePresetIds(context: Context): Set<String> {
        val raw = prefs(context).getString(KEY_ACTIVE_PRESETS, null) ?: return emptySet()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i -> arr.optString(i, "").takeIf { it.isNotEmpty() } }.toSet()
        } catch (_: Exception) { emptySet() }
    }

    fun isPresetEnabled(context: Context, presetId: String): Boolean =
        getActivePresetIds(context).contains(presetId)

    fun setPresetEnabled(context: Context, presetId: String, enabled: Boolean) {
        val active = getActivePresetIds(context).toMutableSet()
        if (enabled) active.add(presetId) else active.remove(presetId)
        val arr = JSONArray()
        active.forEach { arr.put(it) }
        prefs(context).edit().putString(KEY_ACTIVE_PRESETS, arr.toString()).apply()
        CloudSyncManager.onLocalMutation(context)
        syncPresetSubjects(context, presetId, enabled)
    }

    fun savePresetCourses(context: Context, presetId: String, courses: List<PresetCourse>) {
        val overrides = getPresetOverridesJson(context)
        val arr = JSONArray()
        courses.forEach { c ->
            arr.put(JSONObject().apply {
                put("key", c.key)
                put("name", c.name)
                put("color", c.colorHex)
                put("enabled", c.enabled)
            })
        }
        overrides.put(presetId, arr)
        prefs(context).edit().putString(KEY_PRESET_OVERRIDES, overrides.toString()).apply()
        CloudSyncManager.onLocalMutation(context)
        if (isPresetEnabled(context, presetId)) {
            syncPresetSubjects(context, presetId, true)
        }
    }

    fun resetPresetToDefault(context: Context, presetId: String) {
        val overrides = getPresetOverridesJson(context)
        overrides.remove(presetId)
        prefs(context).edit().putString(KEY_PRESET_OVERRIDES, overrides.toString()).apply()
        CloudSyncManager.onLocalMutation(context)
        if (isPresetEnabled(context, presetId)) {
            syncPresetSubjects(context, presetId, true)
        }
    }

    private fun syncPresetSubjects(context: Context, presetId: String, enabled: Boolean) {
        val prefix = "preset_${presetId}__"
        val current = getSubjects(context).filterNot { it.id.startsWith(prefix) }.toMutableList()
        if (enabled) {
            val preset = getPresets(context).firstOrNull { it.id == presetId }
            preset?.courses?.filter { it.enabled }?.forEach { c ->
                current.add(StudySubject(presetSubjectId(presetId, c.key), c.name, c.colorHex))
            }
        }
        saveSubjects(context, current)
    }

    private fun parseBreaks(arr: JSONArray?): List<BreakInterval> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val a = o.optLong("start", 0L)
            val b = o.optLong("end", 0L)
            if (b > a) BreakInterval(a, b, isLive = false) else null
        }.sortedBy { it.startMillis }
    }

    private fun encodeBreaks(list: List<BreakInterval>): JSONArray {
        val arr = JSONArray()
        list.filter { !it.isLive && it.endMillis > it.startMillis }.forEach { b ->
            arr.put(JSONObject().apply {
                put("start", b.startMillis)
                put("end", b.endMillis)
            })
        }
        return arr
    }

    fun getSessions(context: Context): List<StudySession> {
        val raw = prefs(context).getString(KEY_SESSIONS, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                StudySession(
                    id = o.getString("id"),
                    subjectId = o.getString("subjectId"),
                    subjectName = o.getString("subjectName"),
                    colorHex = o.optString("color", "#10B981"),
                    startMillis = o.getLong("start"),
                    endMillis = o.getLong("end"),
                    isLive = false,
                    breaks = parseBreaks(o.optJSONArray("breaks")),
                    note = o.optString("note", "")
                )
            }.sortedBy { it.startMillis }
        } catch (_: Exception) { emptyList() }
    }

    fun saveSessions(context: Context, list: List<StudySession>) {
        val prevIds = getSessions(context).map { it.id }.toSet()
        val cleanList = list.filter { !it.isLive }
        val newIds = cleanList.map { it.id }.toSet()
        val arr = JSONArray()
        cleanList.forEach { s ->
            arr.put(JSONObject().apply {
                put("id", s.id)
                put("subjectId", s.subjectId)
                put("subjectName", s.subjectName)
                put("color", s.colorHex)
                put("start", s.startMillis)
                put("end", s.endMillis)
                if (s.breaks.isNotEmpty()) {
                    put("breaks", encodeBreaks(s.breaks))
                }
                if (s.note.isNotBlank()) {
                    put("note", s.note)
                }
            })
        }
        prefs(context).edit().putString(KEY_SESSIONS, arr.toString()).apply()
        CloudSyncManager.recordTodayStats(context)
        CloudSyncManager.recordChanges(context, "study_sessions", prevIds - newIds, newIds - prevIds)
    }

    fun updateSessionNote(context: Context, sessionId: String, note: String, isLive: Boolean = false) {
        val clean = note.trim()
        val p = prefs(context)
        if (isLive || p.getString(KEY_ACTIVE_ID, null) == sessionId) {
            p.edit().putString(KEY_ACTIVE_NOTE, clean).apply()
            return
        }
        val list = getSessions(context).map { s ->
            if (s.id == sessionId) s.copy(note = clean) else s
        }
        saveSessions(context, list)
    }

    fun deleteSession(context: Context, sessionId: String) {
        saveSessions(context, getSessions(context).filterNot { it.id == sessionId })
    }

    fun isBreakActive(context: Context): Boolean {
        if (!isFocusRunning(context) || !isStudyModeEnabled(context)) return false
        return prefs(context).getLong(KEY_ACTIVE_BREAK_START, 0L) > 0L
    }

    fun startBreak(context: Context): Boolean {
        if (!isFocusRunning(context) || !isStudyModeEnabled(context)) return false
        val p = prefs(context)
        if (p.getLong(KEY_ACTIVE_BREAK_START, 0L) > 0L) return true
        p.edit().putLong(KEY_ACTIVE_BREAK_START, System.currentTimeMillis()).apply()
        return true
    }

    fun endBreak(context: Context, endOverride: Long = System.currentTimeMillis()): Boolean {
        val p = prefs(context)
        val bStart = p.getLong(KEY_ACTIVE_BREAK_START, 0L)
        p.edit().remove(KEY_ACTIVE_BREAK_START).apply()
        if (bStart <= 0L) return false
        if (hasPendingActiveSession(context) && endOverride > bStart) {
            val existing = getActiveBreaksInternal(context).toMutableList()
            existing.add(BreakInterval(bStart, endOverride, isLive = false))
            p.edit().putString(KEY_ACTIVE_BREAKS, encodeBreaks(existing).toString()).apply()
        }
        return true
    }

    fun toggleBreak(context: Context): Boolean {
        return if (isBreakActive(context)) {
            endBreak(context)
            false
        } else {
            startBreak(context)
            true
        }
    }

    private fun getActiveBreaksInternal(context: Context): List<BreakInterval> {
        val raw = prefs(context).getString(KEY_ACTIVE_BREAKS, null) ?: return emptyList()
        return try {
            parseBreaks(JSONArray(raw))
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun getLiveSession(context: Context): StudySession? {
        val p = prefs(context)
        val start = p.getLong(KEY_ACTIVE_START, 0L)
        if (start <= 0L) return null
        if (!isFocusRunning(context)) return null
        val subjId = p.getString(KEY_ACTIVE_SUBJ, null) ?: return null
        val subj = getSubjects(context).firstOrNull { it.id == subjId } ?: return null
        val id = p.getString(KEY_ACTIVE_ID, null) ?: "live"
        val activeNote = p.getString(KEY_ACTIVE_NOTE, "") ?: ""
        val now = System.currentTimeMillis()

        val allBreaks = getActiveBreaksInternal(context).toMutableList()
        val liveBreakStart = p.getLong(KEY_ACTIVE_BREAK_START, 0L)
        if (liveBreakStart > 0L && now > liveBreakStart) {
            allBreaks.add(BreakInterval(maxOf(start, liveBreakStart), now, isLive = true))
        }
        return StudySession(id, subj.id, subj.name, subj.colorHex, start, now, isLive = true, breaks = allBreaks, note = activeNote)
    }

    fun getSessionsWithLive(context: Context): List<StudySession> {
        val base = getSessions(context)
        val live = getLiveSession(context) ?: return base
        return (base + live).sortedBy { it.startMillis }
    }

    fun beginActiveSessionIfIdle(context: Context) {
        val p = prefs(context)
        if (p.getLong(KEY_ACTIVE_START, 0L) > 0L) return
        if (!isStudyModeEnabled(context)) return
        val subjId = getSelectedSubjectId(context) ?: return
        if (getSubjects(context).none { it.id == subjId }) return
        p.edit()
            .putLong(KEY_ACTIVE_START, System.currentTimeMillis())
            .putString(KEY_ACTIVE_SUBJ, subjId)
            .putString(KEY_ACTIVE_ID, UUID.randomUUID().toString())
            .remove(KEY_ACTIVE_BREAKS)
            .remove(KEY_ACTIVE_BREAK_START)
            .remove(KEY_ACTIVE_NOTE)
            .apply()
    }

    fun hasPendingActiveSession(context: Context): Boolean = prefs(context).getLong(KEY_ACTIVE_START, 0L) > 0L

    fun finalizeActiveSession(context: Context) {
        val p = prefs(context)
        val start = p.getLong(KEY_ACTIVE_START, 0L)
        val subjId = p.getString(KEY_ACTIVE_SUBJ, null)
        val sid = p.getString(KEY_ACTIVE_ID, null) ?: UUID.randomUUID().toString()
        val liveBreakStart = p.getLong(KEY_ACTIVE_BREAK_START, 0L)
        val savedBreaks = getActiveBreaksInternal(context).toMutableList()
        val activeNote = p.getString(KEY_ACTIVE_NOTE, "")?.trim() ?: ""

        p.edit()
            .remove(KEY_ACTIVE_START)
            .remove(KEY_ACTIVE_SUBJ)
            .remove(KEY_ACTIVE_ID)
            .remove(KEY_ACTIVE_BREAKS)
            .remove(KEY_ACTIVE_BREAK_START)
            .remove(KEY_ACTIVE_NOTE)
            .apply()

        if (start <= 0L || subjId.isNullOrBlank()) return

        val now = System.currentTimeMillis()
        val timerEnd = FocusStateManager.getEndTimeMillis(context)
        val end = if (FocusStateManager.getMode(context) == FocusMode.TIMER && timerEnd > start) {
            minOf(now, timerEnd)
        } else {
            now
        }
        if (end - start < 5000L) return

        if (liveBreakStart > 0L && end > liveBreakStart) {
            savedBreaks.add(BreakInterval(liveBreakStart, end, isLive = false))
        }
        val finalBreaks = savedBreaks.mapNotNull { br ->
            val ba = maxOf(br.startMillis, start)
            val bb = minOf(br.endMillis, end)
            if (bb > ba) BreakInterval(ba, bb, isLive = false) else null
        }.sortedBy { it.startMillis }

        val subj = getSubjects(context).firstOrNull { it.id == subjId } ?: return
        val list = getSessions(context).toMutableList()
        list.add(StudySession(sid, subj.id, subj.name, subj.colorHex, start, end, isLive = false, breaks = finalBreaks, note = activeNote))
        saveSessions(context, list)
    }

    fun getTodayStudyMillis(context: Context): Long {
        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        val dayStart = cal.timeInMillis
        val dayEnd = dayStart + 86_400_000L
        return getSessionsWithLive(context).sumOf { it.effectiveStudyMillisIn(dayStart, dayEnd) }
    }

    fun getTodayBreakMillis(context: Context): Long {
        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        val dayStart = cal.timeInMillis
        val dayEnd = dayStart + 86_400_000L
        return getSessionsWithLive(context).sumOf { it.breakMillisIn(dayStart, dayEnd) }
    }

    fun getTodaySubjectStudyMillis(context: Context, subjectId: String): Long {
        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        val dayStart = cal.timeInMillis
        val dayEnd = dayStart + 86_400_000L
        return getSessionsWithLive(context)
            .filter { it.subjectId == subjectId }
            .sumOf { it.effectiveStudyMillisIn(dayStart, dayEnd) }
    }

    fun getStudyMillisForDayKey(context: Context, dayKey: String): Long {
        return try {
            val d = SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(dayKey) ?: return 0L
            val cal = Calendar.getInstance().apply {
                time = d
                set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            }
            val dayStart = cal.timeInMillis
            val dayEnd = dayStart + 86_400_000L
            getSessions(context).sumOf { it.effectiveStudyMillisIn(dayStart, dayEnd) }
        } catch (_: Exception) { 0L }
    }

    internal fun hasAnyUserData(context: Context): Boolean {
        return isStudyModeEnabled(context) ||
            getSubjects(context).isNotEmpty() ||
            getSessions(context).isNotEmpty() ||
            getCustomColors(context).isNotEmpty() ||
            getActivePresetIds(context).isNotEmpty() ||
            getPresetOverridesJson(context).length() > 0
    }

    internal fun exportCloudJson(context: Context): JSONObject {
        val p = prefs(context)
        val subjArr = try { JSONArray(p.getString(KEY_SUBJECTS, "[]") ?: "[]") } catch (_: Exception) { JSONArray() }
        val sessArr = try { JSONArray(p.getString(KEY_SESSIONS, "[]") ?: "[]") } catch (_: Exception) { JSONArray() }
        val colArr = try { JSONArray(p.getString(KEY_CUSTOM_COLORS, "[]") ?: "[]") } catch (_: Exception) { JSONArray() }
        val preArr = try { JSONArray(p.getString(KEY_ACTIVE_PRESETS, "[]") ?: "[]") } catch (_: Exception) { JSONArray() }
        val ovrObj = getPresetOverridesJson(context)
        return JSONObject().apply {
            put("study_mode_enabled", isStudyModeEnabled(context))
            val sel = getSelectedSubjectId(context)
            if (sel != null) put("selected_subject_id", sel) else put("selected_subject_id", JSONObject.NULL)
            put("timeline_horizontal", isTimelineHorizontal(context))
            put("custom_colors", colArr)
            put("active_presets", preArr)
            put("preset_overrides", ovrObj)
            put("subjects", subjArr)
            put("sessions", sessArr)
            put("updated_at", System.currentTimeMillis() / 1000L)
        }
    }

    internal fun importCloudJsonSilent(context: Context, obj: JSONObject) {
        val p = prefs(context)
        val sel = obj.optString("selected_subject_id", "").trim().takeIf { it.isNotEmpty() && !obj.isNull("selected_subject_id") }
        p.edit()
            .putBoolean(KEY_MODE, obj.optBoolean("study_mode_enabled", false))
            .putString(KEY_SELECTED, sel)
            .putBoolean(KEY_TIMELINE_HORIZONTAL, obj.optBoolean("timeline_horizontal", false))
            .putString(KEY_CUSTOM_COLORS, (obj.optJSONArray("custom_colors") ?: JSONArray()).toString())
            .putString(KEY_ACTIVE_PRESETS, (obj.optJSONArray("active_presets") ?: JSONArray()).toString())
            .putString(KEY_PRESET_OVERRIDES, (obj.optJSONObject("preset_overrides") ?: JSONObject()).toString())
            .putString(KEY_SUBJECTS, (obj.optJSONArray("subjects") ?: JSONArray()).toString())
            .putString(KEY_SESSIONS, (obj.optJSONArray("sessions") ?: JSONArray()).toString())
            .apply()
    }

    internal fun clearUserDataSilent(context: Context) {
        prefs(context).edit()
            .putBoolean(KEY_MODE, false)
            .remove(KEY_SELECTED)
            .putString(KEY_SUBJECTS, "[]")
            .putString(KEY_SESSIONS, "[]")
            .putString(KEY_CUSTOM_COLORS, "[]")
            .putString(KEY_ACTIVE_PRESETS, "[]")
            .remove(KEY_PRESET_OVERRIDES)
            .remove(KEY_ACTIVE_START)
            .remove(KEY_ACTIVE_SUBJ)
            .remove(KEY_ACTIVE_ID)
            .remove(KEY_ACTIVE_BREAKS)
            .remove(KEY_ACTIVE_BREAK_START)
            .remove(KEY_ACTIVE_NOTE)
            .apply()
    }

    fun formatDuration(ms: Long, isFa: Boolean): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val h = totalSec / 3600L
        val m = (totalSec % 3600L) / 60L
        val s = totalSec % 60L
        return if (isFa) {
            when {
                h > 0 && m > 0 -> "${h}س ${m}د"
                h > 0 -> "${h} ساعت"
                m > 0 -> "${m} دقیقه"
                else -> "${s} ثانیه"
            }
        } else {
            when {
                h > 0 && m > 0 -> "${h}h ${m}m"
                h > 0 -> "${h}h"
                m > 0 -> "${m}m"
                else -> "${s}s"
            }
        }
    }
}
