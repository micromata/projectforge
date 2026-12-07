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

package org.projectforge.menu

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.projectforge.business.user.UserGroupCache
import org.projectforge.framework.persistence.user.api.ThreadLocalUserContext
import org.projectforge.framework.persistence.user.api.UserContext
import org.projectforge.framework.persistence.user.entities.GroupDO
import org.projectforge.framework.persistence.user.entities.PFUserDO

class MenuVisibilityTest {
    @AfterEach
    fun clearUser() {
        ThreadLocalUserContext.clear()
    }

    private fun login(user: PFUserDO) {
        ThreadLocalUserContext.userContext = UserContext(user, nofresh = true) // No global UserGroupCache in this test.
    }

    private fun group(id: Long, name: String, deleted: Boolean = false) = GroupDO().also {
        it.id = id
        it.name = name
        it.deleted = deleted
    }

    private fun user(id: Long) = PFUserDO().also { it.id = id; it.username = "user$id" }

    @Test
    fun `splits group lists by comma and semicolon`() {
        Assertions.assertEquals(listOf("PF_Finance", "PF_HR", "42"), MenuVisibility.splitEntries(" PF_Finance, PF_HR;42 "))
        Assertions.assertEquals(listOf("ALL"), MenuVisibility.splitEntries("ALL"))
        Assertions.assertEquals(emptyList<String>(), MenuVisibility.splitEntries(" ,; "))
        Assertions.assertEquals(emptyList<String>(), MenuVisibility.splitEntries(null))
    }

    /**
     * On a fresh database the visibilities are created on start, before the setup creates the groups. A group
     * created afterwards must count after the next refresh of the cache, without a restart (the license plugin
     * was closed for everybody otherwise).
     */
    @Test
    fun `resolves a group created after the visibility`() {
        val member = user(1)
        val other = user(2)
        val cache = mock<UserGroupCache>()
        whenever(cache.allGroups).doReturn(emptyList()) // Fresh database, no groups yet.
        whenever(cache.getUserGroups(member)).doReturn(listOf(7L))
        whenever(cache.getUserGroups(other)).doReturn(listOf(8L))

        val visibility = MenuVisibility("licenseManagement", "PF_Admin", userGroupCacheSupplier = { cache })
        login(member)
        Assertions.assertFalse(visibility.isVisible(), "The group doesn't exist yet.")

        // The setup creates the groups, the cache is refreshed (a new collection of groups):
        whenever(cache.allGroups).doReturn(listOf(group(7, "PF_Admin"), group(8, "Others")))
        Assertions.assertTrue(visibility.isVisible(), "Member of the group created later.")
        Assertions.assertEquals(listOf(7L), visibility.allowedGroupIds)
        login(other)
        Assertions.assertFalse(visibility.isVisible(), "Not a member of the group.")
    }

    @Test
    fun `resolves again only after a refresh of the cache`() {
        val groups = mutableListOf(group(7, "PF_Admin"))
        val cache = mock<UserGroupCache>()
        whenever(cache.allGroups).doReturn(groups)
        val visibility = MenuVisibility("menu", "PF_Admin", userGroupCacheSupplier = { cache })
        Assertions.assertEquals(listOf(7L), visibility.allowedGroupIds)

        // The same collection means no refresh, so the result of the last lookup counts:
        groups[0] = group(9, "PF_Admin")
        Assertions.assertEquals(listOf(7L), visibility.allowedGroupIds)

        // A refresh replaces the collection:
        whenever(cache.allGroups).doReturn(listOf(group(9, "PF_Admin")))
        Assertions.assertEquals(listOf(9L), visibility.allowedGroupIds)
    }

    @Test
    fun `a deleted group of the same name doesn't hide the active one`() {
        val cache = mock<UserGroupCache>()
        whenever(cache.allGroups).doReturn(listOf(group(3, "PF_Finance", deleted = true), group(5, "PF_Finance")))
        Assertions.assertEquals(listOf(5L), MenuVisibility("byName", "PF_Finance", userGroupCacheSupplier = { cache }).allowedGroupIds)
        Assertions.assertEquals(emptyList<Long>(), MenuVisibility("deletedId", "3", userGroupCacheSupplier = { cache }).allowedGroupIds)
    }

    @Test
    fun `resolves group ids, numeric names, ALL and NONE`() {
        val member = user(1)
        val cache = mock<UserGroupCache>()
        whenever(cache.allGroups).doReturn(listOf(group(42, "Some"), group(315, "2024")))
        whenever(cache.getUserGroups(member)).doReturn(listOf(42L))
        login(member)

        Assertions.assertTrue(MenuVisibility("byId", "42", userGroupCacheSupplier = { cache }).isVisible())
        Assertions.assertFalse(MenuVisibility("unknownId", "43", userGroupCacheSupplier = { cache }).isVisible())
        Assertions.assertEquals(listOf(315L), MenuVisibility("numericName", "2024", userGroupCacheSupplier = { cache }).allowedGroupIds)
        Assertions.assertTrue(MenuVisibility("all", "ALL", userGroupCacheSupplier = { cache }).isVisible())
        Assertions.assertFalse(MenuVisibility("none", "NONE", userGroupCacheSupplier = { cache }).isVisible())
    }
}
