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

package org.projectforge.business.ldap

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.projectforge.framework.persistence.user.entities.GroupDO

class LdapOrphanedGroupsTest {
    private fun ldapGroup(cn: String, businessCategory: String?) = LdapGroup().also {
        it.commonName = cn
        it.businessCategory = businessCategory
    }

    private fun group(id: Long, deleted: Boolean = false) = GroupDO().also { it.id = id; it.deleted = deleted }

    @Test
    fun `only LDAP groups of ProjectForge without a ProjectForge group are orphans`() {
        val ldapGroups = listOf(
            ldapGroup("active", "pf-id-1"),
            ldapGroup("deleted", "pf-id-2"), // removed by the sync loop itself, not an orphan
            ldapGroup("gone", "pf-id-3"),
            ldapGroup("foreign", null), // not created by ProjectForge
            ldapGroup("foreign2", "other-3"),
            ldapGroup("invalid", "pf-id-abc"),
        )
        val orphans = LdapMasterLoginHandler.findOrphanedLdapGroups(ldapGroups, listOf(group(1), group(2, deleted = true)))
        assertEquals(listOf("gone"), orphans.map { it.commonName })
    }

    @Test
    fun `no orphans if all LDAP groups have a ProjectForge group`() {
        val ldapGroups = listOf(ldapGroup("a", "pf-id-1"), ldapGroup("b", "pf-id-2"))
        assertEquals(0, LdapMasterLoginHandler.findOrphanedLdapGroups(ldapGroups, listOf(group(1), group(2))).size)
    }
}
