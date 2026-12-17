package org.crabplay.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import org.crabplay.LibraryModel
import org.crabplay.R

@Composable
internal fun AndroidOptions(model: LibraryModel) {
    val context = LocalContext.current
    val power = remember(context) { context.getSystemService(PowerManager::class.java) }
    var saver by remember { mutableStateOf(false) }
    var exempt by remember { mutableStateOf(false) }
    LifecycleResumeEffect(context) {
        saver = power.isPowerSaveMode
        exempt = power.isIgnoringBatteryOptimizations(context.packageName)
        onPauseOrDispose { }
    }

    SettingRow(
        label = stringResource(R.string.system_battery),
        subtitle = stringResource(if (exempt) R.string.system_exempt else R.string.system_optimized) +
            if (saver) " · " + stringResource(R.string.system_saver_on) else "",
        onClick = {
            if (!context.openBatteryOptions(exempt)) {
                model.message = R.string.no_handler
            }
        },
        icon = { Icon(Icons.Default.Build, null, Modifier.size(20.dp)) },
        badge = {
            StatusPill(
                text = stringResource(if (exempt) R.string.status_off else R.string.status_on),
                color = if (exempt) OnOnlineContainer else MaterialTheme.colorScheme.onPrimaryContainer,
                containerColor = if (exempt) OnlineContainer else MaterialTheme.colorScheme.primaryContainer,
            )
        },
    )
    GroupDivider(inset = 12.dp)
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

private fun Context.openBatteryOptions(exempt: Boolean): Boolean {
    val app = Uri.fromParts("package", packageName, null)
    if (!exempt) {
        val request = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, app)
        if (tryLaunch(request)) return true
    }
    return tryLaunch(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) ||
        tryLaunch(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app))
}

private fun Context.openAppDefaults(): Boolean {
    val app = Uri.fromParts("package", packageName, null)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        if (tryLaunch(Intent(Settings.ACTION_APP_OPEN_BY_DEFAULT_SETTINGS, app))) return true
    }
    return tryLaunch(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app))
}
