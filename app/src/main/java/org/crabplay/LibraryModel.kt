package org.crabplay

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.crabplay.api.ApiException
import org.crabplay.api.CrabApi
import org.crabplay.api.ServerLogin
import org.crabplay.api.ServerSettings
import org.crabplay.api.SettingsNotConfirmed
import org.crabplay.api.Torrent
import org.crabplay.server.Accounts
import org.crabplay.server.CrabService
import org.crabplay.server.LanState
import org.crabplay.server.ServerState
import org.crabplay.server.localPorts
import org.crabplay.ui.FocusAccent
import org.crabplay.updates.ModuleKind
import org.crabplay.updates.UpdateStore
import org.crabplay.updates.installedModule
import java.io.IOException

enum class Page { Library, Add, Files, Categories, Server, Preferences, Updates, Diagnostics, Edit }

data class ImportDraft(
    val link: String = "",
    val uri: Uri? = null,
    val title: String = "",
    val category: String = "",
    val poster: String = "",
)

class LibraryModel(application: Application) : AndroidViewModel(application) {
    private val prefs = application.getSharedPreferences("preferences", Context.MODE_PRIVATE)
    private val updatePrefs = application.getSharedPreferences("updates", Context.MODE_PRIVATE)
    private val updateStore = UpdateStore(application)
    private val updateListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        viewModelScope.launch { refreshUpdates() }
    }
    private var operation: Job? = null
    private var connection: Job? = null

    var page by mutableStateOf(Page.Library)
        private set
    var draft by mutableStateOf(ImportDraft())
    var remote by mutableStateOf(prefs.getString("remote", "").orEmpty())
        private set
    var lastRemote by mutableStateOf(prefs.getString("lastRemote", remote).orEmpty())
        private set
    var api by mutableStateOf<CrabApi?>(null)
        private set
    var version by mutableStateOf("")
        private set
    var connecting by mutableStateOf(true)
        private set
    var connectionError by mutableIntStateOf(0)
        private set
    var busy by mutableStateOf(false)
        private set
    var message by mutableIntStateOf(0)
    var torrents by mutableStateOf(emptyList<Torrent>())
        private set
    var selected by mutableStateOf<Torrent?>(null)
        private set
    /** Hash of a just added torrent that should start playing once its files are known. */
    var autoPlay by mutableStateOf<String?>(null)
    var settings by mutableStateOf<ServerSettings?>(null)
        private set
    var refreshId by mutableIntStateOf(0)
        private set
    var category by mutableStateOf<String?>(null)
    var query by mutableStateOf("")
    var alphabetical by mutableStateOf(prefs.getBoolean("alphabetical", false))
        private set
    private val accounts = Accounts(application)
    internal var serverModule by mutableStateOf(application.installedModule(ModuleKind.SERVER))
        private set
    internal var probeModule by mutableStateOf(application.installedModule(ModuleKind.PROBE))
        private set
    internal var moduleRequest by mutableStateOf<ModuleKind?>(null)
    val localInstalled get() = serverModule != null
    var localAuth by mutableStateOf(accounts.saved(local = true))
        private set
    var remoteAuth by mutableStateOf(accounts.saved(local = false))
        private set
    var webDav by mutableStateOf(prefs.getBoolean("webdav", false))
        private set
    var prisma by mutableStateOf(prefs.getBoolean("prisma", true))
        private set
    var shareLan by mutableStateOf(prefs.getBoolean("shareLan", true))
        private set
    var bonjour by mutableStateOf(prefs.getBoolean("bonjour", false))
        private set
    internal var lanState by mutableStateOf(CrabService.lanState.value)
        private set
    val lanUrl: String?
        get() = if (remote.isEmpty() && api != null && shareLan) {
            (lanState as? LanState.Listening)?.url
        } else {
            null
        }
    var preferredPort by mutableIntStateOf(prefs.getInt("preferredPort", 0))
        private set
    var ffprobe by mutableStateOf(probeModule != null && prefs.getBoolean("ffprobe", true))
        private set
    var startOnOpen by mutableStateOf(prefs.getBoolean("startOnOpen", true))
        private set
    var startOnBoot by mutableStateOf(prefs.getBoolean("startOnBoot", false))
        private set
    var recoverServer by mutableStateOf(prefs.getBoolean(CrabService.RECOVER_SERVER, false))
        private set
    var theme by mutableStateOf(prefs.getString("theme", "dark") ?: "dark")
        private set
    var focusColor by mutableStateOf(prefs.getString("focusColor", FocusAccent.White.id) ?: FocusAccent.White.id)
        private set
    var showCovers by mutableStateOf(prefs.getBoolean("covers", true))
        private set
    var appUpdate by mutableStateOf<String?>(null)
        private set
    var serverUpdate by mutableStateOf<String?>(null)
        private set
    var playerChoice by mutableStateOf(
        savedPlayer()
    )
        private set

    init {
        updatePrefs.registerOnSharedPreferenceChangeListener(updateListener)
        refreshUpdates()
        if (localInstalled) {
            prefs.edit {
                putBoolean("installed", true)
                putBoolean("ffprobe", ffprobe)
                putBoolean("offeredServer", true)
            }
        }
        viewModelScope.launch {
            CrabService.lanState.collect { lanState = it }
        }
        viewModelScope.launch {
            CrabService.state.collect { status ->
                if (remote.isNotEmpty()) return@collect
                when (status) {
                    ServerState.Starting -> connecting = true
                    ServerState.Stopped -> disconnect(
                        if (localInstalled) R.string.stopped else R.string.server_removed
                    )
                    ServerState.Failed -> disconnect(R.string.start_failed)
                    is ServerState.Running -> connect(status.address, local = true)
                }
            }
        }
        if (remote.isNotEmpty()) {
            connect(remote, local = false)
        } else if (localInstalled && startOnOpen && CrabService.state.value !is ServerState.Running) {
            CrabService.start(application)
        }
    }

    private fun disconnect(reason: Int) {
        connection?.cancel()
        operation?.cancel()
        api = null
        connecting = false
        version = ""
        connectionError = reason
        settings = null
        torrents = emptyList()
        selected = null
        autoPlay = null
        if (page == Page.Files || page == Page.Edit) {
            page = Page.Library
        }
        refreshUpdates()
    }

    fun useLocal() {
        if (!localInstalled) {
            installServer()
            return
        }
        if (remote.isNotEmpty()) {
            disconnect(0)
            remote = ""
            prefs.edit {
                putString("lastRemote", lastRemote)
                remove("remote")
            }
            clearFilters()
        }
        CrabService.start(getApplication())
    }

    fun stopLocal() {
        CrabService.stop(getApplication())
    }

    fun reconnect() {
        if (remote.isEmpty()) {
            useLocal()
        } else {
            connect(remote, local = false)
        }
    }

    fun useRemote(address: String, login: ServerLogin?, reuse: Boolean) {
        val url = address.trim()
        connect(if ("://" in url) url else "http://$url", local = false, login, reuse)
    }

    private fun connect(
        address: String,
        local: Boolean,
        supplied: ServerLogin? = null,
        reuse: Boolean = true,
    ) {
        connection?.cancel()
        connecting = true
        connectionError = 0
        message = 0
        connection = viewModelScope.launch {
            try {
                val normalized = CrabApi.normalizeAddress(address)
                val login = withContext(Dispatchers.IO) {
                    when {
                        local -> accounts.load(Accounts.LOCAL)
                        reuse && normalized == lastRemote -> accounts.load(normalized)
                        else -> supplied
                    }
                }
                val client = CrabApi(normalized, login)
                val response = client.echo()
                val items = client.list()
                if (!local && !reuse) {
                    withContext(Dispatchers.IO) {
                        accounts.save(normalized, login)
                    }
                    remoteAuth = login != null
                }
                if (!local && remote != client.baseUrl) {
                    remote = client.baseUrl
                    lastRemote = remote
                    prefs.edit {
                        putString("lastRemote", remote)
                        putString("remote", remote)
                    }
                    stopLocal()
                    clearFilters()
                    selected = null
                }
                settings = null
                version = response
                torrents = items
                api = client
                connecting = false
                refreshUpdates()
                try {
                    settings = client.settings()
                } catch (_: IOException) {
                    message = R.string.settings_failed
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                val reason = when (error) {
                    is IllegalArgumentException -> R.string.invalid_address
                    is ApiException -> error.explanation()
                    else -> R.string.connection_failed
                }
                if (api == null) {
                    connectionError = reason
                } else {
                    message = reason
                }
            } finally {
                connecting = false
            }
        }
    }

    suspend fun playbackSettings(client: CrabApi): ServerSettings? {
        // A cached torrent can finish preloading before the initial settings response arrives.
        if (settings == null) withTimeoutOrNull(5_000) { connection?.join() }
        return settings.takeIf { client === api }
    }

    fun navigate(destination: Page) {
        if (busy) return
        if (destination == Page.Add && page != Page.Add) {
            draft = ImportDraft()
        }
        if (destination == Page.Library) {
            selected = null
        }
        message = 0
        page = destination
    }

    fun beginImport(value: ImportDraft) {
        if (busy) return
        navigate(Page.Add)
        draft = value
    }

    fun select(torrent: Torrent) {
        selected = torrent
        page = Page.Files
    }

    fun clearFilters() {
        query = ""
        category = null
    }

    fun toggleOrder() {
        alphabetical = !alphabetical
        prefs.edit { putBoolean("alphabetical", alphabetical) }
    }

    private fun savedPlayer(): String {
        val fallback = if (prefs.getBoolean("external", false)) "external" else "ask"
        return prefs.getString("player", null) ?: fallback
    }

    fun refreshPlayerChoice() {
        playerChoice = savedPlayer()
    }

    fun choosePlayer(value: String) {
        playerChoice = value
        prefs.edit {
            remove("external")
            putString("player", value)
        }
    }

    fun chooseTheme(value: String) {
        theme = value
        prefs.edit { putString("theme", value) }
    }

    fun chooseFocusColor(value: String) {
        focusColor = FocusAccent.fromId(value).id
        prefs.edit { putString("focusColor", focusColor) }
    }

    fun setCovers(value: Boolean) {
        showCovers = value
        prefs.edit { putBoolean("covers", value) }
    }

    fun autoStart(value: Boolean) {
        startOnOpen = value
        prefs.edit { putBoolean("startOnOpen", value) }
    }

    fun bootStart(value: Boolean) {
        startOnBoot = value
        prefs.edit { putBoolean("startOnBoot", value) }
    }

    fun changeRecovery(enabled: Boolean) {
        if (!localInstalled || remote.isNotEmpty() || connecting) return
        recoverServer = enabled
        prefs.edit { putBoolean(CrabService.RECOVER_SERVER, enabled) }
        if (!CrabService.refreshRecovery(getApplication())) {
            message = R.string.system_recovery_next_start
        }
    }

    private fun localOperation(block: suspend () -> Unit) {
        if (busy || connecting) return
        busy = true
        message = 0
        viewModelScope.launch {
            try {
                block()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                message = R.string.operation_failed
            } catch (_: LinkageError) {
                message = R.string.start_failed
            } finally {
                busy = false
            }
        }
    }

    fun shareOnNetwork(enabled: Boolean) {
        shareLan = enabled
        prefs.edit { putBoolean("shareLan", enabled) }
        CrabService.shareLan(enabled)
    }

    fun setDiscoverable(enabled: Boolean) {
        bonjour = enabled
        prefs.edit { putBoolean("bonjour", enabled) }
        CrabService.advertise(enabled)
    }

    fun configureLocal(
        dav: Boolean,
        allowPrisma: Boolean,
        port: Int,
        login: ServerLogin?,
        reuse: Boolean,
    ) = localOperation {
        require(port == 0 || port in localPorts)
        if (!reuse) {
            withContext(Dispatchers.IO) { accounts.save(Accounts.LOCAL, login) }
            localAuth = login != null
        }
        webDav = dav
        prisma = allowPrisma
        preferredPort = port
        prefs.edit {
            putBoolean("webdav", dav)
            putBoolean("prisma", allowPrisma)
            putInt("preferredPort", port)
        }
        restartRunningServer()
    }

    fun enableProbe(enable: Boolean) = localOperation {
        if (enable && probeModule == null) {
            moduleRequest = ModuleKind.PROBE
            return@localOperation
        }
        ffprobe = enable
        prefs.edit { putBoolean("ffprobe", enable) }
        restartRunningServer()
    }

    private fun restartRunningServer() {
        if (remote.isEmpty() && CrabService.state.value is ServerState.Running) {
            disconnect(0)
            CrabService.start(getApplication(), restart = true)
        } else {
            message = R.string.settings_saved
        }
    }

    fun offerLocalServer() {
        if (localInstalled || remote.isNotEmpty() || !startOnOpen ||
            !prefs.getBoolean("installed", true) || prefs.getBoolean("offeredServer", false)
        ) {
            return
        }
        prefs.edit { putBoolean("offeredServer", true) }
        installServer()
    }

    fun installServer() {
        moduleRequest = ModuleKind.SERVER
    }

    fun refreshModules() {
        val app = getApplication<Application>()
        val server = app.installedModule(ModuleKind.SERVER)
        val probe = app.installedModule(ModuleKind.PROBE)
        if (server == serverModule && probe == probeModule) {
            refreshUpdates()
            return
        }

        val newServer = server != serverModule
        val newProbe = probe != null && probeModule == null
        serverModule = server
        probeModule = probe
        ffprobe = probe != null && (newProbe || prefs.getBoolean("ffprobe", true))
        prefs.edit {
            putBoolean("ffprobe", ffprobe)
            if (server != null) putBoolean("installed", true)
        }
        if (server == null) {
            CrabService.stop(app)
            if (remote.isEmpty()) disconnect(R.string.server_removed)
        } else if (remote.isEmpty() && (newServer || CrabService.state.value is ServerState.Running)) {
            disconnect(0)
            CrabService.start(app, restart = true)
        }
        refreshUpdates()
    }

    fun refreshUpdates() {
        val catalog = updateStore.catalog
        val clientRelease = catalog.releases[ModuleKind.CLIENT]
        appUpdate = clientRelease
            ?.takeIf { it.versionCode > BuildConfig.VERSION_CODE }
            ?.versionName
        val serverRelease = catalog.releases[ModuleKind.SERVER]
        val localServer = serverModule
        serverUpdate = when {
            serverRelease == null -> null
            remote.isEmpty() && localServer != null ->
                serverRelease.versionName.takeIf { serverRelease.versionCode > localServer.versionCode }
            remote.isNotEmpty() && version.isNotBlank() ->
                serverRelease.versionName.takeIf { isNewerVersion(version, serverRelease.versionName) }
            else -> null
        }
    }

    override fun onCleared() {
        updatePrefs.unregisterOnSharedPreferenceChangeListener(updateListener)
        super.onCleared()
    }

    fun removeServer() = localOperation {
        CrabService.remove(getApplication())
        prefs.edit {
            putBoolean("installed", false)
            remove("lastPort")
            remove("preferredPort")
            remove("prisma")
            remove("shareLan")
            remove("bonjour")
            remove("webdav")
            remove("ffprobe")
            remove("startOnBoot")
            remove(CrabService.RECOVER_SERVER)
        }
        serverModule = null
        preferredPort = 0
        prisma = true
        shareLan = true
        bonjour = false
        webDav = false
        ffprobe = false
        startOnBoot = false
        recoverServer = false
        localAuth = false
        if (remote.isEmpty()) disconnect(R.string.server_removed)
    }

    fun refresh() {
        refreshId++
    }

    // Runs only while the UI is visible. A library refresh never activates dormant torrents.
    suspend fun observe(client: CrabApi, screen: Page, hash: String?) {
        var immediate = true
        while (kotlin.coroutines.coroutineContext.isActive) {
            if (!immediate) delay(if (screen == Page.Files) 2_000 else 8_000)
            immediate = false
            if (busy || connecting) continue
            try {
                if (screen == Page.Files && hash != null) {
                    val item = client.get(hash)
                    if (page == screen && selected?.hash == hash && !busy) {
                        selected = item
                    }
                } else {
                    val items = client.list()
                    if (api == client && !busy) {
                        torrents = items
                    }
                }
                connectionError = 0
            } catch (error: IOException) {
                connectionError = if (error is ApiException) error.explanation() else R.string.connection_failed
                if (error is ApiException && error.code == 404 && screen == Page.Files) {
                    navigate(Page.Library)
                    refresh()
                    return
                }
            }
        }
    }

    private fun perform(
        onSuccess: () -> Unit = {},
        action: suspend CrabApi.() -> Unit,
    ) {
        val client = api ?: return
        if (busy || connecting) return
        busy = true
        message = 0
        operation = viewModelScope.launch {
            try {
                client.action()
                refresh()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                message = when (error) {
                    is ApiException -> error.explanation()
                    is SettingsNotConfirmed -> R.string.options_not_confirmed
                    is IllegalArgumentException -> R.string.invalid_input
                    is SecurityException -> R.string.file_error
                    is IOException -> R.string.request_failed
                    else -> R.string.operation_failed
                }
                return@launch
            } finally {
                busy = false
            }
            if (api === client) onSuccess()
        }
    }

    fun submit(value: ImportDraft, watch: Boolean = false) = perform {
        val title = value.title.trim()
        val category = value.category.trim()
        val poster = value.poster.trim()
        if (page == Page.Edit) {
            val item = selected ?: return@perform
            edit(item.hash, title, category, poster)
            selected = item.copy(title = title, category = category, poster = poster)
            page = Page.Files
            return@perform
        }
        val result = if (value.uri == null) {
            add(value.link, title, category, poster)
        } else {
            withContext(Dispatchers.IO) {
                val input = getApplication<Application>().contentResolver.openInputStream(value.uri)
                    ?: throw IOException()
                input.use { upload(it, title, category, poster) }
            }
        }
        clearFilters()
        torrents = listOf(result) + torrents.filterNot { it.hash == result.hash }
        draft = ImportDraft()
        select(result)
        if (watch) autoPlay = result.hash
    }

    fun closeTorrent(item: Torrent, removeFromLibrary: Boolean) = perform {
        if (removeFromLibrary) {
            remove(item.hash)
            torrents = torrents.filterNot { it.hash == item.hash }
        } else {
            drop(item.hash)
        }
        selected = null
        page = Page.Library
    }

    fun refreshSettings() = perform {
        this@LibraryModel.settings = settings()
        message = R.string.options_refreshed
    }

    fun saveSettings(value: ServerSettings, onSaved: () -> Unit = {}) {
        val previous = settings ?: return
        perform(onSuccess = onSaved) {
            this@LibraryModel.settings = saveAndReadSettings(previous, value)
            message = R.string.settings_saved
        }
    }

    fun updateIndex() = perform {
        updateRutor()
        message = R.string.updating_index
    }
}
