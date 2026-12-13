/*
 * Copyright (C) 2026 Marko Bosko, Mantra Productions
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 */

package dev.patrickgold.florisboard.dictate.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/**
 * The TYPE key's glyph (Marko, 13.12.2026: "make an icon at each of these windows ... which is a T, which means type, and
 * the arrow, so I can type any of them"): a bold T and an arrow going right, out of the box into the app. Drawn in one
 * stroke weight like the keyboard's own glyphs; tinted by the key (MaHostKey ink), so it takes the host colours.
 */
val MaTypeArrowIcon: ImageVector by lazy {
    val ink = SolidColor(Color.White)
    ImageVector.Builder(
        name = "MaTypeArrow", defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f,
    ).apply {
        // the T
        addPath(
            pathData = PathParser().parsePathString("M2.5,5 H12.5 M7.5,5 V19").toNodes(),
            stroke = ink, strokeLineWidth = 2.6f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
        )
        // the arrow
        addPath(
            pathData = PathParser().parsePathString("M12,14 H21.5 M18,10.5 L21.5,14 L18,17.5").toNodes(),
            stroke = ink, strokeLineWidth = 2.2f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
        )
    }.build()
}
