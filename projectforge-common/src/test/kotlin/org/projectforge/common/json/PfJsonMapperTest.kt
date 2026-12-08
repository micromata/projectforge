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

package org.projectforge.common.json

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class PfJsonMapperTest {
    @Test
    fun `nesting depth of Jackson 2`() {
        val json = "[".repeat(700) + "]".repeat(700) // Jackson 3 refuses more than 500 by default.
        val tree = PfJsonMapper.plain.readTree(json)
        assertEquals(json, PfJsonMapper.plain.writeValueAsString(tree))
        val tooDeep = "[".repeat(PfJsonMapper.MAX_NESTING_DEPTH + 1) + "]".repeat(PfJsonMapper.MAX_NESTING_DEPTH + 1)
        assertThrows(Exception::class.java) { PfJsonMapper.plain.readTree(tooDeep) }
    }

    @Test
    fun `defaults of Jackson 2`() {
        class Sample {
            var b: String? = "b"
            var a: String? = "a"
        }
        assertEquals("""{"b":"b","a":"a"}""", PfJsonMapper.plain.writeValueAsString(Sample()), "declaration order")
        assertEquals("""["SECONDS"]""", PfJsonMapper.plain.writeValueAsString(listOf(java.util.concurrent.TimeUnit.SECONDS)))
    }
}
