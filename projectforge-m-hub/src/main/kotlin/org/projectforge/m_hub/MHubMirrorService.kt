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
import java.time.Duration
import java.time.Instant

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
     * The user of a launch (mode direct): created or updated from its claims, its memberships in the mirrored groups set
     * to the groups of the token, `PF_Admin` if it is a member of [adminGroupExternalId] (the only role managed then).
     * A user deleted or deactivated is refused.
     */
    fun mirrorUser(identity: Identity, adminGroupExternalId: String?): PFUserDO {
        val admin = adminGroupExternalId != null && identity.groups.any { it.id == adminGroupExternalId }
        val hubUser = HubUser(
            externalId = identity.subject, name = identity.name, email = identity.email, groups = identity.groups,
            roles = if (admin) setOf(ProjectForgeGroup.ADMIN_GROUP) else emptySet(),
        )
        // A launch never gives back what an event took away (contract 8.1): refused under the lock of the mirror, so
        // that a deactivation arriving at the same time isn't undone.
        val user = syncUser(hubUser, managedRoles = setOf(ProjectForgeGroup.ADMIN_GROUP), refuseInactive = true)
        if (user.deleted) throw MirrorRefusedException("user ${identity.subject} deleted")
        if (user.deactivated) throw MirrorRefusedException("user ${identity.subject} deactivated")
        return user
    }

    /**
     * The user [hubUser] of the Hub brought to ProjectForge (mode connector: the state the connector has of the Hub's
     * directory and its role mapping): created or updated, activated or deactivated, its memberships in the mirrored
     * groups and in the system groups of [managedRoles] set to those of [hubUser]. A deleted user stays deleted: it is
     * neither created nor changed again (contract 5.1); it is answered as it is.
     *
     * [asOf] is the time of the state of [hubUser] by the Hub's clock (a launch token: its `iat`; the connector's
     * events and refresh their time of the Hub): a push older than the last one taken with one of the user changes
     * nothing (the user is answered as it is), so a launch token issued before a change of the Hub never brings back
     * what the change took away (a group, a role, the activity). Only times of the Hub are compared: a push without
     * [asOf] is taken and leaves the order as it is. Older than [ORDER_WINDOW] (the times taken are kept so long) it
     * changes nothing either, and of a user unknown it is refused ([StalePushException]).
     */
    @Synchronized
    fun syncUser(
        hubUser: HubUser,
        managedRoles: Set<ProjectForgeGroup> = ROLES,
        refuseInactive: Boolean = false,
        asOf: Instant? = null,
    ): PFUserDO {
        if (asOf == null) return asHub { syncUserInternal(hubUser, managedRoles, refuseInactive) }
        val now = Instant.now()
        if (now.isAfter(pruned.plus(PRUNE_EVERY))) {
            pushed.entries.removeIf { it.value.isBefore(now.minus(ORDER_WINDOW)) }
            pruned = now
        }
        val last = pushed[hubUser.externalId]
        if (asOf.isBefore(now.minus(ORDER_WINDOW)) || (last != null && asOf.isBefore(last))) {
            log.info { "Hub user ${hubUser.externalId}: a push older than the last one taken, nothing changed." }
            return userDao.getUserByIdpExternalId(hubUser.externalId)
                ?: throw StalePushException("user ${hubUser.externalId}: a push too old")
        }
        val user = asHub { syncUserInternal(hubUser, managedRoles, refuseInactive) }
        pushed[hubUser.externalId] = asOf
        return user
    }

    /** The time (of the Hub) of the last push taken by user (its external id), for [ORDER_WINDOW]; by the monitor. */
    private val pushed = HashMap<String, Instant>()

    private var pruned = Instant.EPOCH

    private fun syncUserInternal(
        hubUser: HubUser,
        managedRoles: Set<ProjectForgeGroup>,
        refuseInactive: Boolean,
    ): PFUserDO {
        val existing = userDao.getUserByIdpExternalId(hubUser.externalId)
        if (existing != null && existing.deleted) return existing
        // refuseInactive: the user as it is, nothing changed (a launch of the mode direct).
        if (existing != null && existing.deactivated && refuseInactive) return existing
        val user = existing?.also { found ->
            var modified = copyClaims(hubUser, found)
            if (found.localUser) {
                found.localUser = false // a user of the Hub, never a local one
                modified = true
            }
            if (found.deactivated == hubUser.active) {
                found.deactivated = !hubUser.active
                modified = true
            }
            if (modified) userDao.update(found, checkAccess = false)
        } ?: createUser(hubUser)
        val desired = hubUser.groups.map { ensureGroup(it).id!! }.toMutableSet()
        val roleGroups = managedRoles.associateWith { groupDao.getByName(it.key) }
        hubUser.roles.filter { it in managedRoles }.forEach { role -> roleGroups[role]?.id?.let { desired.add(it) } }
        val managed = store.mirroredGroupIds() + roleGroups.values.mapNotNull { it?.id }
        val current = groupIdsOf(user.id!!).filter { it in managed }.toSet()
        val assign = desired - current
        val unassign = current - desired
        if (assign.isNotEmpty() || unassign.isNotEmpty()) {
            groupDao.assignGroupByIds(user, assign, unassign, checkManaged = false)
            log.info { "Hub user ${hubUser.externalId}: ${assign.size} groups assigned, ${unassign.size} unassigned." }
        }
        userGroupCache.setExpired()
        return userDao.find(user.id, checkAccess = false)!!
    }

    /** Deactivates the user of the Hub [externalId] (event user.deactivated); false if it isn't mirrored. */
    @Synchronized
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
     * Deletes the user of the Hub [externalId] (event user.deleted, contract 4.3): out of the groups of the Hub,
     * deactivated, name and email replaced by a pseudonym, marked deleted; its entries stay with the pseudonym.
     */
    @Synchronized
    fun deleteUser(externalId: String): Boolean = asHub { deleteUserInternal(externalId) }

    private fun deleteUserInternal(externalId: String): Boolean {
        val user = userDao.getUserByIdpExternalId(externalId) ?: return false
        if (user.deleted) return true
        // Out of every group the Hub manages (the mirrored and the system groups), then pseudonymized and deleted: a
        // deleted user is never active again (contract 5.1; syncUser leaves a deleted one as it is).
        val managed = store.mirroredGroupIds() + ROLES.mapNotNull { groupDao.getByName(it.key)?.id }
        val current = groupIdsOf(user.id!!).filter { it in managed }
        if (current.isNotEmpty()) groupDao.assignGroupByIds(user, emptyList(), current, checkManaged = false)
        user.deactivated = true
        user.firstname = "Deleted"
        user.lastname = "user ${externalId.take(8)}"
        user.email = null
        userDao.update(user, checkAccess = false)
        userDao.markAsDeleted(userDao.find(user.id, checkAccess = false)!!, checkAccess = false)
        userGroupCache.setExpired()
        log.info { "Hub user $externalId deleted (pseudonymized)." }
        return true
    }

    /** Removes the mirrored group [externalId] (event group.deleted): no members, marked deleted. */
    @Synchronized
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
    companion object {
        /** The system groups of ProjectForge, its roles towards the Hub (contract 5.3); `PF_Admin` the admin role. */
        val ROLES: Set<ProjectForgeGroup> = ProjectForgeGroup.entries.toSet()

        /**
         * How long the order of the pushes of a user is kept ([syncUser]): longer than a launch token lives (60 s at
         * most, contract 3.4) and than the connector takes from the token to its push.
         */
        val ORDER_WINDOW: Duration = Duration.ofMinutes(10)

        private val PRUNE_EVERY: Duration = Duration.ofMinutes(1)
    }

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

    private fun createUser(identity: HubUser): PFUserDO {
        val user = PFUserDO().also {
            it.username = uniqueUsername(identity)
            it.localUser = false
            it.idpExternalId = identity.externalId
            it.deactivated = !identity.active
        }
        copyClaims(identity, user)
        val id = userDao.insert(user, checkAccess = false)
        log.info { "Hub user ${identity.externalId} mirrored as user #$id '${user.username}'." }
        return userDao.find(id, checkAccess = false)!!
    }

    /** Name and email of the token (a name or email it leaves out keeps the mirrored one, contract 5.1). */
    private fun copyClaims(identity: HubUser, user: PFUserDO): Boolean {
        var modified = false
        if (identity.name.isNotBlank()) {
            val parts = identity.name.trim().split(Regex("\\s+"))
            val lastname = parts.last()
            val firstname = parts.dropLast(1).joinToString(" ").ifEmpty { null }
            if (user.firstname != firstname) { user.firstname = firstname; modified = true }
            if (user.lastname != lastname) { user.lastname = lastname; modified = true }
        } else if (user.lastname.isNullOrBlank()) {
            user.lastname = identity.externalId
            modified = true
        }
        if (identity.email.isNotBlank() && user.email != identity.email) {
            user.email = identity.email
            modified = true
        }
        return modified
    }

    private fun uniqueUsername(identity: HubUser): String {
        val base = identity.email.ifBlank { identity.externalId }.take(200)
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

/**
 * A user of the Hub as ProjectForge mirrors it: its external id (the Hub's id of the user in the tenant), name and
 * email, whether it is active, its groups and its roles (the system groups of ProjectForge the role mapping gives it).
 */
data class HubUser(
    val externalId: String,
    val name: String = "",
    val email: String = "",
    val active: Boolean = true,
    val groups: List<GroupRef> = emptyList(),
    val roles: Set<ProjectForgeGroup> = emptySet(),
)

/** The mirror refuses a user (deactivated or deleted at the Hub): no login. */
class MirrorRefusedException(message: String) : Exception(message)

/** A push of a user unknown, older than [MHubMirrorService.ORDER_WINDOW]: refused. */
class StalePushException(message: String) : Exception(message)
