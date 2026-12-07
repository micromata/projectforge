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


package org.projectforge.rest.apikey

import org.projectforge.business.user.apikey.ApiKeyService
import org.projectforge.framework.access.AccessChecker
import org.projectforge.framework.persistence.user.api.ThreadLocalUserContext
import org.projectforge.rest.config.Rest
import org.projectforge.rest.core.AccessChecked
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/**
 * The api keys of all users, for the admins: listing and revoking (never the keys themselves, nor creating one for
 * somebody else).
 */
@RestController
@RequestMapping("${Rest.URL}/apiKeys")
class ApiKeyAdminRest {
    @Autowired
    private lateinit var accessChecker: AccessChecker

    @Autowired
    private lateinit var apiKeyService: ApiKeyService

    @AccessChecked("ADMIN_GROUP")
    @GetMapping
    fun list(): List<ApiKeyDTO> {
        accessChecker.checkIsLoggedInUserMemberOfAdminGroup()
        return getKeys()
    }

    /**
     * @return The remaining keys of all users.
     */
    @AccessChecked("ADMIN_GROUP")
    @PostMapping("revoke")
    fun revoke(@RequestParam("id") id: Long): List<ApiKeyDTO> {
        accessChecker.checkIsLoggedInUserMemberOfAdminGroup()
        apiKeyService.revoke(id, ThreadLocalUserContext.requiredLoggedInUser)
        return getKeys()
    }

    private fun getKeys(): List<ApiKeyDTO> {
        return apiKeyService.listAll().map { ApiKeyDTO.of(it, apiKeyService, withUser = true) }
    }
}
