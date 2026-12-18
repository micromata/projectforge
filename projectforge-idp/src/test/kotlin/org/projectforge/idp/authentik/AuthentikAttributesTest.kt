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

package org.projectforge.idp.authentik

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class AuthentikAttributesTest {
    @Test
    fun `unchanged values are sent as stored, changed ones as string, missing keys are removed`() {
        val raw = mapOf<String, Any?>(
            "list" to listOf("a", "b"),
            "number" to 42,
            "nested" to mapOf("k" to "v"),
            "flag" to true,
            "description" to "old",
            "removed" to "x",
        )
        val desired = raw.filterKeys { it != "removed" }.mapValues { AuthentikAdminClient.attributeValues(it.value) } +
            ("description" to listOf("new")) + ("pfManaged" to listOf("true"))
        val result = AuthentikAdminClient.mergeRawAttributes(raw, desired)
        assertEquals(listOf("a", "b"), result["list"])
        assertEquals(42, result["number"])
        assertEquals(mapOf("k" to "v"), result["nested"])
        assertEquals(true, result["flag"])
        assertEquals("new", result["description"])
        assertEquals("true", result["pfManaged"])
        assertEquals(false, result.containsKey("removed"))
    }
}
