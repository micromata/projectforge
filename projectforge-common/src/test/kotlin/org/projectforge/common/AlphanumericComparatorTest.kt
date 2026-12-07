/////////////////////////////////////////////////////////////////////////////
//
// Project ProjectForge Community Edition
//         www.projectforge.org
//
// Copyright (C) 2001-2026 Micromata GmbH, Germany (www.micromata.com)
//
// ProjectForge is dual-licensed.
//
// This community edition is free software; you can redistribute it and/or
// modify it under the terms of the GNU General Public License as published
// by the Free Software Foundation; version 3 of the License.
//
// This community edition is distributed in the hope that it will be useful,
// but WITHOUT ANY WARRANTY; without even the implied warranty of
// MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General
// Public License for more details.
//
// You should have received a copy of the GNU General Public License along
// with this program; if not, see http://www.gnu.org/licenses/.
//
/////////////////////////////////////////////////////////////////////////////

package org.projectforge.common

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.Locale

class AlphanumericComparatorTest {
    private val comparator = AlphanumericComparator(Locale.GERMAN)

    @Test
    fun `numbers are compared by value`() {
        assertEquals(
            listOf("item 1", "item 2", "item 10", "item 10a", "item 10b", "item 100"),
            listOf("item 100", "item 10b", "item 2", "item 10", "item 1", "item 10a").sortedWith(comparator),
        )
        assertEquals(listOf("1.2.9", "1.2.10", "1.10.1"), listOf("1.10.1", "1.2.10", "1.2.9").sortedWith(comparator))
    }

    @Test
    fun `text uses the collator of the locale`() {
        assertEquals(listOf("Apfel", "Äpfel", "Birne"), listOf("Birne", "Äpfel", "Apfel").sortedWith(comparator))
        assertTrue(comparator.compare("abc", "ABD") < 0)
    }

    @Test
    fun `edge cases`() {
        assertEquals(0, comparator.compare("", ""))
        assertTrue(comparator.compare("", "a") < 0)
        assertTrue(comparator.compare("a", "a1") < 0)
        assertTrue(comparator.compare("7", "007") < 0)
        assertTrue(comparator.compare("99999999999999999999", "100000000000000000000") < 0) // no overflow
        assertTrue(comparator.compare("2", "a") < 0)
        // Only ASCII digits are numbers: full width digits are compared as text.
        assertTrue(comparator.compare("item \uFF10\uFF17", "item \uFF18") < 0)
    }
}
