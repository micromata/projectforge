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

import de.micromata.merlin.word.templating.Variables

/**
 * Variables of a Word template that are known by several names, e.g. the German `Zwischensumme` and the
 * English `netSum`: a value put under a name is also put under each of its aliases, so a template may use any of
 * them, in placeholders (`${netSum}`) as in conditions (`{if isDiscount=true}`). The names are matched exactly,
 * as by merlin. Every way of adding a value does so ([put], [putFormatted], [putAll]).
 *
 * @param aliases The aliases by the name the code puts the value under.
 */
class TemplateVariables(private val aliases: Map<String, List<String>>) : Variables() {
    override fun put(variable: String, value: Any?) {
        aliasesOf(variable).forEach { super.put(it, value) }
    }

    override fun putFormatted(variable: String, value: String?) {
        aliasesOf(variable).forEach { super.putFormatted(it, value) }
    }

    override fun putAll(map: Map<out String, *>) {
        map.forEach { (variable, value) -> put(variable, value) }
    }

    /**
     * @return The given name and all of its aliases.
     */
    fun aliasesOf(variable: String): List<String> {
        return listOf(variable) + aliases[variable].orEmpty()
    }
}
