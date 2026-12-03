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

import org.projectforge.business.user.UserGroupCache
import org.projectforge.business.user.apikey.ApiKeyDO
import org.projectforge.business.user.apikey.ApiKeyScope
import org.projectforge.business.user.apikey.ApiKeyService
import org.projectforge.framework.i18n.TimeAgo
import org.projectforge.framework.i18n.translate
import org.projectforge.framework.time.PFDay

/**
 * An api key as shown in the lists of the user (My account) and of the admin. Never the key itself (nor its hash):
 * only its first characters ([keyPrefix]).
 */
class ApiKeyDTO(
    val id: Long?,
    val name: String?,
    val keyPrefix: String?,
    val scopes: List<String>,
    /** The translated names of [scopes]. */
    val scopeLabels: List<String>,
    /** ISO date (yyyy-MM-dd). */
    val validUntil: String?,
    val validUntilFormatted: String?,
    val expired: Boolean,
    val allowedIps: String?,
    val createdFormatted: String?,
    val lastUsedFormatted: String?,
    val lastUsedIp: String?,
    /** Admin list only. */
    val userId: Long? = null,
    /** Admin list only. */
    val userDisplayName: String? = null,
) {
    companion object {
        fun of(entry: ApiKeyDO, apiKeyService: ApiKeyService, withUser: Boolean = false): ApiKeyDTO {
            val scopes = ApiKeyScope.parse(entry.scopes).sortedBy { it.name }
            val user = UserGroupCache.getInstance().getUser(entry.user?.id)
            return ApiKeyDTO(
                id = entry.id,
                name = entry.name,
                keyPrefix = entry.keyPrefix,
                scopes = scopes.map { it.name },
                scopeLabels = scopes.map { translate(it.i18nKey) },
                validUntil = entry.validUntil?.toString(),
                validUntilFormatted = entry.validUntil?.let { PFDay.from(it).format() },
                expired = user == null || apiKeyService.isExpired(entry, user),
                allowedIps = entry.allowedIps,
                createdFormatted = entry.created?.let { TimeAgo.getDateAndMessage(it) },
                lastUsedFormatted = entry.lastUsed?.let { TimeAgo.getDateAndMessage(it) },
                lastUsedIp = entry.lastUsedIp,
                userId = if (withUser) entry.user?.id else null,
                userDisplayName = if (withUser) user?.let { "${it.getFullname()} (${it.username})" } else null,
            )
        }
    }
}
