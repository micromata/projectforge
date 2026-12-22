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

package org.projectforge.idp.handler

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.projectforge.framework.persistence.user.entities.GroupDO
import org.projectforge.framework.persistence.user.entities.PFUserDO
import org.projectforge.idp.IdpAdminClient
import org.projectforge.idp.IdpConfig
import org.projectforge.idp.converter.IdpGroupConverter
import org.projectforge.idp.handler.IdpGroupSync.OrphanAction
import org.projectforge.idp.model.IdpGroup
import org.projectforge.idp.model.IdpUser

class IdpGroupSyncTest {
    /**
     * In-memory IdP: unique group names, an update with attributes replaces them (Authentik PATCH, Keycloak PUT).
     * [membersInList] false is like Keycloak (no members in getAllGroups()).
     */
    private class FakeIdp(val membersInList: Boolean = true) : IdpAdminClient {
        val groups = linkedMapOf<String, IdpGroup>()
        private var nextId = 1
        var created = 0
        val failUpdate = mutableSetOf<String>()
        val failMembers = mutableSetOf<String>()

        /** managed: pfId with pfManaged (created by this version); otherwise pfId only (older version). */
        fun add(name: String, pfId: Long?, vararg members: String, managed: Boolean = true, superuser: Boolean = false): String {
            val id = "g${nextId++}"
            val attrs = mutableMapOf("own" to listOf("value"))
            if (pfId != null) {
                attrs["pfId"] = listOf(pfId.toString())
                if (managed) attrs["pfManaged"] = listOf("true")
            }
            groups[id] = IdpGroup(id, name, attrs, members.toSet(), superuser)
            return id
        }

        fun byName(name: String) = groups.values.filter { it.name == name }
        fun members(id: String) = groups[id]!!.memberIds!!
        fun attr(id: String, key: String) = groups[id]!!.attributes?.get(key)?.single()

        override fun getAllGroups() = groups.values.map { if (membersInList) it else it.copy(memberIds = null) }
        override fun createGroup(group: IdpGroup): String {
            require(groups.values.none { it.name == group.name }) { "name '${group.name}' exists" }
            created++
            val id = "g${nextId++}"
            groups[id] = group.copy(id = id, memberIds = emptySet())
            return id
        }

        override fun updateGroup(groupId: String, group: IdpGroup) {
            if (groupId in failUpdate) throw IllegalStateException("update failed")
            require(groups.values.none { it.name == group.name && it.id != groupId }) { "name '${group.name}' exists" }
            val old = groups[groupId]!!
            groups[groupId] = old.copy(name = group.name ?: old.name, attributes = group.attributes ?: old.attributes)
        }

        override fun addUserToGroup(userId: String, groupId: String) {
            groups[groupId] = groups[groupId]!!.let { it.copy(memberIds = it.memberIds!! + userId) }
        }

        override fun removeUserFromGroup(userId: String, groupId: String) {
            groups[groupId] = groups[groupId]!!.let { it.copy(memberIds = it.memberIds!! - userId) }
        }

        override fun getGroupMembers(groupId: String): List<IdpUser> {
            if (groupId in failMembers) throw IllegalStateException("members failed")
            return members(groupId).map { IdpUser(id = it) }
        }

        override fun getGroup(groupId: String) = groups[groupId]!!
        override fun getAllUsers(): List<IdpUser> = throw UnsupportedOperationException()
        override fun getUserGroups(userId: String): List<IdpGroup> = throw UnsupportedOperationException()
        override fun getUserById(userId: String): IdpUser? = throw UnsupportedOperationException()
        override fun findUserByUsername(username: String): IdpUser? = throw UnsupportedOperationException()
        override fun createUser(user: IdpUser): String = throw UnsupportedOperationException()
        override fun updateUser(userId: String, user: IdpUser) = throw UnsupportedOperationException()
        override fun resetPassword(userId: String, password: CharArray) = throw UnsupportedOperationException()
        override fun isConfigured() = true
        override fun providerName() = "Fake"
    }

    private var idp = FakeIdp()
    private val config = IdpConfig()
    private val sync get() = IdpGroupSync(idp, IdpGroupConverter(config), config)

    private fun run(groups: List<GroupDO>, userIds: Map<String, String>) =
        sync.sync(groups, userIds, setOf("alice", "bob", "carol"))

    // IdP user ids are "u-<username>".
    private val idpUserIds = listOf("alice", "bob", "carol").associateWith { "u-$it" }

    private fun user(id: Long, username: String) = PFUserDO().also { it.id = id; it.username = username }
    private val alice = user(1, "alice")
    private val bob = user(2, "bob")

