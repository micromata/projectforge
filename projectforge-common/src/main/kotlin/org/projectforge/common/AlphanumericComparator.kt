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

import java.text.Collator
import java.util.Locale

/**
 * Natural order of strings: runs of digits are compared by their numerical value, all other parts by the
 * [Collator] of the locale. So "item 2" comes before "item 10", and umlauts are sorted as usual for the locale.
 */
class AlphanumericComparator(locale: Locale = Locale.getDefault()) : Comparator<String> {
    private val collator: Collator = Collator.getInstance(locale)

    override fun compare(s1: String, s2: String): Int {
        var i1 = 0
        var i2 = 0
        while (i1 < s1.length && i2 < s2.length) {
            val end1 = chunkEnd(s1, i1)
            val end2 = chunkEnd(s2, i2)
            val result = if (s1[i1].isAsciiDigit() && s2[i2].isAsciiDigit()) {
                compareNumbers(s1.substring(i1, end1), s2.substring(i2, end2))
            } else {
                collator.compare(s1.substring(i1, end1), s2.substring(i2, end2))
            }
            if (result != 0) {
                return result
            }
            i1 = end1
            i2 = end2
        }
        // Equal so far: the shorter one first.
        return (s1.length - i1).compareTo(s2.length - i2)
    }

    /**
     * End (exclusive) of the run of digits or of non-digits starting at [start].
     */
    private fun chunkEnd(s: String, start: Int): Int {
        val digit = s[start].isAsciiDigit()
        var end = start + 1
        while (end < s.length && s[end].isAsciiDigit() == digit) {
            end++
        }
        return end
    }

    /**
     * Compares two runs of digits of any length without overflow: leading zeros are ignored, the longer number is
     * the greater one, numbers of the same length are compared digit by digit.
     */
    private fun compareNumbers(n1: String, n2: String): Int {
        val t1 = n1.trimStart('0')
        val t2 = n2.trimStart('0')
        if (t1.length != t2.length) {
            return t1.length.compareTo(t2.length)
        }
        val result = t1.compareTo(t2)
        // Same value ("7" and "007"): the one with fewer leading zeros first, for a stable order.
        return if (result != 0) result else n1.length.compareTo(n2.length)
    }
}

/** Only ASCII digits: other decimal digits (e.g. full width) would need their own zero handling. */
private fun Char.isAsciiDigit(): Boolean = this in '0'..'9'
