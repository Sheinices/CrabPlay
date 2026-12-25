package org.crabplay.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import org.crabplay.api.MIB
import org.crabplay.api.ServerNumber
import org.crabplay.api.ServerSettings

internal class NumberField(val type: ServerNumber, value: Number?) {
    val present = value != null
    private val initial = when {
        value == null -> ""
        type != ServerNumber.Cache -> value.toString()
        value.toLong() % MIB == 0L -> (value.toLong() / MIB).toString()
        else -> (value.toDouble() / MIB).toString()
    }

    var text by mutableStateOf(initial)
    val edited get() = text != initial
    val parsed get() = if (present) type.parse(text) else null
    val invalid get() = present && parsed == null

    fun reset() {
        text = initial
    }
}

/** The form and the navigation prompt must validate exactly the same draft. */
internal class ServerForm(val settings: ServerSettings) {
    var options by mutableStateOf(settings)
    val cache = NumberField(ServerNumber.Cache, settings.cacheSize)
    val preload = NumberField(ServerNumber.Preload, settings.preloadCache)
    val ahead = NumberField(ServerNumber.ReadAhead, settings.readAhead)
    val peers = NumberField(ServerNumber.Connections, settings.connectionsLimit)
    val timeout = NumberField(ServerNumber.Timeout, settings.disconnectTimeout)
    val down = NumberField(ServerNumber.Rate, settings.downloadRateLimit)
    val up = NumberField(ServerNumber.Rate, settings.uploadRateLimit)
    val port = NumberField(ServerNumber.Port, settings.peersListenPort)
    private val numbers = listOf(cache, preload, ahead, peers, timeout, down, up, port)

    val sharing get() = options.disableUpload == false
    val smartStartChanged get() = settings.smartStart != options.smartStart
    val cacheError get() = cache.invalid || ahead.invalid
    val rateError get() = peers.invalid || timeout.invalid || down.invalid || (sharing && up.invalid)
    val networkError get() = options.invalidTransport || (settings.editablePeerPort && port.invalid)
    val valid get() = !preload.invalid && !cacheError && !rateError && !networkError

    val changed: Boolean
        get() = when {
            !settings.canEditSettings -> false
            valid -> draft != settings
            else -> options != settings || numbers.any { it.edited }
        }

    // Recover server capabilities from the live response after Android restores form state.
    val draft: ServerSettings
        get() = options.copy(
            cacheSize = cache.parsed ?: settings.cacheSize,
            preloadCache = preload.parsed?.toInt(),
            readAhead = ahead.parsed?.toInt(),
            connectionsLimit = peers.parsed?.toInt() ?: settings.connectionsLimit,
            disconnectTimeout = timeout.parsed?.toInt(),
            downloadRateLimit = down.parsed,
            uploadRateLimit = if (sharing) up.parsed else settings.uploadRateLimit,
            peersListenPort = if (settings.editablePeerPort) port.parsed?.toInt() else settings.peersListenPort,
            hasTorznabSources = settings.hasTorznabSources,
            readOnly = settings.readOnly,
            role = settings.role,
            offline = settings.offline,
            memoryMiB = settings.memoryMiB,
            fixedPeerPort = settings.fixedPeerPort,
            tcpOnly = settings.tcpOnly,
        )

    var pendingExit by mutableStateOf<(() -> Unit)?>(null)
        private set

    fun leave(action: () -> Unit) {
        if (changed) {
            pendingExit = action
        } else {
            action()
        }
    }

    fun dismissPrompt() {
        pendingExit = null
    }

    fun discardAndLeave() {
        val action = pendingExit ?: return
        pendingExit = null
        options = settings
        numbers.forEach { it.reset() }
        action()
    }

    companion object {
        fun saver(settings: ServerSettings) = listSaver<ServerForm, Any>(
            save = { form ->
                if (form.changed) {
                    listOf(form.options) + form.numbers.map { it.text }
                } else {
                    emptyList()
                }
            },
            restore = { saved ->
                ServerForm(settings).apply {
                    options = saved.first() as ServerSettings
                    numbers.forEachIndexed { index, field ->
                        field.text = saved[index + 1] as String
                    }
                }
            },
        )
    }
}

@Composable
internal fun rememberServerForm(settings: ServerSettings): ServerForm {
    val saver = remember(settings) { ServerForm.saver(settings) }
    return rememberSaveable(settings, saver = saver) { ServerForm(settings) }
}