    private fun group(id: Long, name: String?, vararg users: PFUserDO, deleted: Boolean = false, local: Boolean = false) =
        GroupDO().also {
            it.id = id
            it.name = name
            it.deleted = deleted
            it.localGroup = local
            it.assignedUsers = users.toMutableSet()
        }

    @Test
    fun `renamed group keeps its id, members and attributes, no group of the old name is left`() {
        val id = idp.add("hub-operators", 10, "u-alice", "u-bob")
        val result = run(listOf(group(10, "hub-dev-operators", alice, bob)), idpUserIds)
        assertEquals("hub-dev-operators", idp.groups[id]!!.name)
        assertEquals(setOf("u-alice", "u-bob"), idp.members(id))
        assertTrue(idp.byName("hub-operators").isEmpty())
        assertEquals(1, idp.groups.size)
        assertEquals(0, idp.created)
        assertEquals(1, result.groups.updated)
        assertTrue(result.orphanGroups.isEmpty())
        assertEquals("value", idp.attr(id, "own")) // a rename doesn't touch the attributes
    }

    @Test
    fun `old group of a rename (same pfId) is emptied, the new one has the members`() {
        val oldId = idp.add("hub-operators", 10, "u-alice", "u-bob", "u-carol")
        val newId = idp.add("hub-dev-operators", 10, "u-alice")
        val result = run(listOf(group(10, "hub-dev-operators", alice, bob)), idpUserIds)
        assertEquals(emptySet<String>(), idp.members(oldId))
        assertEquals("hub-operators", idp.groups[oldId]!!.name) // kept, not deleted
        assertEquals(setOf("u-alice", "u-bob"), idp.members(newId))
        assertEquals(OrphanAction.EMPTIED, result.orphanGroups.single().action)
        assertEquals(3, result.orphanGroups.single().removedMembers)
        // Next run: nothing more to do, the empty orphan is only reported.
        val second = run(listOf(group(10, "hub-dev-operators", alice, bob)), idpUserIds)
        assertEquals(0, second.orphans.deleted)
        assertEquals(OrphanAction.EMPTY, second.orphanGroups.single().action)
    }

    @Test
    fun `groups of deleted, local and missing ProjectForge groups are emptied, other groups are kept`() {
        val deletedId = idp.add("deleted-group", 20, "u-alice")
        val localId = idp.add("local-group", 21, "u-bob")
        val missingId = idp.add("missing-group", 22, "u-carol")
        val keptId = idp.add("kept-group", 23, "u-alice")
        val namelessId = idp.add("nameless", 24, "u-alice")
        run(
            listOf(
                group(20, "deleted-group", alice, deleted = true),
                group(21, "local-group", bob, local = true),
                group(23, "kept-group", alice),
                group(24, null, alice), // active, but without a name: not an orphan
            ),
            idpUserIds,
        )
        assertEquals(emptySet<String>(), idp.members(deletedId))
        assertEquals(emptySet<String>(), idp.members(localId))
        assertEquals(emptySet<String>(), idp.members(missingId))
        assertEquals(setOf("u-alice"), idp.members(keptId))
        assertEquals(setOf("u-alice"), idp.members(namelessId))
        assertEquals(5, idp.groups.size) // nothing deleted
    }

    @Test
    fun `groups not created by ProjectForge are never emptied, renamed or given a marker`() {
        val adminsId = idp.add("authentik Admins", null, "u-carol")
        val sameNameId = idp.add("deleted-group", null, "u-alice") // name of a deleted ProjectForge group
        val byNameId = idp.add("team", null, "u-carol") // name of an active ProjectForge group: synced by name
        config.groupAttributes = mapOf("description" to "description")
        val team = group(30, "team", alice).also { it.description = "The team" }
        val result = run(listOf(group(20, "deleted-group", alice, deleted = true), team), idpUserIds)
        assertEquals(setOf("u-carol"), idp.members(adminsId))
        assertEquals(setOf("u-alice"), idp.members(sameNameId))
        assertEquals(setOf("u-alice"), idp.members(byNameId))
        assertNull(idp.attr(byNameId, "pfId"))
        assertNull(idp.attr(byNameId, "pfManaged"))
        assertEquals("The team", idp.attr(byNameId, "description"))
        assertEquals(0, idp.created)
        assertTrue(result.orphanGroups.isEmpty())
    }

