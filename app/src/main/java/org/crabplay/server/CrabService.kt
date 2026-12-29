package org.crabplay.server

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.crabplay.MainActivity
import org.crabplay.R
import org.crabplay.player.StreamProvider
import org.crabplay.updates.ModuleKind
import org.crabplay.updates.installedModule
import java.io.File
import java.io.IOException

sealed interface ServerState {
    data object Stopped : ServerState
    data object Starting : ServerState
    data class Running(val address: String) : ServerState
    data object Failed : ServerState
}

internal enum class ServerLifetime { Stop, Once, Recover }

internal fun serverLifetime(
    installed: Boolean,
    remote: String?,
    recoveryEnabled: Boolean,
    restoring: Boolean,
): ServerLifetime = when {
    !installed || !remote.isNullOrEmpty() -> ServerLifetime.Stop
    recoveryEnabled -> ServerLifetime.Recover
    restoring -> ServerLifetime.Stop
    else -> ServerLifetime.Once
}

class CrabService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var networkWatch: Job? = null

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val config = getSharedPreferences("preferences", MODE_PRIVATE)
        val lifetime = serverLifetime(
            installed = config.getBoolean("installed", true),
            remote = config.getString("remote", null),
            recoveryEnabled = config.getBoolean(RECOVER_SERVER, false),
            restoring = intent == null,
        )
        val refresh = intent?.action == UPDATE_RECOVERY
        if (
            intent?.action == STOP ||
            lifetime == ServerLifetime.Stop ||
            (refresh && status.value !is ServerState.Running)
        ) {
            stopSelf(startId)
            return START_NOT_STICKY
        }

        val mode = if (lifetime == ServerLifetime.Recover) START_STICKY else START_NOT_STICKY
        // A new start result updates Android's restart policy. Keep the running
        // server, its open streams and LAN registration intact.
        if (refresh) return mode

        // Android restores the service directly, without calling start(context).
        if (intent == null) status.value = ServerState.Starting
        networkWatch?.cancel()
        network.value = LanState.Off
        if (intent?.action == RESTART) StreamProvider.forgetLocalStream()
        startForeground(NOTIFICATION, notification(getString(R.string.starting)))
        scope.launch {
            try {
                val (kit, port) = withContext(worker) {
                    check(config.getBoolean("installed", true))
                    val kit = serverKit()
                    if (intent?.action == RESTART) kit.stop()
                    val bound = kit.port().takeIf { it > 0 } ?: launchServer(kit)
                    kit to bound
                }
                val address = "http://127.0.0.1:$port"
                status.value = ServerState.Running(address)
                startForeground(NOTIFICATION, notification(address))
                watchNetwork(kit, port, address)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                startupFailed(error)
            } catch (error: LinkageError) {
                startupFailed(error)
            }
        }
        return mode
    }

    private fun watchNetwork(kit: ServerKit, port: Int, local: String) {
        networkWatch?.cancel()
        val preferences = getSharedPreferences("preferences", MODE_PRIVATE)
        sharing.value = preferences.getBoolean("shareLan", true)
        bonjour.value = preferences.getBoolean("bonjour", false)
        networkWatch = scope.launch {
            sharing.collectLatest { enabled ->
                if (!kit.supportsLan) {
                    network.value = if (enabled) LanState.UpdateRequired else LanState.Off
                    return@collectLatest
                }
                try {
                    val addresses = if (enabled) homeAddresses() else flowOf(null)
                    addresses.collectLatest { home ->
                        val state = withContext(worker) { kit.setLanAddress(home?.ip, port) }
                        network.value = if (enabled || state == LanState.Failed) state else LanState.Off
                        updateNotification((state as? LanState.Listening)?.url ?: local)
                        if (home != null && state is LanState.Listening) {
                            bonjour.collectLatest { publish ->
                                if (publish) announceServer(home, port, kit.module.versionName)
                            }
                        }
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Log.w(TAG, "Home network unavailable", error)
                    network.value = LanState.Failed
                    withContext(worker) {
                        try {
                            kit.setLanAddress(null, port)
                        } catch (failure: Exception) {
                            Log.w(TAG, "Could not withdraw network listener", failure)
                        }
                    }
                    updateNotification(local)
                }
            }
        }
    }

    private fun updateNotification(detail: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        try {
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION, notification(detail))
        } catch (error: SecurityException) {
            Log.w(TAG, "Notification access changed", error)
        }
    }

    private fun serverKit(): ServerKit {
        val module = checkNotNull(installedModule(ModuleKind.SERVER)) { "No compatible server installed" }
        val previous = loadedKit
        if (previous != null) {
            if (previous.module == module) return previous
            previous.stop()
            loadedKit = null
        }
        return ServerKit.load(this, module).also { loadedKit = it }
    }

    private fun launchServer(kit: ServerKit): Int {
        val directory = File(filesDir, "crabserver")
        val prefs = getSharedPreferences("preferences", MODE_PRIVATE)
        val login = Accounts(this).load(Accounts.LOCAL)
        val webdav = prefs.getBoolean("webdav", false)
        val probe = if (prefs.getBoolean("ffprobe", false)) {
            installedModule(ModuleKind.PROBE)?.let { module ->
                File(module.nativeLibraryDir, ModuleKind.PROBE.library).absolutePath
            }
        } else {
            null
        }
        val prisma = prefs.getBoolean("prisma", true)
        fun bind(port: Int) = kit.start(
            applicationContext,
            port,
            directory,
            webdav,
            login?.username.orEmpty(),
            login?.password.orEmpty(),
            probe.orEmpty(),
            prisma,
        )

        val preferred = prefs.getInt("preferredPort", 0)
        val previous = prefs.getInt("lastPort", 8090)
        for (port in portCandidates(preferred, previous)) {
            try {
                val bound = bind(port)
                prefs.edit { putInt("lastPort", bound) }
                return bound
            } catch (_: IOException) {
                // A failed bind never authorizes connecting to the process that owns it.
            }
        }
        val bound = bind(0)
        prefs.edit { putInt("lastPort", bound) }
        return bound
    }

    private fun startupFailed(error: Throwable) {
        Log.e(TAG, "Cannot start CrabServerKit", error)
        status.value = ServerState.Failed
        stopSelf()
    }

    override fun onDestroy() {
        StreamProvider.forgetLocalStream()
        scope.cancel()
        network.value = LanState.Off
        // Queue shutdown behind any in-flight start, even if the service was cancelled.
        shutdownScope.launch {
            try {
                loadedKit?.stop()
            } catch (error: Exception) {
                Log.e(TAG, "Could not stop CrabServerKit", error)
            } catch (error: LinkageError) {
                Log.e(TAG, "Native library unavailable", error)
            }
        }
        if (status.value != ServerState.Failed) {
            status.value = ServerState.Stopped
        }
        super.onDestroy()
    }

    private fun notification(detail: String): Notification {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL, getString(R.string.local_server), NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 0, Intent(this, CrabService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.crab)
            .setContentTitle(getString(R.string.local_server))
            .setContentText(detail)
            .setContentIntent(open)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .addAction(0, getString(R.string.stop_server), stop)
            .build()
    }

    companion object {
        internal const val RECOVER_SERVER = "recoverServer"
        private const val TAG = "CrabService"
        private const val CHANNEL = "crabserver"
        private const val NOTIFICATION = 1
        private const val RESTART = "org.crabplay.RESTART"
        private const val UPDATE_RECOVERY = "org.crabplay.UPDATE_RECOVERY"
        private const val STOP = "org.crabplay.STOP"
        private val worker = Dispatchers.IO.limitedParallelism(1)
        // Accessed only on worker. A restart of the same version must reuse its JNI class loader.
        private var loadedKit: ServerKit? = null
        private val shutdownScope = CoroutineScope(SupervisorJob() + worker)
        private val status = MutableStateFlow<ServerState>(ServerState.Stopped)
        val state = status.asStateFlow()
        private val sharing = MutableStateFlow(true)
        private val bonjour = MutableStateFlow(false)
        private val network = MutableStateFlow<LanState>(LanState.Off)
        internal val lanState = network.asStateFlow()

        internal fun advertise(enabled: Boolean) {
            bonjour.value = enabled
        }

        internal fun shareLan(enabled: Boolean) {
            sharing.value = enabled
        }

        internal fun refreshRecovery(context: Context): Boolean {
            if (state.value !is ServerState.Running) return true
            val intent = Intent(context, CrabService::class.java).setAction(UPDATE_RECOVERY)
            return try {
                context.startService(intent) != null
            } catch (error: RuntimeException) {
                Log.w(TAG, "Could not apply recovery preference to the running server", error)
                false
            }
        }

        fun start(context: Context, restart: Boolean = false) {
            if (state.value == ServerState.Starting) return
            val prefs = context.getSharedPreferences("preferences", MODE_PRIVATE)
            if (!prefs.getBoolean("installed", true)) return
            try {
                if (context.installedModule(ModuleKind.SERVER) == null) return
                status.value = ServerState.Starting
                val intent = Intent(context, CrabService::class.java)
                if (restart) intent.action = RESTART
                ContextCompat.startForegroundService(context, intent)
            } catch (error: RuntimeException) {
                Log.e(TAG, "Foreground service unavailable", error)
                status.value = ServerState.Failed
            }
        }

        suspend fun remove(context: Context) {
            stop(context)
            withContext(worker) {
                // Wait for the database and torrent cache to be closed before deleting either.
                loadedKit?.stop()
                val directory = File(context.filesDir, "crabserver")
                if (directory.exists() && !directory.deleteRecursively()) {
                    throw IOException("Could not remove local data")
                }
                Accounts(context).save(Accounts.LOCAL, null)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, CrabService::class.java))
        }
    }
}
