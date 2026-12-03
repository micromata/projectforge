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

package org.projectforge.business.office

import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test

class TemplateVariablesTest {
    @Test
    fun valueIsPutUnderAllAliasesTest() {
        val variables = TemplateVariables(mapOf("Zwischensumme" to listOf("netSum", "Nettosumme")))
        variables.put("Zwischensumme", "100,00")
        variables.put("Typ", "Rechnung")
        listOf("Zwischensumme", "netSum", "Nettosumme").forEach {
            Assertions.assertTrue(variables.contains(it), it)
            Assertions.assertEquals("100,00", variables.get(it), it)
        }
        Assertions.assertEquals("Rechnung", variables.get("Typ"), "A name without aliases works as before.")
        Assertions.assertFalse(variables.contains("netsum"), "Names are matched exactly.")
        Assertions.assertEquals(listOf("Typ"), variables.aliasesOf("Typ"))
    }

    @Test
    fun putAllAndPutFormattedUseAliasesTest() {
        val variables = TemplateVariables(mapOf("Zwischensumme" to listOf("netSum"), "MwSt" to listOf("vatAmount")))
        variables.putAll(mapOf("Zwischensumme" to "100,00"))
        variables.putFormatted("MwSt", "19,00")
        Assertions.assertEquals("100,00", variables.get("netSum"))
        Assertions.assertEquals("19,00", variables.getFormatted("vatAmount"))
    }
}
