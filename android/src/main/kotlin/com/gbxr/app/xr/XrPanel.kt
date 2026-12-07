package com.gbxr.app.xr

import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.xr.compose.spatial.Subspace
import androidx.xr.compose.subspace.SpatialPanel
import androidx.xr.compose.subspace.layout.SubspaceModifier
import androidx.xr.compose.subspace.layout.height
import androidx.xr.compose.subspace.layout.movable
import androidx.xr.compose.subspace.layout.width

/**
 * Floating crew panel for see-through glasses.
 *
 * Aura's optics are about a 70° field of view, so the old 900×1100dp portrait
 * panel was larger than the view. 700×800dp is the default. Pass [width] and
 * [height] to change it (the debug settings screen does).
 *
 * Black is transparent on an additive display. The panel content uses
 * [com.gbxr.app.ui.AuraTheme]: a light field and dark lettering, not a black
 * slab. Dark avatar outfits still look faint, because the display cannot
 * paint darkness.
 */
object AuraPanel {
    const val DEFAULT_WIDTH_DP = 700
    const val DEFAULT_HEIGHT_DP = 800
}

@Composable
fun XrPanel(
    content: @Composable () -> Unit,
    width: Dp = AuraPanel.DEFAULT_WIDTH_DP.dp,
    height: Dp = AuraPanel.DEFAULT_HEIGHT_DP.dp,
) {
    Subspace {
        SpatialPanel(SubspaceModifier.width(width).height(height).movable()) {
            content()
        }
    }
}
