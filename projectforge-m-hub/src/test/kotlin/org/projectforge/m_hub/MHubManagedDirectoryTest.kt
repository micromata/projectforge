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

package org.projectforge.m_hub

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertDoesNotThrow
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.projectforge.business.test.AbstractTestBase
import org.projectforge.business.user.GroupDao
import org.projectforge.business.user.ProjectForgeGroup
import org.projectforge.business.user.TokenLoginPolicy
import org.projectforge.business.user.UserAuthenticationsDao
import org.projectforge.business.user.UserAuthenticationsService
import org.projectforge.business.user.UserDao
import org.projectforge.business.user.UserGroupCache
import org.projectforge.business.user.UserTokenType
import org.projectforge.framework.access.AccessException
import org.projectforge.framework.persistence.user.entities.GroupDO
import org.projectforge.framework.persistence.user.entities.PFUserDO
import org.projectforge.m_hub.contract.GroupRef
import org.springframework.beans.factory.annotation.Autowired
import java.util.UUID

/**
 * In the Hub mode the memberships of the system groups and the mirrored groups and the active state of the Hub's users
 * are the Hub's (contract 14.8): refused for an admin of ProjectForge, done by the mirror; ProjectForge's own groups
 * and local users stay its own; with the Hub mode off nothing is refused.
 */
class MHubManagedDirectoryTest : AbstractTestBase() {
    @Autowired
    private lateinit var service: MHubService

    @Autowired
    private lateinit var mirror: MHubMirrorService

    @Autowired
    private lateinit var groupDao: GroupDao

    @Autowired
    private lateinit var userDao: UserDao

    @Autowired
    private lateinit var userGroupCache: UserGroupCache

    @Autowired
    private lateinit var userAuthenticationsService: UserAuthenticationsService

    @Autowired
    private lateinit var userAuthenticationsDao: UserAuthenticationsDao

    @Autowired
    private lateinit var policy: MHubTokenLoginPolicy

    private val run = UUID.randomUUID().toString().take(8)

    @BeforeEach
    fun hubMode() {
        service.enableForTest({ enabled = true; mode = MHubConfig.Mode.CONNECTOR }, null)
    }

    @AfterEach
    fun hubModeOff() {
        service.enableForTest({ enabled = false }, null)
    }

    @Test
    fun `an admin of ProjectForge changes no membership of a managed group`() {
        val hubUser = mirror.syncUser(
            HubUser("u-ann-$run", "Ann A", "ann-$run@acme.example", groups = listOf(GroupRef("g-dev-$run", "Dev $run")),
                roles = setOf(ProjectForgeGroup.FINANCE_GROUP))
        )
        val mirrored = groupDao.getByName("Dev $run")!!
        val finance = groupDao.getByName(ProjectForgeGroup.FINANCE_GROUP.key)!!
        val local = GroupDO().also { it.name = "Local $run" }
        local.id = groupDao.insert(local, checkAccess = false)
        val other = newLocalUser("other-$run")
        logon(TEST_ADMIN_USER)
        userGroupCache.forceReload()

        for (group in listOf(mirrored, finance)) {
            assertThrows(AccessException::class.java, { groupDao.assignGroupByIds(other, listOf(group.id), null) }, "assign ${group.name}")
            assertThrows(AccessException::class.java, { groupDao.assignGroupByIds(hubUser, null, listOf(group.id)) }, "unassign ${group.name}")
        }
        userGroupCache.forceReload()
        assertTrue(userGroupCache.isUserMemberOfGroup(hubUser.id, mirrored.id))
        assertFalse(userGroupCache.isUserMemberOfGroup(other.id, finance.id))
        // A change only is refused: the managed group as it is passes (the user edit sends all its groups).
        assertDoesNotThrow { groupDao.assignGroupByIds(hubUser, listOf(mirrored.id), null) }
        // ProjectForge's own group stays its own.
        assertDoesNotThrow { groupDao.assignGroupByIds(other, listOf(local.id), null) }
        // The group edit: the members of a managed group refused, those of its own group taken.
        val edited = groupDao.find(mirrored.id)!!
        groupDao.setAssignedUsers(edited, listOf(other))
        assertThrows(AccessException::class.java) { groupDao.update(edited) }
        val ownEdited = groupDao.find(local.id)!!
        groupDao.setAssignedUsers(ownEdited, listOf(other, hubUser))
        assertDoesNotThrow { groupDao.update(ownEdited) }
        assertThrows(AccessException::class.java) { groupDao.markAsDeleted(groupDao.find(mirrored.id)!!) }
        // The mirror does what the Hub says.
        assertDoesNotThrow { groupDao.assignGroupByIds(other, listOf(finance.id), null, checkManaged = false) }
        // The Hub mode off: nothing managed.
        service.enableForTest({ enabled = false }, null)
        assertDoesNotThrow { groupDao.assignGroupByIds(other, null, listOf(finance.id)) }
    }

