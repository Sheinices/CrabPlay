package org.crabplay.player

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.crabplay.api.CrabApi
import org.crabplay.api.isInfoHash
import java.io.IOException

data class PlaybackProgress(
    val positionMs: Long,
    val durationMs: Long,
    val completed: Boolean,
    val updatedAt: Long,
    val name: String = "",
) {
    val fraction: Float
        get() = when {
            completed -> 1f
            durationMs <= 0L -> 0f
            else -> (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)
        }
}

object PlaybackHistory {
    // Let the final request finish after the activity closes without retaining its context.
    private val syncScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun preferences(context: Context) =
        context.getSharedPreferences("playback", Context.MODE_PRIVATE)

    fun read(context: Context, key: String): PlaybackProgress? {
        val prefs = preferences(context)
        val timestamp = prefs.getLong("$key.updated", 0L)
        if (timestamp == 0L) return null

        return PlaybackProgress(
            positionMs = prefs.getLong("$key.position", 0L),
            durationMs = prefs.getLong("$key.duration", 0L),
            completed = prefs.getBoolean("$key.completed", false),
            updatedAt = timestamp,
            name = prefs.getString("$key.name", null).orEmpty(),
        )
    }

    /** Every saved position of one torrent, by file id. */
    fun forTorrent(context: Context, hash: String): Map<Int, PlaybackProgress> =
        all(context)[hash.lowercase()].orEmpty()

    /** Saved positions of all torrents, by lowercase hash and then file id. */
    fun all(context: Context): Map<String, Map<Int, PlaybackProgress>> {
        val values = preferences(context).all
        val result = HashMap<String, HashMap<Int, PlaybackProgress>>()
        for ((name, value) in values) {
            if (!name.endsWith(".updated")) continue
            val key = name.removeSuffix(".updated")
            val hash = key.substringBefore(':', "")
            val id = key.substringAfter(':', "").toIntOrNull() ?: continue
            val updated = value as? Long ?: continue
            if (hash.isEmpty() || updated == 0L) continue
            result.getOrPut(hash.lowercase()) { HashMap() }[id] = PlaybackProgress(
                positionMs = values["$key.position"] as? Long ?: 0L,
                durationMs = values["$key.duration"] as? Long ?: 0L,
                completed = values["$key.completed"] as? Boolean ?: false,
                updatedAt = updated,
                name = values["$key.name"] as? String ?: "",
            )
        }
        return result
    }

    fun clear(context: Context, hash: String) {
        val prefs = preferences(context)
        val prefix = "$hash:"
        prefs.edit {
            for (key in prefs.all.keys) {
                if (key.startsWith(prefix, ignoreCase = true)) {
                    remove(key)
                }
            }
        }
    }

    internal fun sync(client: CrabApi, key: String, progress: PlaybackProgress) {
        val hash = key.substringBefore(':')
        val id = key.substringAfter(':', "").toIntOrNull() ?: return
        if (!isInfoHash(hash) || id <= 0) return

        val seconds = if (progress.completed) 0.0 else progress.positionMs / 1000.0
        syncScope.launch {
            try {
                withTimeoutOrNull(5_000) {
                    client.setPosition(hash, id, seconds)
                }
            } catch (_: IOException) {
                // The device still has its local checkpoint if the server is unavailable.
            }
        }
    }

    internal fun save(
        context: Context,
        key: String,
        positionMs: Long,
        durationMs: Long,
        completed: Boolean,
        name: String = "",
    ) {
        preferences(context).edit {
            if (name.isNotBlank()) putString("$key.name", name)
            putLong("$key.position", positionMs.coerceAtLeast(0L))
            putLong("$key.duration", durationMs.coerceAtLeast(0L))
            putBoolean("$key.completed", completed)
            putLong("$key.updated", System.currentTimeMillis())
        }
    }
}
