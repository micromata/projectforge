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


package org.projectforge.business.user.apikey

import java.io.Serializable

/**
 * Set in the [org.projectforge.framework.persistence.user.api.UserContext] of a request authenticated by an api key
 * (and only then): which key it is and what it may do. A request of a session or of another token never carries
 * one.
 *
 * @param scopes The effective scopes: those of the key that its user still may be granted (see
 * [ApiKeyScope.isGrantableTo]).
 */
class ApiKeyAccess(
    val keyId: Long,
    val scopes: Set<ApiKeyScope>,
) : Serializable {
    fun hasScope(scope: ApiKeyScope): Boolean = scopes.contains(scope)

    override fun toString(): String {
        return "api key #$keyId (${ApiKeyScope.format(scopes)})"
    }

    companion object {
        private const val serialVersionUID = 1L
    }
}
