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

package org.projectforge.idp.model

/**
 * Provider-neutral group representation used by the shared IdP sync handlers.
 * Each provider's [org.projectforge.idp.IdpAdminClient] converts between its
 * native API DTOs and this neutral model.
 */
data class IdpGroup(
    val id: String? = null,
    val name: String? = null,
    val attributes: Map<String, List<String>>? = null,
    /** Member user IDs as known by the IdP. Populated by getAllGroups() to avoid per-group API calls. */
    val memberIds: Set<String>? = null,
    /** True for admin groups of the IdP (Authentik: is_superuser). Never renamed or emptied by the sync. */
    val superuser: Boolean = false,
)
