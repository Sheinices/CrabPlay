package org.crabplay.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.crabplay.R

@Composable
internal fun ServerSaveBar(
    form: ServerForm,
    busy: Boolean,
    showShortcut: Boolean,
    saveFocus: FocusRequester,
    optionsFocus: FocusRequester,
    onSave: () -> Unit,
) {
    val isTv = LocalIsTv.current
    val valid = form.valid
    val warning = when {
        !valid -> R.string.advanced_invalid
        form.draft.resetsStreams(form.settings) -> R.string.options_restart
        else -> null
    }
    val hint = warning ?: if (showShortcut) R.string.options_unsaved_tv else R.string.options_unsaved

    Column(Modifier.widthIn(max = if (isTv) 760.dp else 680.dp).fillMaxWidth()) {
        HorizontalDivider(color = Hairline)
        Row(
            Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(hint),
                modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodyMedium,
                color = if (valid) Ink else MaterialTheme.colorScheme.error,
            )
            Action(
                label = stringResource(if (isTv) R.string.options_save else R.string.save),
                onClick = onSave,
                modifier = Modifier
                    .focusRequester(saveFocus)
                    .onPreviewKeyEvent { event ->
                        val back = event.key == Key.DirectionLeft || event.key == Key.DirectionUp
                        isTv && event.type == KeyEventType.KeyDown && back &&
                            (optionsFocus.restoreFocusedChild() || optionsFocus.tryFocus())
                    },
                primary = true,
                enabled = valid && !busy,
                compact = true,
            )
        }
    }

    if (form.pendingExit == null) return
    AlertDialog(
        onDismissRequest = form::dismissPrompt,
        containerColor = Panel,
        shape = CardCorners,
        title = { Text(stringResource(R.string.options_unsaved), color = Ink) },
        text = { Text(stringResource(warning ?: R.string.options_unsaved_message), color = Soft) },
        confirmButton = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Action(
                    label = stringResource(R.string.save),
                    onClick = onSave,
                    modifier = Modifier.fillMaxWidth(),
                    primary = true,
                    enabled = valid && !busy,
                    compact = true,
                )
                Action(
                    label = stringResource(R.string.options_discard),
                    onClick = form::discardAndLeave,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !busy,
                    compact = true,
                )
                Action(
                    label = stringResource(R.string.cancel),
                    onClick = form::dismissPrompt,
                    modifier = Modifier.fillMaxWidth(),
                    compact = true,
                )
            }
        },
    )
}
