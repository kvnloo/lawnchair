/*
 * Copyright 2026, Lawnchair
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package app.lawnchair.util

import android.content.Context
import com.android.launcher3.R
import com.android.launcher3.util.Themes
import kotlin.math.pow

private const val MIN_LABEL_CONTRAST = 4.5
private const val WHITE = 0xFFFFFFFF.toInt()
private const val BLACK = 0xFF000000.toInt()

/** WCAG relative luminance of the RGB part of [argb]. */
private fun luminance(argb: Int): Double {
    fun channel(shift: Int): Double {
        val c = ((argb shr shift) and 0xFF) / 255.0
        return if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
    }
    return 0.2126 * channel(16) + 0.7152 * channel(8) + 0.0722 * channel(0)
}

/** WCAG contrast ratio between two colors, ignoring alpha. */
internal fun contrastRatio(a: Int, b: Int): Double {
    val la = luminance(a)
    val lb = luminance(b)
    return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
}

/**
 * Picks a folder icon label color readable on [background] (WCAG AA, 4.5:1).
 * Keeps [themeLabel] when no custom [background] (0) is set or it already contrasts enough,
 * otherwise uses whichever of white or black contrasts more.
 */
fun pickFolderLabelColor(background: Int, themeLabel: Int): Int {
    if (background == 0 || contrastRatio(themeLabel, background) >= MIN_LABEL_CONTRAST) return themeLabel
    return if (contrastRatio(WHITE, background) >= contrastRatio(BLACK, background)) WHITE else BLACK
}

/**
 * Label color for icons in an open workspace folder. Only an opaque custom background can clash
 * with the theme's label color; translucent ones blend with the wallpaper, so the theme wins.
 */
fun resolveFolderLabelColor(context: Context): Int {
    val opaqueCustom = if (getFolderBackgroundAlpha(context) == 0xFF) getCustomFolderColor(context) else 0
    return pickFolderLabelColor(opaqueCustom, Themes.getAttrColor(context, R.attr.folderTextColor))
}
