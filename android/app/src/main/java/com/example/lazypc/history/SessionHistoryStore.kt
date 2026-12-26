package com.example.lazypc.history

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class SessionHistoryEntry(
    val id: Long,
    val computerName: String,
    val startedAtMillis: Long,
    val endedAtMillis: Long
)

class SessionHistoryStore(context: Context) {
    private val preferences = context.getSharedPreferences(
        "lazypc_session_history",
        Context.MODE_PRIVATE
    )

    @Synchronized
    fun list(): List<SessionHistoryEntry> {
        val raw = preferences.getString(KEY_ENTRIES, null) ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val name = item.optString("computerName").trim()
                    val startedAt = item.optLong("startedAtMillis", 0L)
                    val endedAt = item.optLong("endedAtMillis", 0L)
                    if (name.isNotEmpty() && startedAt > 0L && endedAt >= startedAt) {
                        add(
                            SessionHistoryEntry(
                                id = item.optLong("id", startedAt),
                                computerName = name,
                                startedAtMillis = startedAt,
                                endedAtMillis = endedAt
                            )
                        )
                    }
                }
            }.sortedByDescending { it.startedAtMillis }
        } catch (_: Exception) {
            emptyList()
        }
    }

    @Synchronized
    fun add(entry: SessionHistoryEntry) {
        val entries = (list().filterNot { it.id == entry.id } + entry)
            .sortedByDescending { it.startedAtMillis }
            .take(MAX_ENTRIES)

        val array = JSONArray()
        entries.forEach { item ->
            array.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("computerName", item.computerName)
                    put("startedAtMillis", item.startedAtMillis)
                    put("endedAtMillis", item.endedAtMillis)
                }
            )
        }
        preferences.edit().putString(KEY_ENTRIES, array.toString()).apply()
    }

    companion object {
        private const val KEY_ENTRIES = "entries"
        private const val MAX_ENTRIES = 500
    }
}
