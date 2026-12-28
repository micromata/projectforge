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

package org.projectforge.business.user

import org.projectforge.framework.persistence.user.entities.PFUserDO

/**
 * Users and groups whose memberships and active state are kept outside ProjectForge (the Micromata Hub, contract
 * 14.8: "the memberships of the system groups and of the platform's groups and whether a user is active are the
 * platform's alone"). Their own users can't change them ([GroupDao], [UserDao] refuse it); only the mirror does, without
 * the check of access. No such bean: nothing is managed.
 */
interface ManagedDirectory {
    /** Whether the memberships of the group [groupId] are managed outside. */
    fun isManagedGroup(groupId: Long): Boolean

    /** Whether the active state (deactivated, deleted) of [user] is managed outside. */
    fun isManagedUser(user: PFUserDO): Boolean
}
