package org.crabplay.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.crabplay.LibraryModel
import org.crabplay.R

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Appearance(model: LibraryModel, showHeader: Boolean = true) {
    val themes = listOf(
        "dark" to R.string.theme_dark_short,
        "light" to R.string.theme_light_short,
        "system" to R.string.theme_system_short,
    )
    val selectedIndex = themes.indexOfFirst { it.first == model.theme }.coerceAtLeast(0)
    val currentFocus = FocusAccent.fromId(model.focusColor)
    val dark = LocalDarkTheme.current

    if (showHeader) {
        SectionHeader(R.string.appearance)
    }
    SurfaceGroup(padding = 4.dp) {
        Box(Modifier.padding(10.dp)) {
            SegmentedRow(
                labels = themes.map { stringResource(it.second) },
                selectedIndex = selectedIndex,
                onSelect = { index -> model.chooseTheme(themes[index].first) },
            )
        }
        GroupDivider(inset = 12.dp)
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.appearance_focus_color),
                    style = MaterialTheme.typography.titleMedium,
                    color = Ink,
                )
                Text(
                    text = stringResource(currentFocus.labelRes),
                    style = MaterialTheme.typography.labelLarge,
                    color = LocalFocusPalette.current.ring,
                )
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (preset in FocusAccent.entries) {
                    val selected = preset == currentFocus
                    val swatchPalette = preset.palette(dark)
                    val swatchFill = swatchPalette.ring
                    val checkTint = if (preset == FocusAccent.White && dark) {
                        Color(0xFF151C28)
                    } else if (dark) {
                        Color(0xFF0A1016)
                    } else {
                        Color(0xFFFAFBFD)
                    }
                    Row(
                        modifier = Modifier
                            .heightIn(min = if (LocalIsTv.current) 46.dp else 40.dp)
                            .semantics { this.selected = selected }
                            .pressable(
                                fill = if (selected) swatchPalette.surfaceFill else Control,
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(
                                    width = if (selected) 1.5.dp else 1.dp,
                                    color = if (selected) swatchFill else Hairline.copy(alpha = 0.7f),
                                ),
                                role = FocusRole.Surface,
                                onClick = { model.chooseFocusColor(preset.id) },
                            )
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(20.dp)
                                .clip(CircleShape)
                                .background(swatchFill)
                                .border(1.dp, Color.White.copy(alpha = if (dark) 0.3f else 0.5f), CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (selected) {
                                Icon(
                                    Icons.Default.Check,
                                    contentDescription = null,
                                    tint = checkTint,
                                    modifier = Modifier.size(13.dp),
                                )
                            }
                        }
                        Text(
                            text = stringResource(preset.labelRes),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            color = Ink,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
        GroupDivider(inset = 12.dp)
        ToggleOption(R.string.appearance_covers, model.showCovers, true, model::setCovers)
    }
}
