package org.crabplay.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import org.crabplay.R

/** D-pad navigation must not open the keyboard until the user chooses a value to edit. */
@Composable
internal fun TvNumberSetting(
    label: String,
    value: String,
    enabled: Boolean,
    keyboardType: KeyboardType,
    accepts: (String) -> Boolean,
    valid: (String) -> Boolean,
    error: String,
    placeholder: String = "",
    hint: String? = null,
    onChange: (String) -> Unit,
) {
    var editing by remember { mutableStateOf(false) }
    SettingRow(
        label = label,
        trailingText = value.ifEmpty { placeholder },
        enabled = enabled,
        onClick = { editing = true },
    )
    if (!editing) return

    val focus = remember { FocusRequester() }
    // TV keyboards can collapse a selection on startup. Show the previous number
    // as a hint so the first digit always starts a new value.
    var input by remember(value) { mutableStateOf("") }
    val allowed = valid(input)
    val invalid = input.isNotEmpty() && !allowed
    val automatic = input.isEmpty() && placeholder.isNotEmpty()
    fun accept() {
        if (allowed && enabled) {
            onChange(input)
            editing = false
        }
    }

    AlertDialog(
        onDismissRequest = { editing = false },
        containerColor = Panel,
        shape = CardCorners,
        title = { Text(label) },
        text = {
            val help = if (invalid) error else hint
            OutlinedTextField(
                value = input,
                onValueChange = { if (accepts(it)) input = it },
                modifier = Modifier.fillMaxWidth().focusRequester(focus).dpadTextField(input.isEmpty()),
                placeholder = {
                    Text(stringResource(R.string.options_current_value, value.ifEmpty { placeholder }))
                },
                supportingText = help?.let { { Text(it) } },
                isError = invalid,
                singleLine = true,
                shape = Corners,
                colors = appTextFieldColors(),
                keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { accept() }),
            )
            LaunchedEffect(focus) { focus.tryFocus() }
        },
        confirmButton = {
            Action(
                label = if (automatic) placeholder else stringResource(R.string.options_done),
                onClick = ::accept,
                enabled = enabled && allowed,
                primary = true,
                compact = true,
            )
        },
        dismissButton = {
            Action(stringResource(R.string.cancel), { editing = false }, compact = true)
        },
    )
}
