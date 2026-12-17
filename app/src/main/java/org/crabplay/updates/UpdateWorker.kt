package org.crabplay.updates

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.os.Build
import androidx.annotation.Keep
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.crabplay.BuildConfig
import org.crabplay.MainActivity
import org.crabplay.R
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

const val OPEN_UPDATES = "org.crabplay.OPEN_UPDATES"
private const val CHECK_NAME = "crabplay-update-check"
private const val CHANNEL = "app_updates"
private const val NOTICE = 42
private val updateLock = Any()
private val checks = Mutex()

internal val Release.available: Boolean
    get() = kind == ModuleKind.CLIENT && versionCode > BuildConfig.VERSION_CODE

internal fun Context.updateTitle(release: Release): String {
    val title = when (release.kind) {
        ModuleKind.CLIENT -> R.string.updates_available
        ModuleKind.SERVER -> R.string.updates_server_only
        ModuleKind.PROBE -> R.string.updates_probe_only
    }
    return getString(title, release.versionName)
}

private val Release.noticeId get() = NOTICE + kind.ordinal

internal fun Context.notificationsAllowed(): Boolean {
    val manager = NotificationManagerCompat.from(this)
    if (!manager.areNotificationsEnabled()) return false
    return Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
        manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
}

internal class UpdateStore(private val context: Context) {
    private val prefs = context.getSharedPreferences("updates", Context.MODE_PRIVATE)

    val source: String
        get() = prefs.getString("source", "").orEmpty()
    val automatic: Boolean
        get() = prefs.getBoolean("automatic", true)
    val autoDownload: Boolean
        get() = automatic && prefs.getBoolean("download", false)
    private val revision: Long
        get() = prefs.getLong("revision", 0L)
    val catalog: UpdateCheck
        get() = cachedCatalog(prefs.getString("catalog", null), processAbis())

    fun configure(address: String, enabled: Boolean, download: Boolean): Unit = synchronized(updateLock) {
        val changed = source != address
        require(address.isEmpty() || secureUrl(address) != null)
        val next = revision + 1
        prefs.edit {
            if (changed) clear()
            putString("source", address)
            putBoolean("automatic", enabled)
            putBoolean("download", enabled && download)
            putLong("revision", next)
        }

        if (changed || !enabled) {
            for (kind in ModuleKind.entries) {
                NotificationManagerCompat.from(context).cancel(NOTICE + kind.ordinal)
            }
        }
        schedule(ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE)
    }

    fun schedule(policy: ExistingPeriodicWorkPolicy = ExistingPeriodicWorkPolicy.KEEP) {
        val scheduler = WorkManager.getInstance(context)
        if (!automatic) {
            scheduler.cancelUniqueWork(CHECK_NAME)
            return
        }
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val check = PeriodicWorkRequestBuilder<UpdateWorker>(24, TimeUnit.HOURS)
            .setInitialDelay(24, TimeUnit.HOURS)
            .setConstraints(constraints)
            .build()
        // Replacing an active worker also cancels its network call on a source or policy change.
        scheduler.enqueueUniquePeriodicWork(CHECK_NAME, policy, check)
    }

    suspend fun check(address: String, onOpen: Boolean = false): UpdateCheck? = checks.withLock {
        val start = revision
        if (source != address || (onOpen && !automatic)) return@withLock null
        val lastCheck = prefs.getLong("catalogChecked", 0L)
        if (onOpen && isRecentCheck(lastCheck, System.currentTimeMillis())) {
            return@withLock catalog
        }
        val result = findUpdates(address, ModuleKind.CLIENT.packageId, processAbis())
        currentCoroutineContext().ensureActive()
        synchronized(updateLock) {
            if (start != revision || source != address) return@synchronized null
            val previous = catalog.releases
            prefs.edit {
                remove("manifest")
                remove("checked")
                putString("catalog", result.manifest)
                putLong("catalogChecked", System.currentTimeMillis())
                for (kind in ModuleKind.entries) {
                    if (previous[kind] != result.releases[kind]) remove("ready." + kind.key)
                }
            }
            for ((kind, release) in previous) {
                if (release != result.releases[kind] || !context.canUpgrade(release)) {
                    NotificationManagerCompat.from(context).cancel(release.noticeId)
                }
            }
            result
        }
    }

