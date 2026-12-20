package org.crabplay.updates

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.launch
import org.crabplay.BuildConfig
import org.crabplay.R
import org.crabplay.ui.Accent
import org.crabplay.ui.Action
import org.crabplay.ui.Caption
import org.crabplay.ui.Control
import org.crabplay.ui.Corners
import org.crabplay.ui.Form
import org.crabplay.ui.GroupDivider
import org.crabplay.ui.InlineBanner
import org.crabplay.ui.NotificationAction
import org.crabplay.ui.OnOnlineContainer
import org.crabplay.ui.OnlineContainer
import org.crabplay.ui.PillShape
import org.crabplay.ui.SectionHeader
import org.crabplay.ui.StatusPill
import org.crabplay.ui.SurfaceGroup
import org.crabplay.ui.ToggleOption
import org.crabplay.ui.appTextFieldColors
import org.crabplay.ui.dpadTextField
import java.io.IOException

@Composable
internal fun UpdatesScreen(components: @Composable (UpdateCheck) -> Unit) {
    Form {
        UpdatesContent(components)
    }
}

@Composable
internal fun UpdatesContent(components: @Composable (UpdateCheck) -> Unit) {
    AppUpdate(components)
}

@Composable
private fun AppUpdate(components: @Composable (UpdateCheck) -> Unit) {
    val context = LocalContext.current
    val store = remember(context) { UpdateStore(context.applicationContext) }
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    var saved by remember { mutableStateOf(store.source) }
    var address by rememberSaveable { mutableStateOf(saved) }
    var automatic by remember { mutableStateOf(store.automatic) }
    var download by remember { mutableStateOf(store.autoDownload) }
    var catalog by remember { mutableStateOf(store.catalog) }
    val release = catalog.release
    var ready by remember { mutableStateOf(release?.let(store::isReady) == true) }
    var canInstall by remember { mutableStateOf(context.canInstall()) }
    var notify by remember { mutableStateOf(context.notificationsAllowed()) }
    var status by remember { mutableIntStateOf(0) }
    var info by remember { mutableIntStateOf(0) }
    var progress by remember { mutableIntStateOf(-1) }
    val busy = status == R.string.updates_checking ||
        status == R.string.updates_downloading || status == R.string.updates_verifying
    val url = address.trim()
    val changed = url != saved
    val invalid = url.isNotEmpty() && secureUrl(url) == null

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        canInstall = context.canInstall()
        notify = context.notificationsAllowed()
        catalog = store.catalog
        ready = catalog.release?.let(store::isReady) == true
    }

    fun runTask(message: Int, action: suspend () -> Unit) {
        focus.clearFocus()
        info = 0
        status = message
        progress = -1
        scope.launch {
            status = try {
                action()
                0
            } catch (_: InvalidUpdate) {
                R.string.updates_invalid
            } catch (error: UpdateHttpError) {
                when {
                    error.status == 404 && saved.isEmpty() && message == R.string.updates_checking ->
                        R.string.updates_unpublished
                    error.status == 403 || error.status == 429 -> R.string.updates_limited
                    else -> R.string.updates_failed
                }
            } catch (_: IOException) {
                R.string.updates_failed
            } catch (_: ActivityNotFoundException) {
                R.string.no_handler
            } catch (_: SecurityException) {
                R.string.updates_blocked
            }
        }
    }

    fun checkNow() {
        runTask(R.string.updates_checking) {
            val result = store.check(saved) ?: return@runTask
            catalog = result
            ready = result.release?.let(store::isReady) == true
            info = when {
                result.partial -> R.string.updates_partial
                result.releases.isEmpty() -> R.string.updates_unpublished
                else -> 0
            }
        }
    }

    SectionHeader(R.string.updates_app_section)
    SurfaceGroup(padding = 16.dp, spacing = 12.dp) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = stringResource(R.string.updates_installed, BuildConfig.VERSION_NAME),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
            StatusPill(text = "GitHub")
        }
        Caption(stringResource(R.string.updates_github))
        Action(
            label = stringResource(R.string.updates_check),
            onClick = ::checkNow,
            modifier = Modifier.fillMaxWidth(),
            primary = release?.available != true,
            enabled = !busy && !changed,
        )
        if (info != 0) {
            InlineBanner(text = stringResource(info))
        }
        if (status != 0) {
            if (!busy) {
                InlineBanner(
                    text = stringResource(status),
                    error = status != R.string.updates_unpublished,
                )
            } else {
                Caption(stringResource(status))
                if (progress < 0) {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth().height(5.dp).clip(PillShape),
                        color = Accent,
                        trackColor = Control,
                        strokeCap = StrokeCap.Round,
                    )
                } else {
                    LinearProgressIndicator(
                        progress = { progress / 100f },
                        modifier = Modifier.fillMaxWidth().height(5.dp).clip(PillShape),
                        color = Accent,
                        trackColor = Control,
                        strokeCap = StrokeCap.Round,
                    )
                }
            }
        }

        val update = release
        if (!changed && update != null && !busy) {
            GroupDivider(inset = 0.dp)
            if (!update.available && status == 0 && !catalog.partial) {
                StatusPill(
                    text = stringResource(R.string.updates_current),
                    color = OnOnlineContainer,
                    containerColor = OnlineContainer,
                )
            } else if (update.available) {
                Text(
                    text = context.updateTitle(update),
                    style = MaterialTheme.typography.titleMedium,
                )
                Caption(stringResource(if (ready) R.string.updates_prepared else R.string.updates_verify, update.abi))
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !canInstall) {
                    Action(
                        label = stringResource(R.string.updates_allow),
                        onClick = {
                            val app = Uri.fromParts("package", context.packageName, null)
                            try {
                                context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, app))
                            } catch (_: ActivityNotFoundException) {
                                status = R.string.no_handler
                            } catch (_: SecurityException) {
                                status = R.string.updates_blocked
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        primary = true,
                    )
                } else {
                    Action(
                        label = stringResource(if (ready) R.string.updates_install else R.string.updates_download),
                        onClick = {
                            runTask(if (ready) R.string.updates_verifying else R.string.updates_downloading) {
                                try {
                                    val apk = store.prepare(saved, update, background = false, cachedOnly = ready) {
                                        progress = it
                                    }
                                    context.startActivity(context.installer(apk))
                                } finally {
                                    ready = store.isReady(update)
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        primary = true,
                    )
                }
            }
        }
    }

    components(catalog)

    SurfaceGroup(padding = 16.dp, spacing = 12.dp) {
        ToggleOption(R.string.updates_automatic, automatic, !busy) {
            automatic = it
            if (!it) download = false
            store.configure(saved, automatic, download)
        }
        ToggleOption(R.string.updates_auto_download, download, automatic && !busy) {
            download = it
            store.configure(saved, automatic, download)
        }
        if (automatic && !notify && !busy) {
            InlineBanner(text = stringResource(R.string.updates_silent))
            NotificationAction { status = R.string.no_handler }
        }

        GroupDivider(inset = 0.dp)
        OutlinedTextField(
            value = address,
            onValueChange = {
                address = it
                info = 0
                status = 0
            },
            label = { Text(stringResource(R.string.updates_source)) },
            modifier = Modifier.fillMaxWidth().dpadTextField(address.isEmpty()),
            shape = Corners,
            colors = appTextFieldColors(),
            singleLine = true,
            enabled = !busy,
            isError = invalid,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
        )
        if (invalid) {
            InlineBanner(text = stringResource(R.string.updates_bad_url), error = true)
        }

        if (changed) {
            Action(
                label = stringResource(if (url.isEmpty()) R.string.updates_clear else R.string.updates_save),
                onClick = {
                    download = false
                    store.configure(url, automatic, download)
                    saved = url
                    catalog = UpdateCheck()
                    ready = false
                    checkNow()
                },
                modifier = Modifier.fillMaxWidth(),
                primary = true,
                enabled = !busy && !invalid,
            )
        }
    }
}

internal fun Context.canInstall(): Boolean {
    return Build.VERSION.SDK_INT < Build.VERSION_CODES.O || packageManager.canRequestPackageInstalls()
}
