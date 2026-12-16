// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Concat contributors

package app.concat.editor.ui.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * Mobile-only 24dp Lucide-style stroked glyphs kept separate from the
 * Slint-generated [ConcatIcons] so re-running icons_from_slint.py never
 * overwrites them.
 */
object MobileIcons {
    private fun stroked(name: String, pathData: String, weight: Float = 2f): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
            .addPath(
                pathData = addPathNodes(pathData),
                stroke = SolidColor(Color.Black),
                strokeLineWidth = weight,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
            .build()

    /** Standard overlapping right-angle crop frame. */
    val Crop: ImageVector by lazy {
        stroked("crop", "M6 2v14a2 2 0 0 0 2 2h14 M18 22V8a2 2 0 0 0-2-2H2")
    }

    /** Picture-in-picture: outer frame with inset overlay window. */
    val Pip: ImageVector by lazy {
        stroked("pip", "M21 9V6a2 2 0 0 0-2-2H5a2 2 0 0 0-2 2v12a2 2 0 0 0 2 2h5 M13 13h8a1 1 0 0 1 1 1v5a1 1 0 0 1-1 1h-8a1 1 0 0 1-1-1v-5a1 1 0 0 1 1-1z")
    }

    /** Bidirectional swap arrows for replacing source media. */
    val Replace: ImageVector by lazy {
        stroked("replace", "M16 3l4 4-4 4 M20 7H4 M8 21l-4-4 4-4 M4 17h16")
    }
}
