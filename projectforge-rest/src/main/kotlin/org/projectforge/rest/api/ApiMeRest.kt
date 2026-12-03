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


package org.projectforge.rest.api

import org.projectforge.business.user.apikey.ApiKeyScope
import org.projectforge.framework.persistence.user.api.ThreadLocalUserContext
import org.projectforge.rest.core.AccessChecked
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/**
 * The key's own user. Mainly for checking a key and the connection: `curl -H "Authorization: Bearer pf_..."
 * https://projectforge.example.org/api/v1/me`.
 */
@RestController
@RequestMapping("${ApiPaths.V1}/me")
class ApiMeRest {
    class Me(
        val id: Long?,
        val username: String?,
        val firstname: String?,
        val lastname: String?,
        /** The scopes the key has at the moment (those its user may still grant). */
        val scopes: List<String>,
    )

    @AccessChecked("Api key with scope PROFILE_READ; only the key's own user")
    @ApiKeyScopeRequired(ApiKeyScope.PROFILE_READ)
    @GetMapping
    fun me(): Me {
        val user = ThreadLocalUserContext.requiredLoggedInUser
        return Me(
            id = user.id,
            username = user.username,
            firstname = user.firstname,
            lastname = user.lastname,
            scopes = ThreadLocalUserContext.userContext?.apiKey?.scopes?.map { it.name }?.sorted() ?: emptyList(),
        )
    }
}