    fun isReady(release: Release): Boolean {
        return prefs.getString("ready." + release.kind.key, null) == release.sha256 && context.hasUpdate(release)
    }

    suspend fun prepare(
        address: String,
        release: Release,
        background: Boolean,
        cachedOnly: Boolean = false,
        progress: (Int) -> Unit = {},
    ): File {
        val start = revision
        if (!context.canUpgrade(release, includeMissing = !background) ||
            source != address || release != catalog.releases[release.kind]
        ) {
            throw InvalidUpdate()
        }
        val network = context.getSystemService(ConnectivityManager::class.java)
        val apk = context.cacheUpdate(
            release,
            allowDownload = {
                !cachedOnly && start == revision &&
                    (!background || (autoDownload && network?.isActiveNetworkMetered == false))
            },
            progress = progress,
        )
        currentCoroutineContext().ensureActive()
        synchronized(updateLock) {
            if (start != revision || source != address || catalog.releases[release.kind] != release) {
                throw InvalidUpdate()
            }
            prefs.edit { putString("ready." + release.kind.key, release.sha256) }
        }
        return apk
    }

    fun notifyIfNew(address: String, release: Release) = synchronized(updateLock) {
        if (!automatic || source != address || release != catalog.releases[release.kind] ||
            !context.canUpgrade(release)
        ) {
            return@synchronized
        }
        val ready = isReady(release)
        val key = release.kind.key
        val notified = prefs.getLong("notified.$key", 0)
        if (!release.shouldNotify(ready, notified, prefs.getBoolean("notifiedReady.$key", false))) {
            return@synchronized
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return@synchronized
        }

        val notifications = NotificationManagerCompat.from(context)
        if (!context.notificationsAllowed()) return@synchronized
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            notifications.createNotificationChannel(
                NotificationChannel(
                    CHANNEL,
                    context.getString(R.string.updates_channel),
                    NotificationManager.IMPORTANCE_DEFAULT,
                )
            )
        }
        val intent = Intent(context, MainActivity::class.java)
            .setAction(OPEN_UPDATES)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val open = PendingIntent.getActivity(context, release.noticeId, intent, PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.crab)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setContentTitle(context.updateTitle(release))
            .setContentText(context.getString(if (ready) R.string.updates_ready else R.string.updates_open))
            .build()
        try {
            notifications.notify(release.noticeId, notification)
            prefs.edit {
                putLong("notified.$key", release.versionCode)
                putBoolean("notifiedReady.$key", ready)
            }
        } catch (_: SecurityException) {
            // Notification permission may have been revoked during the check.
        }
    }
}

@Keep
class UpdateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val store = UpdateStore(applicationContext)
        val address = store.source
        if (!store.automatic) return Result.success()
        return try {
            val result = store.check(address) ?: return Result.success()
            for (release in result.releases.values) {
                if (!applicationContext.canUpgrade(release)) continue
                if (store.autoDownload && !store.isReady(release)) {
                    try {
                        store.prepare(address, release, background = true)
                    } catch (_: IOException) {
                        // A metered network or failed download still allows a release notice.
                    }
                }
                currentCoroutineContext().ensureActive()
                store.notifyIfNew(address, release)
            }
            Result.success()
        } catch (_: InvalidUpdate) {
            // Retry an invalid release document only at the next daily check.
            Result.success()
        } catch (error: IOException) {
            if (error is UpdateHttpError && error.status == 404) return Result.success()
            if (runAttemptCount < 2) Result.retry() else Result.success()
        }
    }
}
