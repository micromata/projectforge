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

import io.github.oshai.kotlinlogging.KotlinLogging
import org.projectforge.business.user.GroupDao
import org.projectforge.business.user.ProjectForgeGroup
import org.projectforge.business.user.UserDao
import org.projectforge.business.user.UserGroupCache
import org.projectforge.framework.persistence.database.DatabaseService
import org.projectforge.framework.persistence.jpa.PfPersistenceService
import org.projectforge.framework.persistence.user.api.ThreadLocalUserContext
import org.projectforge.framework.persistence.user.api.UserContext
import org.projectforge.framework.persistence.user.entities.GroupDO
import org.projectforge.framework.persistence.user.entities.PFUserDO
import org.projectforge.m_hub.contract.GroupRef
import org.projectforge.m_hub.contract.Identity
import org.projectforge.m_hub.persistence.MHubStore
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.stereotype.Service

private val log = KotlinLogging.logger {}

/**
 * The mirror of the users and groups of the Hub (contract 5.1): a user by its external id (`PFUserDO.idpExternalId`,
 * the IdP sync is off in the Hub mode), a group by the mapping of [MHubStore]. The Hub is their master; the memberships
 * of a user in the mirrored groups and in `PF_Admin` are those the Hub gives (the members of the admin group of the
 * tenant are the admins, contract 4.4).
 */
@Service
class MHubMirrorService {
    @Autowired
    private lateinit var store: MHubStore

    @Autowired
    private lateinit var userDao: UserDao

    @Autowired
    private lateinit var groupDao: GroupDao

    @Autowired
    private lateinit var userGroupCache: UserGroupCache

    @Autowired
    private lateinit var persistenceService: PfPersistenceService

    /** The group of ProjectForge mirroring the group [ref] of the Hub, created or renamed. */
    @Synchronized
    fun ensureGroup(ref: GroupRef): GroupDO = asHub { ensureGroupInternal(ref) }

    private fun ensureGroupInternal(ref: GroupRef): GroupDO {
        val name = ref.name.ifBlank { "Hub group ${ref.id}" }
        store.findGroupByExternalId(ref.id)?.let { mapping ->
            val group = groupDao.find(mapping.groupId, checkAccess = false)
                ?: throw IllegalStateException("group #${mapping.groupId} of the Hub group ${ref.id} not found")
            if (group.name != name && group.name != uniqueGroupName(name, ref.id, group.id)) {
                group.name = uniqueGroupName(name, ref.id, group.id)
                groupDao.update(group, checkAccess = false)
            }
            return group
        }
        val group = GroupDO().also {
            it.name = uniqueGroupName(name, ref.id, null)
            it.localGroup = false
            it.description = "Mirrored from the Micromata Hub (id ${ref.id})."
        }
        val id = groupDao.insert(group, checkAccess = false)
        store.insertGroup(ref.id, id)
        log.info { "Hub group ${ref.id} mirrored as group #$id '${group.name}'." }
        return groupDao.find(id, checkAccess = false)!!
    }

    /**
     * The user of a launch (or an access token): created or updated from its claims, its memberships in the mirrored
     * groups set to the groups of the token, `PF_Admin` if it is a member of [adminGroupExternalId].
     */
    @Synchronized
    fun mirrorUser(identity: Identity, adminGroupExternalId: String?): PFUserDO = asHub { mirrorUserInternal(identity, adminGroupExternalId) }

    private fun mirrorUserInternal(identity: Identity, adminGroupExternalId: String?): PFUserDO {
        val user = userDao.getUserByIdpExternalId(identity.subject)?.also { existing ->
            if (existing.deleted) {
                // A deleted user is never active again (contract 5.1).
                throw MirrorRefusedException("user ${identity.subject} deleted")
            }
            if (copyClaims(identity, existing)) userDao.update(existing, checkAccess = false)
        } ?: createUser(identity)
        if (user.deactivated) throw MirrorRefusedException("user ${identity.subject} deactivated")
        val desired = identity.groups.map { ensureGroup(it).id!! }.toMutableSet()
        val admin = groupDao.getByName(ProjectForgeGroup.ADMIN_GROUP.key)
        val isAdmin = adminGroupExternalId != null && identity.groups.any { it.id == adminGroupExternalId }
        if (admin != null && isAdmin) desired.add(admin.id!!)
        val managed = store.mirroredGroupIds() + listOfNotNull(admin?.id)
        val current = groupIdsOf(user.id!!).filter { it in managed }.toSet()
        val assign = desired - current
        val unassign = current - desired
        if (assign.isNotEmpty() || unassign.isNotEmpty()) {
            groupDao.assignGroupByIds(user, assign, unassign)
            log.info { "Hub user ${identity.subject}: ${assign.size} groups assigned, ${unassign.size} unassigned." }
        }
        userGroupCache.setExpired()
        return userDao.find(user.id, checkAccess = false)!!
    }

