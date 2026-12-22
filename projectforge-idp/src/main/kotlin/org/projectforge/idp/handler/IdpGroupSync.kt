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

import io.github.oshai.kotlinlogging.KotlinLogging
import org.projectforge.framework.integration.SyncCounts
import org.projectforge.framework.persistence.user.entities.GroupDO
import org.projectforge.idp.IdpAdminClient
import org.projectforge.idp.IdpConfig
import org.projectforge.idp.converter.IdpGroupConverter
import org.projectforge.idp.model.IdpGroup

private val log = KotlinLogging.logger {}

/**
 * Pushes the groups of ProjectForge and their members to the IdP (part of [IdpMasterLoginHandler]).
 *
 * A group of the IdP counts as created by ProjectForge ("managed") only if it carries the attributes [PF_ID_ATTRIBUTE]
 * and [PF_MANAGED_ATTRIBUTE], which only [IdpAdminClient.createGroup] of this sync writes. Groups with pfId only
 * ("legacy") were written by older versions, which also put pfId onto groups of the IdP of the same name; they count as
 * managed only if listed in [IdpConfig.adoptLegacyGroupIds] (and get pfManaged then). Admin groups of the IdP
 * ([IdpGroup.superuser]) never count as managed.
 *
 * - A managed group is matched by its pfId. If its name differs from the name of the ProjectForge group, it is renamed
 *   (same id in the IdP, so bindings of applications to it are kept), unless the name is taken by another group (error).
 * - Other groups are matched by name: their members (and configured attributes) are synced while a ProjectForge group
 *   of that name exists, but only users of ProjectForge are removed, and from admin groups none. They are never renamed
 *   or emptied, and no pfId or pfManaged is added. A managed group of a no longer active ProjectForge group is taken
 *   over by an active group of its name (e.g. a group deleted and created anew).
 * - Orphaned managed groups (the ProjectForge group is deleted, local or missing, or the old group of a rename) are
 *   emptied: all members are removed, the group is never deleted. Safeguards: nothing is emptied if the list of
 *   ProjectForge groups is empty (e.g. failed to load) or if more than [IdpConfig.maxOrphanGroupsPerRun] groups would be
 *   emptied in one run (then they are only reported). Orphaned legacy and admin groups are only reported.
 */
