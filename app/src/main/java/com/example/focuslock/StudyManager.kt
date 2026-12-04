package com.example.focuslock

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.UUID

data class StudySubject(
    val id: String,
    val name: String,
    val colorHex: String
)

data class StudySession(
    val id: String,
    val subjectId: String,
    val subjectName: String,
    val colorHex: String,
    val startMillis: Long,
    val endMillis: Long,
    val isLive: Boolean = false
) {
    val durationMillis: Long get() = (endMillis - startMillis).coerceAtLeast(0L)
}

object StudyManager {
    private const val PREF = "focuslock_study_prefs"
    private const val KEY_MODE = "study_mode_enabled"
    private const val KEY_SELECTED = "selected_subject_id"
    private const val KEY_SUBJECTS = "subjects_json"
    private const val KEY_SESSIONS = "sessions_json"
    private const val KEY_ACTIVE_START = "active_study_start_ms"
    private const val KEY_ACTIVE_SUBJ = "active_study_subj_id"
    private const val KEY_ACTIVE_ID = "active_study_session_id"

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
    }

    fun getSelectedSubjectId(context: Context): String? = prefs(context).getString(KEY_SELECTED, null)

    fun setSelectedSubjectId(context: Context, id: String?) {
        prefs(context).edit().putString(KEY_SELECTED, id).apply()
    }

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

    fun getSessions(context: Context): List<StudySession> {
        val raw = prefs(context).getString(KEY_SESSIONS, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                StudySession(
                    o.getString("id"),
                    o.getString("subjectId"),
                    o.getString("subjectName"),
                    o.optString("color", "#10B981"),
                    o.getLong("start"),
                    o.getLong("end"),
                    isLive = false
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
            })
        }
        prefs(context).edit().putString(KEY_SESSIONS, arr.toString()).apply()
    }

    fun deleteSession(context: Context, sessionId: String) {
        saveSessions(context, getSessions(context).filterNot { it.id == sessionId })
    }

    /** Active in-progress study block (end = now). Null if none. */
    fun getLiveSession(context: Context): StudySession? {
        val p = prefs(context)
        val start = p.getLong(KEY_ACTIVE_START, 0L)
        if (start <= 0L) return null
        // Only count as live while focus timer is running
        if (!isFocusRunning(context)) return null
        val subjId = p.getString(KEY_ACTIVE_SUBJ, null) ?: return null
        val subj = getSubjects(context).firstOrNull { it.id == subjId } ?: return null
        val id = p.getString(KEY_ACTIVE_ID, null) ?: "live"
        return StudySession(id, subj.id, subj.name, subj.colorHex, start, System.currentTimeMillis(), isLive = true)
    }

    /** Completed sessions + current live session (for charts/timeline). */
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
            .apply()
    }

    fun hasPendingActiveSession(context: Context): Boolean = prefs(context).getLong(KEY_ACTIVE_START, 0L) > 0L

    fun finalizeActiveSession(context: Context) {
        val p = prefs(context)
        val start = p.getLong(KEY_ACTIVE_START, 0L)
        val subjId = p.getString(KEY_ACTIVE_SUBJ, null)
        val sid = p.getString(KEY_ACTIVE_ID, null) ?: UUID.randomUUID().toString()
        if (start <= 0L) return
        p.edit().remove(KEY_ACTIVE_START).remove(KEY_ACTIVE_SUBJ).remove(KEY_ACTIVE_ID).apply()
        if (subjId.isNullOrBlank()) return
        val end = System.currentTimeMillis()
        if (end - start < 5000L) return
        val subj = getSubjects(context).firstOrNull { it.id == subjId } ?: return
        val list = getSessions(context).toMutableList()
        list.add(StudySession(sid, subj.id, subj.name, subj.colorHex, start, end, isLive = false))
        saveSessions(context, list)
    }

    fun getTodayStudyMillis(context: Context): Long {
        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        val dayStart = cal.timeInMillis
        val dayEnd = dayStart + 86_400_000L
        // Include live session so counter ticks while timer runs
        return getSessionsWithLive(context).sumOf { s ->
            val a = maxOf(s.startMillis, dayStart)
            val b = minOf(s.endMillis, dayEnd)
            (b - a).coerceAtLeast(0L)
        }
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
