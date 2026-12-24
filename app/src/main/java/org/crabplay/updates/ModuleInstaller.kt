package org.crabplay.updates

import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.launch
import org.crabplay.LibraryModel
import org.crabplay.R
import org.crabplay.ui.Action
import org.crabplay.ui.CardCorners
import org.crabplay.ui.LocalIsTv
import org.crabplay.ui.Panel
import java.io.IOException

@Composable
internal fun ModuleInstaller(model: LibraryModel) {
    val context = LocalContext.current.applicationContext
    LaunchedEffect(model.serverModule, model.probeModule) {
        context.discardInstalledDownloads()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        model.refreshModules()
    }
    val kind = model.moduleRequest ?: return
    key(kind) {
        DownloadModule(kind, dismiss = { model.moduleRequest = null })
    }
}

@Composable
private fun DownloadModule(kind: ModuleKind, dismiss: () -> Unit) {
    val context = LocalContext.current
    val store = remember(context) { UpdateStore(context.applicationContext) }
    val scope = rememberCoroutineScope()
    var permitted by remember { mutableStateOf(context.canInstall()) }
    var attempt by remember { mutableIntStateOf(0) }
    var status by remember { mutableIntStateOf(R.string.updates_checking) }
    var progress by remember { mutableIntStateOf(-1) }
    var ready by remember { mutableStateOf<Release?>(null) }
    val busy = status == R.string.updates_checking || status == R.string.updates_downloading ||
        status == R.string.updates_verifying
    val conflict = status == R.string.module_signature_conflict
    val focus = remember { FocusRequester() }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        permitted = context.canInstall()
    }

    LaunchedEffect(attempt) {
        status = R.string.updates_checking
        progress = -1
        ready = null
        val source = store.source
        try {
            // An untrusted module is unavailable to the player, but still occupies its package name.
            val signatures = context.packageManager.checkSignatures(context.packageName, kind.packageId)
            if (signatures == PackageManager.SIGNATURE_NO_MATCH) {
                status = R.string.module_signature_conflict
                return@LaunchedEffect
            }

            val cached = store.catalog.releases[kind]
            val release = if (cached != null && store.isReady(cached) &&
                context.canUpgrade(cached, includeMissing = true)
            ) {
                cached
            } else {
                val reuse = cached != null && attempt == 0 && store.automatic
                store.check(source, onOpen = reuse)?.releases?.get(kind)
            }
            if (release == null || !context.canUpgrade(release, includeMissing = true)) {
                status = if (processAbis().isEmpty()) R.string.module_unsupported else R.string.module_unpublished
                return@LaunchedEffect
            }
            status = R.string.updates_downloading
            store.prepare(source, release, background = false) { progress = it }
            ready = release
            status = R.string.updates_ready
        } catch (_: InvalidUpdate) {
            status = R.string.updates_invalid
        } catch (error: UpdateHttpError) {
            status = when (error.status) {
                404 -> R.string.module_unpublished
                403, 429 -> R.string.updates_limited
                else -> R.string.updates_failed
            }
        } catch (_: IOException) {
            status = R.string.updates_failed
        }
    }

    fun open(intent: Intent): Boolean {
        try {
            context.startActivity(intent)
            return true
        } catch (_: ActivityNotFoundException) {
            status = R.string.no_handler
        } catch (_: SecurityException) {
            status = R.string.updates_blocked
        }
        return false
    }

    val component = if (kind == ModuleKind.SERVER) "CrabServer" else "ffprobe"
    val missing = remember(context, kind) { context.installedCode(kind) == 0L }
    AlertDialog(
        onDismissRequest = dismiss,
        containerColor = Panel,
        shape = CardCorners,
        title = {
            val version = ready?.versionName.orEmpty()
            Text("$component $version".trim(), style = MaterialTheme.typography.titleLarge)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(if (conflict) stringResource(status, component) else stringResource(status))
                if (busy) {
                    if (progress in 0..99) {
                        LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }
                if (kind == ModuleKind.SERVER && missing && !conflict) {
                    Text(stringResource(R.string.module_optional))
                } else if (ready != null) {
                    Text(stringResource(R.string.restart_hint))
                }
            }
        },
        dismissButton = {
            Action(stringResource(R.string.cancel), dismiss, compact = true)
        },
        confirmButton = {
            if (!busy) {
                val release = ready
                val label = when {
                    conflict -> R.string.module_details
                    release == null -> R.string.retry
                    !permitted -> R.string.updates_allow
                    else -> R.string.updates_install
                }
                if (LocalIsTv.current) {
                    LaunchedEffect(label) { focus.requestFocus() }
                }
                Action(
                    label = stringResource(label),
                    onClick = {
                        when {
                            conflict -> {
                                val module = Uri.fromParts("package", kind.packageId, null)
                                if (open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, module))) {
                                    dismiss()
                                }
                            }
                            release == null -> attempt++
                            !permitted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O -> {
                                val app = Uri.fromParts("package", context.packageName, null)
                                open(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, app))
                            }
                            else -> scope.launch {
                                status = R.string.updates_verifying
                                try {
                                    val apk = store.prepare(store.source, release, background = false, cachedOnly = true)
                                    if (open(context.installer(apk))) dismiss()
                                } catch (_: IOException) {
                                    ready = null
                                    status = R.string.updates_invalid
                                }
                            }
                        }
                    },
                    modifier = Modifier.focusRequester(focus),
                    primary = true,
                    compact = true,
                )
            }
        },
    )
}
