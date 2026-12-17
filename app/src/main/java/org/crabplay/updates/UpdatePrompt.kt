package org.crabplay.updates

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import org.crabplay.LibraryModel
import org.crabplay.Page
import org.crabplay.R
import org.crabplay.ui.Action
import org.crabplay.ui.CardCorners
import org.crabplay.ui.LocalIsTv
import org.crabplay.ui.Panel
import java.io.IOException

@Composable
internal fun UpdatePrompt(model: LibraryModel, visible: Boolean) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val store = remember(context) { UpdateStore(context.applicationContext) }
    var available by remember { mutableStateOf<Release?>(null) }
    var dismissed by rememberSaveable { mutableLongStateOf(0L) }

    LaunchedEffect(owner, store) {
        store.schedule()
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            if (model.page != Page.Library || !store.automatic) return@repeatOnLifecycle
            val update = try {
                store.check(store.source, onOpen = true)?.release
            } catch (_: IOException) {
                // A failed startup check should never interrupt the library or playback.
                store.cached?.takeIf(store::isReady)
            }
            available = update?.takeIf { it.available && model.page == Page.Library }
        }
    }

    val release = available ?: return
    if (!visible || release.versionCode == dismissed || !store.automatic || release != store.cached) return
    val focus = remember { FocusRequester() }
    val dismiss = { dismissed = release.versionCode }
    AlertDialog(
        onDismissRequest = dismiss,
        containerColor = Panel,
        shape = CardCorners,
        title = {
            Text(
                text = context.updateTitle(release, model.localInstalled),
                style = MaterialTheme.typography.titleLarge,
            )
        },
        text = {
            val message = if (store.isReady(release)) R.string.updates_ready else R.string.updates_prompt
            Text(stringResource(message))
        },
        dismissButton = {
            Action(stringResource(R.string.updates_later), dismiss, compact = true)
        },
        confirmButton = {
            if (LocalIsTv.current) {
                LaunchedEffect(Unit) { focus.requestFocus() }
            }
            Action(
                label = stringResource(R.string.page_updates),
                onClick = {
                    dismiss()
                    model.navigate(Page.Updates)
                },
                modifier = Modifier.focusRequester(focus),
                compact = true,
                primary = true,
            )
        },
    )
}
