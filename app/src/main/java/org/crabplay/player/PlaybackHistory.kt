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
    val updatedAt: Long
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
            updatedAt = timestamp
        )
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
        completed: Boolean
    ) {
        preferences(context).edit {
            putLong("$key.position", positionMs.coerceAtLeast(0L))
            putLong("$key.duration", durationMs.coerceAtLeast(0L))
            putBoolean("$key.completed", completed)
            putLong("$key.updated", System.currentTimeMillis())
        }
    }
}
