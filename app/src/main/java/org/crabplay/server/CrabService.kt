package org.crabplay.server

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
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

class CrabService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            stopSelf(startId)
            return START_NOT_STICKY
        }

        if (intent?.action == RESTART) StreamProvider.forgetLocalStream()
        startForeground(NOTIFICATION, notification(getString(R.string.starting)))
        scope.launch {
            try {
                val port = withContext(worker) {
                    val config = getSharedPreferences("preferences", MODE_PRIVATE)
                    check(config.getBoolean("installed", true))
                    val kit = serverKit()
                    if (intent?.action == RESTART) kit.stop()
                    kit.port().takeIf { it > 0 } ?: launchServer(kit)
                }
                val address = "http://127.0.0.1:$port"
                status.value = ServerState.Running(address)
                startForeground(NOTIFICATION, notification(address))
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                startupFailed(error)
            } catch (error: LinkageError) {
                startupFailed(error)
            }
        }
        return START_NOT_STICKY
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
        private const val TAG = "CrabService"
        private const val CHANNEL = "crabserver"
        private const val NOTIFICATION = 1
        private const val RESTART = "org.crabplay.RESTART"
        private const val STOP = "org.crabplay.STOP"
        private val worker = Dispatchers.IO.limitedParallelism(1)
        // Accessed only on worker. A restart of the same version must reuse its JNI class loader.
        private var loadedKit: ServerKit? = null
        private val shutdownScope = CoroutineScope(SupervisorJob() + worker)
        private val status = MutableStateFlow<ServerState>(ServerState.Stopped)
        val state = status.asStateFlow()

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
