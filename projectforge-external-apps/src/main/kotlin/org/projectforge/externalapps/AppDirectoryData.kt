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


package org.projectforge.externalapps

import org.projectforge.business.user.UserGroupCache
import org.projectforge.framework.persistence.user.entities.GroupDO
import org.projectforge.framework.persistence.user.entities.PFUserDO
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.stereotype.Component

/**
 * The users and groups of ProjectForge for the directory of the apps ([AppDirectory]), from its cache, deleted
 * ones left out. Searched as the autosearch of ProjectForge does: a user by its user name, names, nickname and email,
 * a group by its name and organization.
 */
@Component
class AppDirectoryData : DirectoryData {
    @Autowired
    private lateinit var userGroupCache: UserGroupCache

    override fun user(id: Long): DirectoryUser? = userGroupCache.getUser(id)?.takeIf { !it.deleted }?.let { of(it) }

    override fun group(id: Long): DirectoryGroup? = userGroupCache.getGroup(id)?.takeIf { !it.deleted }?.let { of(it) }

    override fun users(): Collection<DirectoryUser> =
        // A copy under the lock of the cache (its live view may change while iterated).
        userGroupCache.internalGetCopyOfUserMap().values.filter { !it.deleted && it.id != null }.map { of(it) }

    override fun groups(): Collection<DirectoryGroup> = userGroupCache.allGroups.toList().filter { !it.deleted && it.id != null }.map { of(it) }

    override fun groupIdsOf(userId: Long): Collection<Long> =
        userGroupCache.getUser(userId)?.let { userGroupCache.getUserGroups(it) }.orEmpty().toList()

    override fun memberIdsOf(groupId: Long): Collection<Long> = userGroupCache.getMemberIds(listOf(groupId), emptyList())

    private fun of(user: PFUserDO) = DirectoryUser(
        user.id!!, user.displayName, user.email, active = user.hasSystemAccess(),
        search = listOf(user.username, user.firstname, user.lastname, user.nickname, user.email),
    )

    private fun of(group: GroupDO) = DirectoryGroup(group.id!!, group.name, search = listOf(group.name, group.organization))
}