    @Test
    fun `legacy groups (pfId without pfManaged) are only reported, adopted only if listed`() {
        // State in production: an older version created a second group on the rename, both with pfId only.
        val oldId = idp.add("hub-operators", 10, "u-alice", "u-carol", managed = false)
        val newId = idp.add("hub-dev-operators", 10, "u-alice", managed = false)
        // Foreign group of an active name, given a pfId by an older version, PF group renamed:
        val foreignId = idp.add("admins", 11, "u-carol", managed = false)
        val active = listOf(group(10, "hub-dev-operators", alice, bob), group(11, "admins-renamed", alice))
        val report = run(active, idpUserIds)
        assertEquals(setOf("u-alice", "u-carol"), idp.members(oldId)) // not emptied
        assertEquals(setOf("u-alice", "u-bob"), idp.members(newId)) // synced by name
        assertNull(idp.attr(newId, "pfManaged"))
        assertEquals("admins", idp.groups[foreignId]!!.name) // not renamed
        assertEquals(setOf("u-carol"), idp.members(foreignId))
        assertEquals(setOf(OrphanAction.UNCONFIRMED), report.orphanGroups.map { it.action }.toSet())

        config.adoptLegacyGroupIds = listOf(oldId, newId)
        val adopted = run(active, idpUserIds)
        assertEquals(emptySet<String>(), idp.members(oldId))
        assertEquals("true", idp.attr(newId, "pfManaged"))
        assertEquals("value", idp.attr(newId, "own")) // other attributes kept
        assertEquals(setOf("u-alice", "u-bob"), idp.members(newId))
        assertTrue(adopted.orphanGroups.any { it.id == oldId && it.action == OrphanAction.EMPTIED })
        // Not listed: untouched.
        assertEquals("admins", idp.groups[foreignId]!!.name)
        assertEquals(setOf("u-carol"), idp.members(foreignId))
        assertNull(idp.attr(foreignId, "pfManaged"))
    }

    @Test
    fun `group deleted and created anew with the same name takes over the managed group`() {
        val id = idp.add("dev", 9, "u-alice", "u-carol")
        val groups = listOf(group(9, "dev", alice, deleted = true), group(7, "dev", alice, bob))
        val result = run(groups, idpUserIds)
        assertEquals(setOf("u-alice", "u-bob"), idp.members(id))
        assertEquals("7", idp.attr(id, "pfId"))
        assertEquals("true", idp.attr(id, "pfManaged"))
        assertTrue(result.orphanGroups.isEmpty())
        assertEquals(0, idp.created)
        // Legacy group of a deleted PF group, not adopted: synced by name, no markers, not emptied.
        val legacyId = idp.add("ops", 5, "u-carol", managed = false)
        run(listOf(group(5, "ops", deleted = true), group(6, "ops", bob)), idpUserIds)
        assertEquals(setOf("u-bob"), idp.members(legacyId))
        assertEquals("5", idp.attr(legacyId, "pfId"))
        assertNull(idp.attr(legacyId, "pfManaged"))
    }

    @Test
    fun `groups not created by ProjectForge keep users of the IdP only, admin groups lose nobody`() {
        val otherId = idp.add("team", null, "u-carol", "u-svc")
        val adminId = idp.add("authentik Admins", null, "u-svc", "u-carol", superuser = true)
        run(listOf(group(1, "team", alice), group(2, "authentik Admins", alice)), idpUserIds)
        assertEquals(setOf("u-alice", "u-svc"), idp.members(otherId)) // carol (ProjectForge user) removed
        assertEquals(setOf("u-alice", "u-svc", "u-carol"), idp.members(adminId)) // only added
        val managedId = idp.add("managed", 3, "u-svc")
        run(listOf(group(3, "managed", alice)), idpUserIds)
        assertEquals(setOf("u-alice"), idp.members(managedId)) // owned by ProjectForge: all others removed
    }

    @Test
    fun `admin groups of the IdP are never emptied or renamed, even with pfId and adoption`() {
        val adminId = idp.add("admins", 12, "u-carol", superuser = true)
        config.adoptLegacyGroupIds = listOf(adminId)
        val result = run(listOf(group(12, "admins", alice, deleted = true), group(1, "other")), idpUserIds)
        assertEquals(setOf("u-carol"), idp.members(adminId))
        assertEquals(OrphanAction.PROTECTED, result.orphanGroups.single().action)
        run(listOf(group(12, "admins-renamed", alice)), idpUserIds)
        assertEquals("admins", idp.groups[adminId]!!.name)
    }

