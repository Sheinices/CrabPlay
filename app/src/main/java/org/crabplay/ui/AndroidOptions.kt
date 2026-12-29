package org.crabplay.ui

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import org.crabplay.LibraryModel
import org.crabplay.R

@Composable
internal fun BackgroundOptions(model: LibraryModel) {
    val context = LocalContext.current
    val power = remember(context) { context.getSystemService(PowerManager::class.java) }
    var saver by remember { mutableStateOf(false) }
    var exempt by remember { mutableStateOf(false) }
    var restricted by remember { mutableStateOf(false) }
    LifecycleResumeEffect(context) {
        saver = power.isPowerSaveMode
        exempt = power.isIgnoringBatteryOptimizations(context.packageName)
        restricted = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
            context.getSystemService(ActivityManager::class.java).isBackgroundRestricted
        onPauseOrDispose { }
    }
    val batteryOptions = remember(context, exempt) { context.batteryOptions(exempt) }

    SectionHeader(R.string.system_battery)
    SurfaceGroup(padding = 4.dp) {
        if (model.localInstalled && model.remote.isEmpty()) {
            ToggleOption(
                R.string.system_recover_server,
                model.recoverServer,
                !model.busy && !model.connecting,
                model::changeRecovery,
            )
            BackgroundHint(stringResource(R.string.system_recovery_hint))
            BackgroundCache(model)
            GroupDivider(inset = 12.dp)
        }
        if (saver) BackgroundHint(stringResource(R.string.system_saver_on))
        if (batteryOptions.isNotEmpty()) {
            SettingRow(
                label = stringResource(if (exempt) R.string.system_manage_battery else R.string.system_request),
                subtitle = stringResource(if (exempt) R.string.system_exempt else R.string.system_optimized),
                onClick = {
                    if (!batteryOptions.any(context::tryLaunch) && !context.openAppDetails()) {
                        model.message = R.string.no_handler
                    }
                },
                icon = { Icon(Icons.Default.Build, null, Modifier.size(20.dp)) },
            )
            GroupDivider(inset = 12.dp)
        }
        SettingRow(
            label = stringResource(R.string.system_app_details),
            subtitle = stringResource(
                if (restricted) R.string.system_restricted else R.string.system_device_rules
            ),
            onClick = {
                if (!context.openAppDetails()) {
                    model.message = R.string.no_handler
                }
            },
            icon = { Icon(Icons.Default.Settings, null, Modifier.size(20.dp)) },
        )
    }
}

@Composable
private fun BackgroundHint(text: String) {
    Caption(
        text = text,
        modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
    )
}

@Composable
private fun BackgroundCache(model: LibraryModel) {
    val settings = model.settings ?: return
    val disk = settings.useDisk ?: return
    if (!settings.canEditSettings || model.api == null || model.connectionError != 0) return

    val focus = remember { FocusRequester() }
    val isTv = LocalIsTv.current
    val busy = model.busy || model.connecting
    var confirm by remember(model.api, settings) { mutableStateOf(false) }
    var saving by remember(model.api) { mutableStateOf(false) }
    LaunchedEffect(saving, busy) {
        if (saving && !busy) {
            saving = false
            focus.tryFocus()
        }
    }

    GroupDivider(inset = 12.dp)
    Box(Modifier.focusRequester(focus)) {
        ToggleOption(R.string.options_disk, disk, !busy) {
            confirm = true
        }
    }
    BackgroundHint(stringResource(R.string.system_disk_hint, cacheSizeLabel(settings.cacheSize)))

    if (confirm) {
        Confirm(
            title = stringResource(if (disk) R.string.system_cache_to_ram else R.string.system_cache_to_disk),
            label = stringResource(R.string.save),
            dismiss = { confirm = false },
        ) {
            confirm = false
            saving = isTv
            model.saveSettings(settings.copy(useDisk = !disk))
        }
    }
}

@Composable
internal fun AndroidOptions(model: LibraryModel) {
    val context = LocalContext.current
    SettingRow(
        label = stringResource(R.string.system_defaults),
        subtitle = stringResource(R.string.system_defaults_hint),
        onClick = {
            if (!context.openAppDefaults()) {
                model.message = R.string.no_handler
            }
        },
        icon = { Icon(Icons.Default.Settings, null, Modifier.size(20.dp)) },
    )
    GroupDivider(inset = 12.dp)
    SettingRow(
        label = stringResource(R.string.system_accessibility),
        subtitle = stringResource(R.string.system_accessibility_hint),
        onClick = {
            if (!context.tryLaunch(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) &&
                !context.tryLaunch(Intent(Settings.ACTION_SETTINGS))
            ) {
                model.message = R.string.no_handler
            }
        },
        icon = { Icon(Icons.Default.Info, null, Modifier.size(20.dp)) },
    )
}

private fun Context.batteryOptions(exempt: Boolean): List<Intent> {
    val options = buildList {
        if (!exempt) {
            val app = Uri.fromParts("package", packageName, null)
            add(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, app))
        }
        add(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
    }
    // Android TV can advertise a settings activity that immediately finishes.
    return options.filter { intent ->
        val activity = intent.resolveActivity(packageManager)
        activity != null && !activity.className.endsWith(".EmptyStubActivity")
    }
}

private fun Context.openAppDetails(): Boolean {
    val app = Uri.fromParts("package", packageName, null)
    return tryLaunch(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app)) ||
        tryLaunch(Intent(Settings.ACTION_SETTINGS))
}

private fun Context.openAppDefaults(): Boolean {
    val app = Uri.fromParts("package", packageName, null)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        if (tryLaunch(Intent(Settings.ACTION_APP_OPEN_BY_DEFAULT_SETTINGS, app))) return true
    }
    return tryLaunch(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app))
}
