package com.mcnaveen.watchrelay.data

import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/** Keeps a small, persistent ring buffer of recent delivery attempts. */
class LogRepository(private val prefs: SharedPreferences) {

    private val _entries = MutableStateFlow(load())
    val entries: StateFlow<List<LogEntry>> = _entries.asStateFlow()

    @Synchronized
    fun add(entry: LogEntry) {
        val updated = (listOf(entry) + _entries.value).take(MAX_ENTRIES)
        _entries.value = updated
        persist(updated)
    }

    @Synchronized
    fun clear() {
        _entries.value = emptyList()
        prefs.edit().remove(KEY_ENTRIES).apply()
    }

    private fun load(): List<LogEntry> {
        val raw = prefs.getString(KEY_ENTRIES, null) ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val o = array.getJSONObject(i)
                    add(
                        LogEntry(
                            id = o.optLong("id"),
                            timestamp = o.optLong("timestamp"),
                            title = o.optString("title"),
                            message = o.optString("message"),
                            appLabel = o.optString("appLabel").ifBlank { null },
                            ok = o.optBoolean("ok"),
                            detail = o.optString("detail"),
                        ),
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun persist(entries: List<LogEntry>) {
        val array = JSONArray()
        entries.forEach { e ->
            array.put(
                JSONObject()
                    .put("id", e.id)
                    .put("timestamp", e.timestamp)
                    .put("title", e.title)
                    .put("message", e.message)
                    .put("appLabel", e.appLabel ?: "")
                    .put("ok", e.ok)
                    .put("detail", e.detail),
            )
        }
        prefs.edit().putString(KEY_ENTRIES, array.toString()).apply()
    }

    companion object {
        private const val KEY_ENTRIES = "delivery_log"
        const val MAX_ENTRIES = 40
    }
}
