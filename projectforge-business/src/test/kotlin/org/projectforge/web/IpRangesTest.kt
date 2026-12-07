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


package org.projectforge.web

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class IpRangesTest {
    @Test
    fun `hosts and CIDR ranges of IPv4 and IPv6`() {
        val result = IpRanges.parse("192.168.1.5, 10.0.0.0/8,2001:db8::/32 ,")
        assertTrue(result.invalidEntries.isEmpty())
        val ranges = result.ranges
        assertTrue(ranges.contains("192.168.1.5"))
        assertFalse(ranges.contains("192.168.1.6"))
        assertTrue(ranges.contains("10.1.2.3"))
        assertFalse(ranges.contains("11.0.0.1"))
        assertTrue(ranges.contains("2001:db8::1"))
        assertTrue(ranges.contains("[2001:db8:ffff::1]"))
        assertFalse(ranges.contains("2001:db9::1"))
        assertFalse(ranges.contains(null))
        assertFalse(ranges.contains("localhost"), "No host names, no dns lookup.")
    }

    @Test
    fun `invalid entries are reported, not silently dropped`() {
        val result = IpRanges.parse("1.2.3.4, example.org, 10.0.0.0/33, 1.2.3, ::1/129, 192.168.0.0/16")
        assertEquals(listOf("example.org", "10.0.0.0/33", "1.2.3", "::1/129"), result.invalidEntries)
        assertTrue(result.ranges.contains("192.168.10.10"))
        assertTrue(result.ranges.contains("1.2.3.4"))
    }

    @Test
    fun `empty definitions match nothing`() {
        assertTrue(IpRanges.parse(null).ranges.isEmpty)
        assertTrue(IpRanges.parse(" , ").ranges.isEmpty)
        assertFalse(IpRanges.parse("").ranges.contains("127.0.0.1"))
        assertTrue(IpRanges.parse("0.0.0.0/0").ranges.contains("8.8.8.8"), "/0 matches every IPv4 address.")
        assertFalse(IpRanges.parse("0.0.0.0/0").ranges.contains("::1"), "But no IPv6 address.")
    }

    @Test
    fun normalize() {
        assertEquals("1.2.3.4, 10.0.0.0/8", IpRanges.normalize(" 1.2.3.4 ,, 10.0.0.0/8 , "))
        assertNull(IpRanges.normalize(" , "))
        assertNull(IpRanges.normalize(null))
    }
}
