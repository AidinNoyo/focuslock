package com.example.focuslock

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale
import java.util.UUID

data class StudySubject(
    val id: String,
    val name: String,
    val colorHex: String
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
    val breaks: List<BreakInterval> = emptyList()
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
    private const val KEY_ACTIVE_START = "active_study_start_ms"
    private const val KEY_ACTIVE_SUBJ = "active_study_subj_id"
    private const val KEY_ACTIVE_ID = "active_study_session_id"
    private const val KEY_ACTIVE_BREAKS = "active_study_breaks_json"
    private const val KEY_ACTIVE_BREAK_START = "active_study_break_start_ms"

    val COLOR_PALETTE = listOf(
        "#10B981", "#06B6D4", "#3B82F6", "#8B5CF6",
        "#EC4899", "#F59E0B", "#EF4444", "#84CC16"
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
    }

    fun getSelectedSubjectId(context: Context): String? = prefs(context).getString(KEY_SELECTED, null)

    fun setSelectedSubjectId(context: Context, id: String?) {
        prefs(context).edit().putString(KEY_SELECTED, id).apply()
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
    }

    fun removeCustomColor(context: Context, hex: String) {
        val norm = hex.trim().uppercase(Locale.US)
        val list = getCustomColors(context).filterNot { it.equals(norm, ignoreCase = true) }
        val arr = JSONArray()
        list.forEach { arr.put(it) }
        prefs(context).edit().putString(KEY_CUSTOM_COLORS, arr.toString()).apply()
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
                    breaks = parseBreaks(o.optJSONArray("breaks"))
                )
            }.sortedBy { it.startMillis }
        } catch (_: Exception) { emptyList() }
    }

    fun saveSessions(context: Context, list: List<StudySession>) {
        val arr = JSONArray()
        list.filter { !it.isLive }.forEach { s ->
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
            })
        }
        prefs(context).edit().putString(KEY_SESSIONS, arr.toString()).apply()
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
        val now = System.currentTimeMillis()

        val allBreaks = getActiveBreaksInternal(context).toMutableList()
        val liveBreakStart = p.getLong(KEY_ACTIVE_BREAK_START, 0L)
        if (liveBreakStart > 0L && now > liveBreakStart) {
            allBreaks.add(BreakInterval(maxOf(start, liveBreakStart), now, isLive = true))
        }
        return StudySession(id, subj.id, subj.name, subj.colorHex, start, now, isLive = true, breaks = allBreaks)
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

        p.edit()
            .remove(KEY_ACTIVE_START)
            .remove(KEY_ACTIVE_SUBJ)
            .remove(KEY_ACTIVE_ID)
            .remove(KEY_ACTIVE_BREAKS)
            .remove(KEY_ACTIVE_BREAK_START)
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
        list.add(StudySession(sid, subj.id, subj.name, subj.colorHex, start, end, isLive = false, breaks = finalBreaks))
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
