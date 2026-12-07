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

import io.github.oshai.kotlinlogging.KotlinLogging
import org.projectforge.business.user.UserGroupCache
import org.projectforge.framework.persistence.user.api.ThreadLocalUserContext
import org.projectforge.framework.persistence.user.entities.GroupDO
import org.projectforge.menu.builder.MenuItemDefId

private val log = KotlinLogging.logger {}

/**
 * Visibility configuration for a menu item.
 *
 * The configured groups are looked up in the [UserGroupCache] again after each refresh of the cache, not only
 * once on creation: the visibilities are created on start, when a fresh database has no groups yet (they are
 * created by the setup afterwards). Resolving only once left such a menu and the access checks based on it
 * (e.g. LicenseManagementRight) closed for everybody until the next restart. A consequence, the same as after a
 * restart: the current names count, so a renamed group no longer matches, and a group created under the
 * configured name matches right away. Deleted groups never match.
 *
 * @param id The id of the menu item.
 * @param visibiltyGroupsString The groups that are allowed to see the menu item. Comma separated list of group ids or group names.
 * If the string is empty or null, the menu item is visible to all users.
 * If the string is "NONE", the menu item is not visible to any user.
 * If the string is "ALL", the menu item is visible to all users.
 * If the string is a comma separated list of group ids or group names, the menu item is visible to users in these groups.
 * A number is taken as a group id first, as a group name if there is no such group.
 * @param userGroupCacheSupplier For tests only.
 */
class MenuVisibility(
    val id: String,
    val visibiltyGroupsString: String?,
    val menuItemDefId: MenuItemDefId? = null,
    userGroupCacheSupplier: () -> UserGroupCache = { UserGroupCache.getInstance() },
) {
    private val userGroupCache: UserGroupCache by lazy(userGroupCacheSupplier)

    var allUsersAllowed: Boolean = false
        private set

    /** The configured groups (ids or names), resolved by [allowedGroupIds]. */
    private var groupEntries: List<String> = emptyList()

    /** The resolved group ids and the groups of the cache they were resolved from. */
    private class Resolved(val groups: Collection<GroupDO>, val ids: List<Long>)

    @Volatile
    private var resolved: Resolved? = null

    init {
        run {
            splitEntries(visibiltyGroupsString).forEach { trimmed ->
                if (trimmed.equals("ALL", ignoreCase = true)) {
                    groupEntries = emptyList()
                    allUsersAllowed = true
                    return@run // No need to continue. break
                } else if (trimmed.equals("NONE", ignoreCase = true)) {
                    groupEntries = emptyList()
                    return@run // No need to continue. break
                }
                groupEntries += trimmed
            }
        }
        if (allUsersAllowed) {
            // OK, nothing to log.
        } else if (groupEntries.isEmpty()) {
            log.info { "No groups configured for menu '$id' in projectforge.properties:projectforge.menu.visibility.$id=$visibiltyGroupsString" }
        } else if (userGroupCache.allGroups.isEmpty()) {
            // Fresh database: the setup creates the groups later.
            log.info { "No groups exist yet, the groups of menu '$id' are resolved as soon as they exist: projectforge.menu.visibility.$id=$visibiltyGroupsString" }
        } else {
            val groups = userGroupCache.allGroups
            groupEntries.filter { resolve(it, groups) == null }.forEach { entry ->
                log.warn { "No group '$entry' found for menu '$id' in projectforge.properties:projectforge.menu.visibility.$id=$visibiltyGroupsString" }
            }
            log.debug { "Allowed groups for menu '$id': ${allowedGroupNames()}" }
        }
    }

    /**
     * The ids of the configured groups that exist (not deleted). Resolved again only after a refresh of the
     * [UserGroupCache]: it replaces its group map then, so a new collection of [UserGroupCache.allGroups] means
     * new groups.
     */
    val allowedGroupIds: List<Long>
        get() {
            if (groupEntries.isEmpty()) {
                return emptyList()
            }
            val groups = userGroupCache.allGroups
            resolved?.let { if (it.groups === groups) return it.ids }
            val ids = groupEntries.mapNotNull { resolve(it, groups) }.distinct()
            resolved = Resolved(groups, ids)
            return ids
        }

    /** Names of the allowed groups, comma separated. */
    fun allowedGroupNames(): String = allowedGroupIds.joinToString { userGroupCache.getGroup(it)?.name ?: "???" }

    fun isVisible(): Boolean {
        if (allUsersAllowed) {
            return true
        }
        val allowed = allowedGroupIds
        if (allowed.isEmpty()) {
            return false
        }
        return userGroupCache.getUserGroups(ThreadLocalUserContext.requiredLoggedInUser)?.any { allowed.contains(it) } == true
    }

    companion object {
        /**
         * @return The entries of a comma (or semicolon) separated list, trimmed, without empty ones.
         */
        internal fun splitEntries(str: String?): List<String> {
            return str?.split(',', ';')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
        }

        /**
         * @return The id of the non-deleted group given by id or name (a number is tried as a name, if no group has
         * this id), or null if there is no such group. A deleted group of the same name is skipped: its memberships
         * aren't indexed by the [UserGroupCache], so it would hide the active group.
         */
        private fun resolve(entry: String, groups: Collection<GroupDO>): Long? {
            entry.toLongOrNull()?.let { groupId ->
                groups.firstOrNull { it.id == groupId && !it.deleted }?.let { return it.id }
            }
            return groups.firstOrNull { it.name == entry && !it.deleted }?.id
        }
    }
}
