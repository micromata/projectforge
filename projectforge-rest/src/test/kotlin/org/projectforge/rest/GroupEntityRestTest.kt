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


package org.projectforge.rest

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.projectforge.business.ldap.GroupDOConverter
import org.projectforge.business.ldap.LdapGroupValues
import org.projectforge.business.test.AbstractTestBase
import org.projectforge.business.user.GroupDao
import org.projectforge.framework.persistence.user.entities.GroupDO
import org.projectforge.rest.dto.Group
import org.projectforge.rest.dto.PostData
import org.springframework.beans.factory.annotation.Autowired

class GroupEntityRestTest : AbstractTestBase() {
    @Autowired
    private lateinit var groupEntityRest: GroupEntityRest

    @Autowired
    private lateinit var groupDOConverter: GroupDOConverter

    @Autowired
    private lateinit var groupDao: GroupDao

    @Test
    fun `the gid must be a posix gid`() {
        logon(TEST_ADMIN_USER)
        listOf(0, -1, 65536).forEach { gid ->
            val errors = groupEntityRest.validate(GroupDO(), PostData(Group(name = "GroupEntityRestTest-$gid").also {
                it.gidNumber = gid
            }, watchFieldsTriggered = null, serverData = null))
            assertEquals(listOf("gidNumber"), errors?.map { it.fieldId }, "gid $gid")
        }
    }

    @Test
    fun `a save keeps the stored ldap values and ignores posted ones`() {
        logon(TEST_ADMIN_USER)
        val xml = groupDOConverter.getLdapValuesAsXml(LdapGroupValues().setGidNumber(4711))
        val id = groupDao.insert(GroupDO().also { it.name = "GroupEntityRestTest-keep"; it.ldapValues = xml })
        // Posted xml (here a class outside the allowlist of the XmlObjectReader) never reaches the parser or the DB:
        val posted = "<java.lang.ProcessBuilder/>"
        val dto = Group(id = id, name = "GroupEntityRestTest-keep").also { it.ldapValues = posted }
        assertEquals(xml, groupEntityRest.transformForDB(dto).ldapValues)

        dto.gidNumber = 4712
        val values = groupDOConverter.readLdapGroupValues(groupEntityRest.transformForDB(dto).ldapValues)
        assertEquals(4712, values?.gidNumber)

        // A new group has no stored values; posted ones are dropped.
        val newDto = Group(name = "GroupEntityRestTest-new").also { it.ldapValues = xml }
        assertNull(groupEntityRest.transformForDB(newDto).ldapValues)
    }

    @Test
    fun `a copy drops the gid of its original`() {
        val dto = Group(id = 1, name = "GroupEntityRestTest-clone").also {
            it.gidNumber = 4711
            it.ldapValues = "<ldapConfig gidNumber=\"4711\"/>"
        }
        groupEntityRest.prepareClone(dto)
        assertNull(dto.gidNumber)
        assertNull(dto.ldapValues)
    }

    @Test
    fun `the members of a group are shown only to whom may see the group`() {
        val groupId = getGroupId("group1")
        val names = listOf(getUser("user1").displayName, getUser("user2").displayName)
            .sortedWith(String.CASE_INSENSITIVE_ORDER)

        logon(TEST_USER) // No member of group1.
        groupEntityRest.members(groupId).let {
            assertFalse(it.visible)
            assertTrue(it.members.isEmpty())
        }

        logon("user1") // A member.
        assertEquals(names, groupEntityRest.members(groupId).members.map { it.displayName })

        logon(TEST_ADMIN_USER)
        groupEntityRest.members(groupId).let {
            assertTrue(it.visible)
            assertEquals(names, it.members.map { member -> member.displayName })
        }
    }

    @Test
    fun `an unknown group answers as a hidden one`() {
        logon(TEST_ADMIN_USER)
        assertFalse(groupEntityRest.members(-4711).visible)
    }
}