open class IdpGroupSync(
    private val idpAdminClient: IdpAdminClient,
    private val idpGroupConverter: IdpGroupConverter,
    private val idpConfig: IdpConfig,
) {
    enum class OrphanAction {
        /** All members removed. */
        EMPTIED,

        /** Already without members. */
        EMPTY,

        /** Safeguard (no ProjectForge groups or too many in one run): only reported. */
        REPORTED,

        /** pfId without pfManaged (older versions), not listed in adoptLegacyGroupIds: only reported. */
        UNCONFIRMED,

        /** Admin group of the IdP: only reported. */
        PROTECTED,

        /** Members couldn't be fetched or removed. */
        ERROR,
    }

    /**
     * An orphaned group of the IdP (has a pfId, not used by an active ProjectForge group).
     * @param memberCount Number of members before, -1 if unknown.
     */
    data class OrphanGroup(
        val id: String,
        val name: String?,
        val pfId: Long,
        val reason: String,
        val memberCount: Int,
        val action: OrphanAction,
        val removedMembers: Int = 0,
    )

    class Result(
        val groups: SyncCounts,
        val memberships: SyncCounts,
        /** Counts of the orphaned groups: deleted = emptied, unchanged = empty or only reported. */
        val orphans: SyncCounts,
        val orphanGroups: List<OrphanGroup>,
    )

    /**
     * @param groups All groups of ProjectForge, including deleted and local ones.
     * @param idpUserIdByUsername Ids of the users in the IdP by username (users already synced).
     * @param pfUsernames Usernames of all users of ProjectForge (also deleted ones): only these are removed from groups
     * not created by ProjectForge.
     */
    fun sync(groups: Collection<GroupDO>, idpUserIdByUsername: Map<String, String>, pfUsernames: Set<String>): Result {
        val providerName = idpAdminClient.providerName()
        val idpGroups = idpAdminClient.getAllGroups().filter { it.id != null }
        val idpGroupByName = idpGroups.filter { it.name != null }.associateBy { it.name!! }
        val idpGroupsByPfId = idpGroups.mapNotNull { g -> pfIdOf(g)?.let { it to g } }
            .groupBy({ it.first }, { it.second })
        // Cache memberIds from the already-fetched groups to avoid per-group API calls during membership sync.
        val idpGroupMemberIds = mutableMapOf<String, Set<String>>()
        idpGroups.forEach { g -> if (g.memberIds != null) idpGroupMemberIds[g.id!!] = g.memberIds }
        val activeGroups = groups.filter { it.id != null && it.name != null && !it.deleted && !it.localGroup }

        // IdP group (id) of every active ProjectForge group (id):
        val idpGroupIdByPfId = mutableMapOf<Long, String>()
        // IdP groups used by an active ProjectForge group (never orphans):
        val usedIdpGroupIds = mutableSetOf<String>()
        val counts = SyncCounts()
        val syncGroupAttributes = idpConfig.groupAttributes.isNotEmpty()

        // Removal of members per IdP group: managed groups are owned by ProjectForge (all members not in the
        // ProjectForge group are removed), admin groups get members only added, other groups lose only ProjectForge users.
        val kindByIdpGroupId = mutableMapOf<String, GroupKind>()
        // The ProjectForge group (id) using an IdP group (id), for messages:
        val usedByPfId = mutableMapOf<String, Long>()
        // Pass 1: managed groups, matched by pfId.
        val unresolved = mutableListOf<GroupDO>()
        for (group in activeGroups) {
            val pfId = group.id!!
            val groupName = group.name!!
            val candidates = idpGroupsByPfId[pfId].orEmpty().filter { isManaged(it) }
            if (candidates.isEmpty()) {
                unresolved.add(group)
                continue
            }
            try {
                val nameMatch = candidates.firstOrNull { it.name == groupName }
                val managed = nameMatch ?: candidates.maxWith(
                    compareBy<IdpGroup> { it.memberIds?.size ?: 0 }.thenBy { it.id })
                // Mark them used first: a failure below must not make them look orphaned.
                usedIdpGroupIds.add(managed.id!!)
                usedByPfId[managed.id] = pfId
                idpGroupIdByPfId[pfId] = managed.id
                kindByIdpGroupId[managed.id] = GroupKind.MANAGED
                var newName: String? = null
                if (nameMatch == null && candidates.size > 1) {
                    // Which one is the renamed group isn't known: no rename, nothing of them is emptied.
                    candidates.forEach { usedIdpGroupIds.add(it.id!!); usedByPfId[it.id] = pfId }
                    log.error { "Several $providerName groups of the ProjectForge group '$groupName' (pfId=$pfId), " +
                        "none of this name: ${candidates.joinToString { "'${it.name}' (id=${it.id})" }}. Not " +
                        "renamed, members are synced to '${managed.name}'. Please clean up in $providerName." }
                    counts.errors++
                } else if (nameMatch == null) {
                    // Renamed in ProjectForge.
                    val other = idpGroupByName[groupName]
                    if (other == null) {
                        newName = groupName
                    } else {
                        log.error { "$providerName group '${managed.name}' (pfId=$pfId) can't be renamed to " +
                            "'$groupName': another $providerName group of this name exists (id=${other.id}, " +
                            "pfId=${pfIdOf(other)}), it isn't changed. Members are synced to '${managed.name}'." }
                        counts.errors++
                    }
                }
                val desired = withMarkers(idpGroupConverter.toIdpGroup(group))
                // Adopted legacy group (pfId without pfManaged, listed in adoptLegacyGroupIds): pfManaged is written.
                val adopt = !isMarked(managed)
                val attributesChanged = adopt || (syncGroupAttributes && isGroupChanged(groupName, desired, managed))
                if (newName != null || attributesChanged) {
                    idpAdminClient.updateGroup(
                        managed.id,
                        IdpGroup(
                            id = managed.id,
                            name = newName ?: managed.name,
                            // null: the attributes aren't touched by a rename only.
                            attributes = if (attributesChanged) mergeAttributes(managed, desired) else null,
                        ),
                    )
                    if (newName != null) {
                        log.info { "Renamed $providerName group '${managed.name}' to '$newName' (pfId=$pfId, id=${managed.id})." }
                    }
                    if (adopt) {
                        log.info { "$providerName group '${managed.name}' (pfId=$pfId, id=${managed.id}) adopted as created by ProjectForge." }
                    }
                    counts.updated++
                } else {
                    counts.unchanged++
                }
            } catch (ex: Exception) {
                log.error(ex) { "Error syncing group '$groupName' to $providerName (continuing): ${ex.message}" }
                counts.errors++
            }
        }
        // Pass 2: the other groups, matched by name or created.
        for (group in unresolved) {
            val pfId = group.id!!
            val groupName = group.name!!
            try {
                val existing = idpGroupByName[groupName]
                if (existing != null) {
                    if (existing.id in usedIdpGroupIds) {
                        // Used by another active ProjectForge group (e.g. names swapped). Not touched here.
                        log.error { "$providerName group '$groupName' (id=${existing.id}) is used by the ProjectForge " +
                            "group with id ${usedByPfId[existing.id]}, not by $pfId. Skipping group '$groupName' (id=$pfId)." }
                        counts.errors++
                        continue
                    }
                    usedIdpGroupIds.add(existing.id!!)
                    usedByPfId[existing.id] = pfId
                    idpGroupIdByPfId[pfId] = existing.id
                    val existingPfId = pfIdOf(existing)
                    if (isManaged(existing)) {
                        // Managed group of another, no longer active ProjectForge group of this name (e.g. deleted and
                        // created anew): taken over by this group.
                        kindByIdpGroupId[existing.id] = GroupKind.MANAGED
                        val desired = withMarkers(idpGroupConverter.toIdpGroup(group))
                        idpAdminClient.updateGroup(existing.id, IdpGroup(id = existing.id, name = existing.name,
                            attributes = mergeAttributes(existing, desired)))
                        log.info { "$providerName group '$groupName' (id=${existing.id}) taken over from the ProjectForge " +
                            "group with id $existingPfId by the one with id $pfId." }
                        counts.updated++
                        continue
                    }
                    // Not known to be created by ProjectForge: members (and configured attributes) only, no markers.
                    kindByIdpGroupId[existing.id] = if (existing.superuser) GroupKind.ADMIN else GroupKind.OTHER
                    if (syncGroupAttributes) {
                        val desired = idpGroupConverter.toIdpGroup(group).let {
                            it.copy(attributes = it.attributes.orEmpty() - PF_ID_ATTRIBUTE - PF_MANAGED_ATTRIBUTE)
                        }
                        if (isGroupChanged(groupName, desired, existing)) {
                            idpAdminClient.updateGroup(existing.id, IdpGroup(id = existing.id, name = existing.name,
                                attributes = mergeAttributes(existing, desired)))
                            counts.updated++
                        } else {
                            counts.unchanged++
                        }
                    } else {
                        counts.unchanged++
                    }
                    continue
                }
                val newId = idpAdminClient.createGroup(withMarkers(idpGroupConverter.toIdpGroup(group)))
                idpGroupIdByPfId[pfId] = newId
                usedIdpGroupIds.add(newId)
                kindByIdpGroupId[newId] = GroupKind.MANAGED
                idpGroupMemberIds[newId] = emptySet()
                counts.created++
            } catch (ex: Exception) {
                log.error(ex) { "Error syncing group '$groupName' to $providerName (continuing): ${ex.message}" }
                counts.errors++
            }
        }
        idpGroups.filter { pfIdOf(it) != null && !isMarked(it) && !isManaged(it) }.takeIf { it.isNotEmpty() }?.let { list ->
            log.info { "$providerName groups with pfId of an older version (possibly not created by ProjectForge; " +
                "never renamed or emptied unless listed in projectforge.idp.adoptLegacyGroupIds): " +
                list.joinToString { "'${it.name}' (id=${it.id}, pfId=${pfIdOf(it)}" +
                    (if (it.id in usedIdpGroupIds) ", in use" else ", not in use") + ")" } }
        }
        log.info { "$providerName group push: $counts" }

        val membershipCounts = syncMemberships(activeGroups, idpUserIdByUsername, pfUsernames, idpGroupIdByPfId,
            kindByIdpGroupId, idpGroupMemberIds)

        // Orphans: groups with pfId, not used by an active ProjectForge group.
        val activePfIds = activeGroups.mapNotNull { it.id }.toSet()
        val candidates = idpGroupsByPfId.flatMap { (pfId, list) ->
            val pfGroup = groups.firstOrNull { it.id == pfId }
            val reason = when {
                pfId in activePfIds -> "old group of the renamed ProjectForge group '${pfGroup!!.name}'"
                pfGroup == null -> "ProjectForge group not found"
                pfGroup.deleted -> "ProjectForge group deleted"
                pfGroup.localGroup -> "ProjectForge group is local"
                else -> null // active, but without a name: not an orphan.
            }
            if (reason == null) {
                emptyList()
            } else {
                list.filter { it.id !in usedIdpGroupIds }.map { it to reason }
            }
        }
        val orphanCounts = SyncCounts()
        val orphans = handleOrphans(candidates, groups.isEmpty(), idpUserIdByUsername, idpGroupMemberIds, orphanCounts)
        return Result(counts, membershipCounts, orphanCounts, orphans)
    }

    private fun syncMemberships(
        activeGroups: Collection<GroupDO>,
        idpUserIdByUsername: Map<String, String>,
        pfUsernames: Set<String>,
        idpGroupIdByPfId: Map<Long, String>,
        kindByIdpGroupId: Map<String, GroupKind>,
        idpGroupMemberIds: Map<String, Set<String>>,
    ): SyncCounts {
        val providerName = idpAdminClient.providerName()
        val usernameByIdpId = idpUserIdByUsername.entries.associate { (k, v) -> v to k }
        // Case-insensitive (Keycloak stores usernames in lower case):
        val pfUsernamesLower = pfUsernames.map { it.lowercase() }.toSet()
        val counts = SyncCounts()
        for (group in activeGroups) {
            val groupName = group.name ?: continue
            val idpGroupId = idpGroupIdByPfId[group.id] ?: continue
            val desiredIdpUserIds = group.assignedUsers
                ?.filter { it.hasSystemAccess() && !it.localUser }
                ?.mapNotNull { it.username?.let { u -> idpUserIdByUsername[u] } }
                ?.toSet() ?: emptySet()
            val currentIdpMemberIds = currentMembers(idpGroupId, groupName, idpGroupMemberIds)
            if (currentIdpMemberIds == null) {
                counts.errors++
                continue
            }
            for (idpUserId in desiredIdpUserIds - currentIdpMemberIds) {
                val username = usernameByIdpId[idpUserId] ?: idpUserId
                try {
                    idpAdminClient.addUserToGroup(idpUserId, idpGroupId)
                    log.debug { "Added user '$username' (idpId=$idpUserId) to $providerName group '$groupName'" }
                    counts.created++
                } catch (ex: Exception) {
                    log.error(ex) { "Error adding user '$username' (idpId=$idpUserId) to $providerName group '$groupName': ${ex.message}" }
                    counts.errors++
                }
            }
            val kind = kindByIdpGroupId[idpGroupId] ?: GroupKind.OTHER
            for (idpUserId in currentIdpMemberIds - desiredIdpUserIds) {
                val username = usernameByIdpId[idpUserId] ?: idpUserId
                if (kind == GroupKind.ADMIN || (kind == GroupKind.OTHER && usernameByIdpId[idpUserId]?.lowercase() !in pfUsernamesLower)) {
                    // Admin group of the IdP, or a user of the IdP only in a group not created by ProjectForge: kept.
                    continue
                }
                try {
                    idpAdminClient.removeUserFromGroup(idpUserId, idpGroupId)
                    log.debug { "Removed user '$username' (idpId=$idpUserId) from $providerName group '$groupName'" }
                    counts.deleted++
                } catch (ex: Exception) {
                    log.error(ex) { "Error removing user '$username' (idpId=$idpUserId) from $providerName group '$groupName': ${ex.message}" }
                    counts.errors++
                }
            }
        }
        log.info { "$providerName membership push: ${counts.created} added, ${counts.deleted} removed" +
            (if (counts.errors > 0) ", *** ${counts.errors} errors ***" else "") }
        return counts
    }

    private fun handleOrphans(
        candidates: List<Pair<IdpGroup, String>>,
        noPfGroups: Boolean,
        idpUserIdByUsername: Map<String, String>,
        idpGroupMemberIds: Map<String, Set<String>>,
        counts: SyncCounts,
    ): List<OrphanGroup> {
        if (candidates.isEmpty()) {
            return emptyList()
        }
        val providerName = idpAdminClient.providerName()
        val usernameByIdpId = idpUserIdByUsername.entries.associate { (k, v) -> v to k }
        val withMembers = candidates.map { (g, reason) -> Triple(g, reason, currentMembers(g.id!!, g.name, idpGroupMemberIds)) }
        val toEmpty = withMembers.count { (g, _, members) -> isManaged(g) && !members.isNullOrEmpty() }
        val max = idpConfig.maxOrphanGroupsPerRun
        val reportOnly = when {
            toEmpty == 0 -> false
            noPfGroups -> {
                log.warn { "No ProjectForge groups given: $toEmpty orphaned $providerName groups aren't emptied (report only)." }
                true
            }
            toEmpty > max -> {
                log.warn { "$toEmpty orphaned $providerName groups would be emptied, more than " +
                    "projectforge.idp.maxOrphanGroupsPerRun=$max: report only, nothing is emptied. Please check them." }
                true
            }
            else -> false
        }
        val result = mutableListOf<OrphanGroup>()
        for ((g, reason, members) in withMembers) {
            val pfId = pfIdOf(g)!!
            fun add(action: OrphanAction, removed: Int = 0) =
                result.add(OrphanGroup(g.id!!, g.name, pfId, reason, members?.size ?: -1, action, removed))
            when {
                members == null -> { counts.errors++; add(OrphanAction.ERROR) } // logged by currentMembers
                members.isEmpty() -> { counts.unchanged++; add(OrphanAction.EMPTY) }
                g.superuser -> { counts.unchanged++; add(OrphanAction.PROTECTED) }
                !isManaged(g) -> { counts.unchanged++; add(OrphanAction.UNCONFIRMED) } // legacy, not adopted
                reportOnly -> { counts.unchanged++; add(OrphanAction.REPORTED) }
                else -> {
                    var removed = 0
                    for (idpUserId in members) {
                        try {
                            idpAdminClient.removeUserFromGroup(idpUserId, g.id!!)
                            removed++
                        } catch (ex: Exception) {
                            log.error(ex) { "Error removing user '${usernameByIdpId[idpUserId] ?: idpUserId}' from " +
                                "orphaned $providerName group '${g.name}': ${ex.message}" }
                            counts.errors++
                        }
                    }
                    log.warn { "Orphaned $providerName group '${g.name}' (id=${g.id}, pfId=$pfId, $reason) emptied: " +
                        "$removed of ${members.size} members removed. The group itself is kept." }
                    if (removed == members.size) counts.deleted++
                    add(if (removed == members.size) OrphanAction.EMPTIED else OrphanAction.ERROR, removed)
                }
            }
        }
        fun List<OrphanGroup>.names() = joinToString { "'${it.name}' (id=${it.id}, pfId=${it.pfId}, ${it.reason}, ${it.memberCount} members)" }
        result.filter { it.action == OrphanAction.UNCONFIRMED }.takeIf { it.isNotEmpty() }?.let {
            log.warn { "Orphaned $providerName groups with pfId of an older version (possibly not created by " +
                "ProjectForge, not emptied; empty them by hand, or list their ids in " +
                "projectforge.idp.adoptLegacyGroupIds after checking): ${it.names()}" }
        }
        result.filter { it.action == OrphanAction.PROTECTED || it.action == OrphanAction.REPORTED }.takeIf { it.isNotEmpty() }?.let {
            log.warn { "Orphaned $providerName groups not emptied (admin groups or safeguard): ${it.names()}" }
        }
        result.filter { it.action == OrphanAction.EMPTY }.takeIf { it.isNotEmpty() }?.let {
            log.info { "Empty orphaned $providerName groups (may be deleted in $providerName): ${it.names()}" }
        }
        return result
    }

    /**
     * Members of the given IdP group, from the cache of getAllGroups() or fetched (providers like Keycloak don't
     * include them). Null, if they couldn't be fetched.
     */
    private fun currentMembers(idpGroupId: String, groupName: String?, idpGroupMemberIds: Map<String, Set<String>>): Set<String>? {
        return idpGroupMemberIds[idpGroupId] ?: try {
            idpAdminClient.getGroupMembers(idpGroupId).mapNotNull { it.id }.toSet()
        } catch (ex: Exception) {
            log.error(ex) { "Error fetching members of IdP group '$groupName' (skipping): ${ex.message}" }
            null
        }
    }

    private fun isGroupChanged(groupName: String, desired: IdpGroup, current: IdpGroup): Boolean {
        val managedKeys = idpConfig.groupAttributes.values.toSet()
        for (key in managedKeys) {
            if (desired.attributes?.get(key) != current.attributes?.get(key)) {
                log.debug { "Group '$groupName': attribute '$key' ${current.attributes?.get(key)} → ${desired.attributes?.get(key)}" }
                return true
            }
        }
        return false
    }

    private enum class GroupKind { MANAGED, ADMIN, OTHER }

    /** Managed: created by ProjectForge (pfId and pfManaged) or an adopted legacy group, never an admin group. */
    private fun isManaged(group: IdpGroup): Boolean =
        pfIdOf(group) != null && !group.superuser && (isMarked(group) || group.id in idpConfig.adoptLegacyGroupIds)

    /**
     * The attributes of [existing] with the configured ones (and the markers) of [desired]: the other attributes of
     * the group are kept (an update replaces all attributes, Authentik PATCH and Keycloak PUT).
     */
    private fun mergeAttributes(existing: IdpGroup, desired: IdpGroup): Map<String, List<String>> =
        existing.attributes.orEmpty() - idpConfig.groupAttributes.values.toSet() + desired.attributes.orEmpty()

    private fun withMarkers(group: IdpGroup): IdpGroup =
        group.copy(attributes = (group.attributes ?: emptyMap()) + (PF_MANAGED_ATTRIBUTE to listOf("true")))

    companion object {
        /** Attribute of a group in the IdP with the id of its ProjectForge group. */
        const val PF_ID_ATTRIBUTE = "pfId"

        /** Attribute "true" of a group created by ProjectForge (since 9.2.24). */
        const val PF_MANAGED_ATTRIBUTE = "pfManaged"

        /** The id of the ProjectForge group of the IdP group, or null. */
        fun pfIdOf(group: IdpGroup): Long? =
            group.attributes?.get(PF_ID_ATTRIBUTE)?.singleOrNull()?.trim()?.toLongOrNull()?.takeIf { it > 0 }

        fun isMarked(group: IdpGroup): Boolean =
            group.attributes?.get(PF_MANAGED_ATTRIBUTE)?.singleOrNull()?.trim()?.equals("true", ignoreCase = true) == true
    }
}
