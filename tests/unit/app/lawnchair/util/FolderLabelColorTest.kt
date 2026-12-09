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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FolderLabelColorTest {

    private val white = 0xFFFFFFFF.toInt()
    private val black = 0xFF000000.toInt()
    private val lightThemeLabel = 0xFF1F1F1F.toInt() // folder_text_color_light
    private val darkThemeLabel = 0xFFE3E3E3.toInt() // folder_text_color_dark

    @Test
    fun whiteBackgroundInDarkThemeGetsDarkLabel() {
        val label = pickFolderLabelColor(white, darkThemeLabel)
        assertEquals(black, label)
        assertTrue(contrastRatio(label, white) >= 4.5)
    }

    @Test
    fun blackBackgroundInLightThemeGetsLightLabel() {
        val label = pickFolderLabelColor(black, lightThemeLabel)
        assertEquals(white, label)
        assertTrue(contrastRatio(label, black) >= 4.5)
    }

    @Test
    fun readableThemeLabelIsKept() {
        assertEquals(lightThemeLabel, pickFolderLabelColor(white, lightThemeLabel))
        assertEquals(darkThemeLabel, pickFolderLabelColor(black, darkThemeLabel))
    }

    @Test
    fun defaultBackgroundKeepsThemeLabel() {
        assertEquals(lightThemeLabel, pickFolderLabelColor(0, lightThemeLabel))
        assertEquals(darkThemeLabel, pickFolderLabelColor(0, darkThemeLabel))
    }

    /** A recycled BubbleTextView is re-colored on every bind, so the result must not depend on history. */
    @Test
    fun recycledIconViewGetsFreshColorEachBind() {
        var label = pickFolderLabelColor(white, darkThemeLabel) // bound in a white folder
        assertEquals(black, label)
        label = pickFolderLabelColor(0, darkThemeLabel) // recycled into a default folder
        assertEquals(darkThemeLabel, label)
    }
}
