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

import org.projectforge.framework.access.AccessChecker
import org.projectforge.framework.persistence.user.entities.PFUserDO

/**
 * The catalog of what an api key may be granted. An endpoint of the api (`/api/v1/...`) names the scope it needs by
 * [org.projectforge.rest.api.ApiKeyScopeRequired]; an endpoint without one is refused (deny by default).
 *
 * A scope never grants more than its user has: [isGrantableTo] is checked when a key is created and again on every
 * request (a user who lost the right loses the scope with it), and the endpoint itself checks the user's rights as
 * usual (DAO access checks of the key's user). The scopes of a key are therefore the intersection of what the key
 * was given and what its user may do at the moment.
 *
 * The name is stored in the database ([ApiKeyDO.scopes]): never rename a constant. A removed constant is ignored on
 * reading, so the scope just disappears from the keys holding it.
 *
 * @param i18nKey The name shown to the user. Its description is `<i18nKey>.description`.
 * @param grantable Whether the given user holds what the scope stands for.
 */
enum class ApiKeyScope(
    val i18nKey: String,
    private val grantable: (user: PFUserDO, accessChecker: AccessChecker) -> Boolean,
) {
    /**
     * Read the key's own user: id, username, name (`GET /api/v1/me`). Every user may grant it; it mainly serves for
     * checking a key and its connection.
     */
    PROFILE_READ("user.apiKey.scope.PROFILE_READ", { _, _ -> true }),
    ;

    fun isGrantableTo(user: PFUserDO, accessChecker: AccessChecker): Boolean {
        return grantable(user, accessChecker)
    }

    companion object {
        /**
         * @param value Comma separated names, as stored in [ApiKeyDO.scopes].
         * @return The known scopes, unknown names (of a removed scope) are ignored.
         */
        fun parse(value: String?): Set<ApiKeyScope> {
            value ?: return emptySet()
            return value.split(',').mapNotNull { name ->
                entries.find { it.name == name.trim() }
            }.toSet()
        }

        /**
         * @return The value of [ApiKeyDO.scopes]: the names, sorted, comma separated.
         */
        fun format(scopes: Collection<ApiKeyScope>): String {
            return scopes.map { it.name }.sorted().joinToString(",")
        }
    }
}