    @Test
    fun `an admin of ProjectForge doesn't deactivate or delete a user of the Hub`() {
        val hubUser = mirror.syncUser(HubUser("u-bob-$run", "Bob B", "bob-$run@acme.example"))
        val local = newLocalUser("local-$run")
        logon(TEST_ADMIN_USER)
        val deactivated = userDao.find(hubUser.id)!!.also { it.deactivated = true }
        assertThrows(AccessException::class.java) { userDao.update(deactivated) }
        assertFalse(userDao.find(hubUser.id, checkAccess = false)!!.deactivated)
        assertThrows(AccessException::class.java) { userDao.markAsDeleted(userDao.find(hubUser.id)!!) }
        // Another change of a user of the Hub is taken.
        val renamed = userDao.find(hubUser.id)!!.also { it.description = "a note $run" }
        assertDoesNotThrow { userDao.update(renamed) }
        // A local user stays ProjectForge's.
        val localDeactivated = userDao.find(local.id)!!.also { it.deactivated = true }
        assertDoesNotThrow { userDao.update(localDeactivated) }
        assertTrue(userDao.find(local.id, checkAccess = false)!!.deactivated)
        // Not by making it a local user first, nor by the deleted flag of an update.
        assertThrows(AccessException::class.java) { userDao.update(userDao.find(hubUser.id)!!.also { it.localUser = true }) }
        assertThrows(AccessException::class.java) { userDao.update(userDao.find(hubUser.id)!!.also { it.deleted = true }) }
        assertFalse(userDao.find(hubUser.id, checkAccess = false)!!.localUser)
        // The mirror does what the Hub says, and a user of the Hub is never local.
        assertEquals(true, mirror.syncUser(HubUser("u-bob-$run", "Bob B", "bob-$run@acme.example", active = false)).deactivated)
        persistenceService.runInTransaction { it.executeUpdate("update PFUserDO set localUser = true where id = ${hubUser.id}") }
        assertFalse(mirror.syncUser(HubUser("u-bob-$run", "Bob B", "bob-$run@acme.example")).localUser)
        // A user the Hub deleted isn't undeleted here.
        assertTrue(mirror.deleteUser("u-bob-$run"))
        assertThrows(AccessException::class.java) { userDao.undelete(userDao.find(hubUser.id, checkAccess = false)!!) }
    }

    @Test
    fun `a managed group keeps its deleted flag, and its history is readable`() {
        mirror.syncUser(HubUser("u-dan-$run", "Dan D", "dan-$run@acme.example", groups = listOf(GroupRef("g-ops-$run", "Ops $run"))))
        val group = groupDao.getByName("Ops $run")!!
        logon(TEST_ADMIN_USER)
        val found = groupDao.find(group.id)!!
        assertTrue(groupDao.hasLoggedInUserUpdateAccess(found, found, false), "the same object: no lazy members read")
        assertThrows(AccessException::class.java) { groupDao.update(groupDao.find(group.id)!!.also { it.deleted = true }) }
        assertThrows(AccessException::class.java) { groupDao.update(groupDao.find(group.id)!!.also { it.name = "Renamed $run" }) }
        assertEquals("Ops $run", groupDao.find(group.id, checkAccess = false)!!.name, "the name is the Hub's")
        assertTrue(mirror.deleteGroup("g-ops-$run"))
        assertThrows(AccessException::class.java) { groupDao.undelete(groupDao.find(group.id, checkAccess = false)!!) }
    }

    @Test
    fun `tokens log in a user of the Hub, never a local user, never by the token of the REST clients`() {
        val hubUser = mirror.syncUser(HubUser("u-cid-$run", "Cid C", "cid-$run@acme.example"))
        val local = newLocalUser("tok-$run")
        val request = org.springframework.mock.web.MockHttpServletRequest()
        fun login(user: PFUserDO, type: UserTokenType): PFUserDO? =
            userAuthenticationsService.getUserByToken(request, user.id!!, type, userAuthenticationsDao.internalGetToken(user.id!!, type))
        assertEquals(hubUser.id, login(hubUser, UserTokenType.CALENDAR_REST)?.id)
        assertEquals(hubUser.id, login(hubUser, UserTokenType.DAV_TOKEN)?.id)
        assertEquals(null, login(hubUser, UserTokenType.REST_CLIENT), "the token of the old REST clients")
        assertEquals(null, login(local, UserTokenType.CALENDAR_REST), "a local user in the mode connector")
        assertFalse(policy.allows(local, TokenLoginPolicy.API_KEY))
        assertTrue(policy.allows(hubUser, TokenLoginPolicy.APP))
        service.enableForTest({ mode = MHubConfig.Mode.DIRECT }, null)
        assertEquals(local.id, login(local, UserTokenType.CALENDAR_REST)?.id, "the mode direct (the proof of concept)")
        service.enableForTest({ enabled = false }, null)
        assertEquals(hubUser.id, login(hubUser, UserTokenType.REST_CLIENT)?.id, "the Hub mode off")
    }

    private fun newLocalUser(name: String): PFUserDO {
        val user = PFUserDO().also {
            it.username = name
            it.firstname = name
            it.lastname = "Local"
            it.localUser = true
        }
        user.id = userDao.insert(user, checkAccess = false)
        userGroupCache.forceReload()
        return userDao.find(user.id, checkAccess = false)!!
    }
}
