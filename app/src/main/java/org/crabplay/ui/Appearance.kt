package org.crabplay.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.crabplay.LibraryModel
import org.crabplay.R

@Composable
fun Appearance(model: LibraryModel) {
    val themes = listOf(
        "dark" to R.string.theme_dark_short,
        "light" to R.string.theme_light_short,
        "system" to R.string.theme_system_short,
    )
    val selectedIndex = themes.indexOfFirst { it.first == model.theme }.coerceAtLeast(0)

    SectionHeader(R.string.appearance)
    SurfaceGroup(padding = 4.dp) {
        Box(Modifier.padding(10.dp)) {
            SegmentedRow(
                labels = themes.map { stringResource(it.second) },
                selectedIndex = selectedIndex,
                onSelect = { index -> model.chooseTheme(themes[index].first) },
            )
        }
        GroupDivider(inset = 12.dp)
        ToggleOption(R.string.appearance_covers, model.showCovers, true, model::setCovers)
    }
}