    /** Deactivates the user of the Hub [externalId] (event user.deactivated); false if it isn't mirrored. */
    fun deactivateUser(externalId: String): Boolean = asHub { deactivateUserInternal(externalId) }

    private fun deactivateUserInternal(externalId: String): Boolean {
        val user = userDao.getUserByIdpExternalId(externalId) ?: return false
        if (!user.deactivated) {
            user.deactivated = true
            userDao.update(user, checkAccess = false)
            userGroupCache.setExpired()
            log.info { "Hub user $externalId deactivated." }
        }
        return true
    }

    /**
     * Deletes the user of the Hub [externalId] (event user.deleted, contract 4.3): deactivated, name and email
     * replaced by a pseudonym; its entries stay with the pseudonym.
     */
    fun deleteUser(externalId: String): Boolean = asHub { deleteUserInternal(externalId) }

    private fun deleteUserInternal(externalId: String): Boolean {
        val user = userDao.getUserByIdpExternalId(externalId) ?: return false
        user.deactivated = true
        user.firstname = "Deleted"
        user.lastname = "user ${externalId.take(8)}"
        user.email = null
        userDao.update(user, checkAccess = false)
        userGroupCache.setExpired()
        log.info { "Hub user $externalId deleted (pseudonymized)." }
        return true
    }

    /** Removes the mirrored group [externalId] (event group.deleted): no members, marked deleted. */
    fun deleteGroup(externalId: String): Boolean = asHub { deleteGroupInternal(externalId) }

    private fun deleteGroupInternal(externalId: String): Boolean {
        val mapping = store.findGroupByExternalId(externalId) ?: return false
        groupDao.find(mapping.groupId, checkAccess = false)?.let { group ->
            groupDao.setAssignedUsers(group, emptyList())
            groupDao.update(group, checkAccess = false)
            groupDao.markAsDeleted(group, checkAccess = false)
        }
        userGroupCache.setExpired()
        log.info { "Hub group $externalId deleted." }
        return true
    }

    /**
     * Runs [block] as the system admin pseudo user: the Hub isn't a user of ProjectForge, but writing the history of a
     * group assignment needs a logged-in user that isn't restricted (as E2ETestAccountsService). A context of the
     * thread is put back afterwards.
     */
    private fun <T> asHub(block: () -> T): T {
        val previous = ThreadLocalUserContext.userContext
        ThreadLocalUserContext.userContext =
            UserContext.__internalCreateWithSpecialUser(DatabaseService.__internalGetSystemAdminPseudoUser())
        try {
            return block()
        } finally {
            ThreadLocalUserContext.userContext = previous
        }
    }

    private fun createUser(identity: Identity): PFUserDO {
        val user = PFUserDO().also {
            it.username = uniqueUsername(identity)
            it.localUser = false
            it.idpExternalId = identity.subject
        }
        copyClaims(identity, user)
        val id = userDao.insert(user, checkAccess = false)
        log.info { "Hub user ${identity.subject} mirrored as user #$id '${user.username}'." }
        return userDao.find(id, checkAccess = false)!!
    }

    /** Name and email of the token (a name or email it leaves out keeps the mirrored one, contract 5.1). */
    private fun copyClaims(identity: Identity, user: PFUserDO): Boolean {
        var modified = false
        if (identity.name.isNotBlank()) {
            val parts = identity.name.trim().split(Regex("\\s+"))
            val lastname = parts.last()
            val firstname = parts.dropLast(1).joinToString(" ").ifEmpty { null }
            if (user.firstname != firstname) { user.firstname = firstname; modified = true }
            if (user.lastname != lastname) { user.lastname = lastname; modified = true }
        } else if (user.lastname.isNullOrBlank()) {
            user.lastname = identity.subject
            modified = true
        }
        if (identity.email.isNotBlank() && user.email != identity.email) {
            user.email = identity.email
            modified = true
        }
        return modified
    }

    private fun uniqueUsername(identity: Identity): String {
        val base = identity.email.ifBlank { identity.subject }.take(200)
        var name = base
        var n = 2
        while (userDao.getInternalByName(name) != null) {
            name = "$base-${n++}"
        }
        return name
    }

    private fun uniqueGroupName(name: String, externalId: String, ownId: Long?): String {
        val existing = groupDao.getByName(name)
        return if (existing == null || existing.id == ownId) name else "$name (Hub ${externalId.take(12)})"
    }

    private fun groupIdsOf(userId: Long): List<Long> = persistenceService.executeQuery(
        "select g.id from GroupDO g join g.assignedUsers u where u.id = :userId and g.deleted = false",
        Long::class.javaObjectType,
        Pair("userId", userId),
    )
}

/** The mirror refuses a user (deactivated or deleted at the Hub): no login. */
class MirrorRefusedException(message: String) : Exception(message)