    @Test
    fun `new name taken by another group, no rename, the other group is untouched`() {
        val oldId = idp.add("hub-operators", 10, "u-alice", "u-carol")
        val otherId = idp.add("hub-dev-operators", null, "u-carol")
        val result = run(listOf(group(10, "hub-dev-operators", alice, bob)), idpUserIds)
        assertEquals("hub-operators", idp.groups[oldId]!!.name)
        assertEquals(setOf("u-alice", "u-bob"), idp.members(oldId))
        assertEquals(setOf("u-carol"), idp.members(otherId))
        assertEquals(1, result.groups.errors)
        assertTrue(result.orphanGroups.isEmpty())
    }

    @Test
    fun `several groups of one pfId and none of the name, nothing is renamed or emptied`() {
        val a = idp.add("a", 10, "u-alice")
        val b = idp.add("b", 10, "u-carol")
        val result = run(listOf(group(10, "c", alice)), idpUserIds)
        assertEquals(setOf("a", "b"), setOf(idp.groups[a]!!.name, idp.groups[b]!!.name))
        assertTrue(idp.members(a).isNotEmpty() && idp.members(b).isNotEmpty())
        assertTrue(result.orphanGroups.isEmpty())
        assertEquals(1, result.groups.errors)
    }

    @Test
    fun `failures don't make a group look orphaned or empty it`() {
        val renamedId = idp.add("old-name", 10, "u-alice")
        idp.failUpdate.add(renamedId)
        val orphanId = idp.add("orphan", 20, "u-bob")
        idp = FakeIdp(membersInList = false).also { fake ->
            idp.groups.forEach { (k, v) -> fake.groups[k] = v }
            fake.failUpdate.add(renamedId)
            fake.failMembers.add(orphanId)
        }
        val result = run(listOf(group(10, "new-name", alice)), idpUserIds)
        assertEquals(setOf("u-alice"), idp.members(renamedId))
        assertEquals(setOf("u-bob"), idp.members(orphanId))
        assertEquals(OrphanAction.ERROR, result.orphanGroups.single().action)
        assertEquals(1, result.groups.errors)
    }

    @Test
    fun `Keycloak like (no members in the list, PUT replaces attributes) keeps the markers`() {
        idp = FakeIdp(membersInList = false)
        config.groupAttributes = mapOf("description" to "description")
        val managedId = idp.add("team", 30, "u-carol")
        val legacyId = idp.add("legacy", 31, "u-carol", managed = false)
        val orphanId = idp.add("orphan", 32, "u-bob")
        val team = group(30, "team", alice).also { it.description = "Team" }
        val legacy = group(31, "legacy", alice).also { it.description = "Legacy" }
        run(listOf(team, legacy), idpUserIds)
        assertEquals(setOf("u-alice"), idp.members(managedId)) // members read from the IdP, carol removed
        assertEquals("true", idp.attr(managedId, "pfManaged"))
        assertEquals("30", idp.attr(managedId, "pfId"))
        assertEquals("Team", idp.attr(managedId, "description"))
        assertEquals("31", idp.attr(legacyId, "pfId")) // kept, nothing added
        assertNull(idp.attr(legacyId, "pfManaged"))
        assertEquals(emptySet<String>(), idp.members(orphanId))
    }

    @Test
    fun `new groups are created with pfId, pfManaged and members`() {
        run(listOf(group(40, "new-group", alice)), idpUserIds)
        val created = idp.byName("new-group").single()
        assertEquals("40", created.attributes!!["pfId"]!!.single())
        assertEquals("true", created.attributes!!["pfManaged"]!!.single())
        assertEquals(setOf("u-alice"), created.memberIds)
    }

    @Test
    fun `nothing is emptied without ProjectForge groups or above the threshold, but reported`() {
        val id = idp.add("some-group", 50, "u-alice")
        val noGroups = run(emptyList(), idpUserIds)
        assertEquals(setOf("u-alice"), idp.members(id))
        assertEquals(OrphanAction.REPORTED, noGroups.orphanGroups.single().action)

        config.maxOrphanGroupsPerRun = 2
        val ids = (51L..53L).map { idp.add("orphan-$it", it, "u-bob") }
        val active = listOf(group(50, "some-group", alice))
        val above = run(active, idpUserIds)
        ids.forEach { assertEquals(setOf("u-bob"), idp.members(it)) }
        assertEquals(3, above.orphanGroups.size)
        assertTrue(above.orphanGroups.all { it.action == OrphanAction.REPORTED })

        config.maxOrphanGroupsPerRun = 3
        run(active, idpUserIds)
        ids.forEach { assertEquals(emptySet<String>(), idp.members(it)) }
        assertEquals(setOf("u-alice"), idp.members(id))
        assertFalse(idp.groups.isEmpty())
    }
}
