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

package org.projectforge.m_hub.contract

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RulesTest {
    @Test
    fun `ids follow section 3_1`() {
        assertTrue(Rules.validId("u-4711"))
        assertTrue(Rules.validId("Ä".repeat(64))) // 128 bytes
        assertFalse(Rules.validId("Ä".repeat(65)))
        assertFalse(Rules.validId(""))
        assertFalse(Rules.validId("a b"))
        assertFalse(Rules.validId("a b"))
        assertFalse(Rules.validId("a​b"))
        assertFalse(Rules.validId("a﻿"))
        assertFalse(Rules.validId("a\u0085"))
        assertFalse(Rules.validId("a�"))
        assertFalse(Rules.validId("a\uD800"))
    }

    @Test
    fun `texts follow section 3_1`() {
        assertTrue(Rules.validText(""))
        assertTrue(Rules.validText("Erika Mustermann 👩‍💻"))
        assertFalse(Rules.validText("a\u0007"))
        assertFalse(Rules.validText("a‮b"))
        assertFalse(Rules.validText("x".repeat(321)))
    }

    @Test
    fun `strict json`() {
        assertThrows(JsonFormatException::class.java) { StrictJson.parse("""{"a":1,"a":2}""".toByteArray()) }
        assertThrows(JsonFormatException::class.java) { StrictJson.parse("""{"a":1} x""".toByteArray()) }
        assertThrows(JsonFormatException::class.java) { StrictJson.parse(byteArrayOf(0x22, 0xC3.toByte(), 0x22)) }
        assertThrows(JsonFormatException::class.java) {
            StrictJson.parse("""[[[[[[[[[1]]]]]]]]]""".toByteArray(), StrictJson.TOKEN_MAX_DEPTH)
        }
        val obj = StrictJson.parseObject("""{"a":-0,"b":1.0,"c":7}""".toByteArray())
        assertThrows(ClaimException::class.java) { ClaimSet(obj.members).id("a") }
        assertThrows(ClaimException::class.java) { ClaimSet(obj.members).id("b") }
        assertEquals("7", ClaimSet(obj.members).id("c"))
    }

    @Test
    fun `contract header`() {
        assertTrue(ContractVersion.acceptsHeader(listOf("1.0")))
        assertTrue(ContractVersion.acceptsHeader(listOf("1.7")))
        assertFalse(ContractVersion.acceptsHeader(listOf("2.0")))
        assertFalse(ContractVersion.acceptsHeader(listOf("1.0", "1.0")))
        assertFalse(ContractVersion.acceptsHeader(listOf("01.0")))
        assertFalse(ContractVersion.acceptsHeader(emptyList()))
    }

    @Test
    fun `product values`() {
        val p = Product.PROJECTFORGE
        assertEquals("projectforge-launch+jwt", p.typ(Profile.LAUNCH))
        assertEquals("projectforge.provision", p.scopeClaim(Scope.PROVISION))
        assertEquals("projectforge_roles", p.rolesClaim)
        assertEquals("secevent+jwt", p.typ(Profile.EVENT))
    }
}
