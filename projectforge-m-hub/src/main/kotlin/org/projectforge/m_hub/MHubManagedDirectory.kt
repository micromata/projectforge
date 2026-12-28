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

import org.projectforge.business.user.ManagedDirectory
import org.projectforge.business.user.ProjectForgeGroup
import org.projectforge.business.user.UserGroupCache
import org.projectforge.framework.persistence.user.entities.PFUserDO
import org.projectforge.m_hub.persistence.MHubStore
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.stereotype.Service

/**
 * In the Hub mode the Hub keeps the memberships of the system groups and of its mirrored groups, and whether its users
 * are active (contract 14.8, 5.1): ProjectForge's own users can't change them, the mirror only ([MHubMirrorService]).
 * The groups of ProjectForge's own (made there, for its rights) and its local users stay its own.
 */
@Service
class MHubManagedDirectory : ManagedDirectory {
    @Autowired
    private lateinit var service: MHubService

    @Autowired
    private lateinit var store: MHubStore

    @Autowired
    private lateinit var userGroupCache: UserGroupCache

    override fun isManagedGroup(groupId: Long): Boolean {
        if (!service.enabled) return false
        val name = userGroupCache.getGroup(groupId)?.name
        return ProjectForgeGroup.entries.any { it.key == name } || groupId in store.mirroredGroupIds()
    }

    override fun isManagedUser(user: PFUserDO): Boolean =
        service.enabled && !user.idpExternalId.isNullOrBlank() // localUser ignored: an admin could set it
}
