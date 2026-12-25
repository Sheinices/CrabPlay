package org.crabplay

import androidx.annotation.StringRes
import org.crabplay.api.ApiException
import org.crabplay.api.ServerLimit

@StringRes
internal fun capacityMessage(limit: ServerLimit?): Int = when (limit) {
    ServerLimit.Memory -> R.string.server_cache_full
    ServerLimit.Readers -> R.string.server_readers_full
    ServerLimit.TorrentReaders -> R.string.torrent_readers_full
    ServerLimit.ActiveTorrents -> R.string.server_active_full
    ServerLimit.Metadata -> R.string.server_metadata_full
    null -> R.string.unavailable
}

@StringRes
internal fun ApiException.explanation(): Int = when (code) {
    400, 413 -> R.string.invalid_input
    401, 403 -> R.string.access_denied
    404 -> R.string.not_found
    503 -> capacityMessage(limit)
    else -> R.string.request_failed
}
