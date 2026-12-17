package org.crabplay.diagnostics

import android.content.Context
import androidx.core.content.edit
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser

internal class DiagnosticHistory(context: Context) {
    private val prefs = context.getSharedPreferences("diagnostics", Context.MODE_PRIVATE)

    var showOverlay: Boolean
        get() = prefs.getBoolean("overlay", false)
        set(value) {
            prefs.edit { putBoolean("overlay", value) }
        }

    fun recent(): List<Session> = decode(prefs.getString("sessions", null))

    fun record(session: Session) {
        val records = encode(listOf(session) + recent())
        prefs.edit { putString("sessions", records) }
    }

    fun clear() {
        prefs.edit { remove("sessions") }
    }

    companion object {
        const val LIMIT = 10

        // Save only the file identity and measurements, never a stream or server URL.
        fun encode(sessions: List<Session>): String {
            val result = JsonArray()
            for (record in sessions.take(LIMIT)) {
                result.add(JsonObject().apply {
                    addProperty("key", record.key)
                    addProperty("name", record.name)
                    addProperty("start", record.startedAt)
                    addProperty("durationNs", record.load.durationNs)
                    addProperty("cpuMs", record.load.cpuMs)
                    addProperty("bytes", record.load.bytes)
                    addProperty("peakPssKiB", record.peakPssKiB)
                })
            }
            return result.toString()
        }

        fun decode(json: String?): List<Session> {
            if (json == null) return emptyList()
            return try {
                JsonParser.parseString(json).asJsonArray.take(LIMIT).map { item ->
                    val record = item.asJsonObject
                    Session(
                        key = record["key"].asString,
                        name = record["name"].asString,
                        startedAt = record["start"].asLong,
                        load = Load(
                            durationNs = record["durationNs"].asLong,
                            cpuMs = record["cpuMs"].asLong,
                            bytes = record["bytes"].asLong,
                        ),
                        peakPssKiB = record["peakPssKiB"].asLong,
                    )
                }
            } catch (_: RuntimeException) {
                // Incompatible diagnostics must not block playback.
                emptyList()
            }
        }
    }
}
