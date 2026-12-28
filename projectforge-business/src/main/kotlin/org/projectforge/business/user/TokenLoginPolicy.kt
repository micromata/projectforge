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
 * Whether a user may log in by a token without a session: an api key, the token of the app, the tokens of the
 * calendar subscriptions, CardDAV and the REST clients (e.g. the Hub mode: no local account logs in, contract 14.8).
 * No such bean: every token as before.
 */
interface TokenLoginPolicy {
    /** [kind]: the [UserTokenType] name, `API_KEY` or `APP`. */
    fun allows(user: PFUserDO, kind: String): Boolean

    companion object {
        const val API_KEY = "API_KEY"
        const val APP = "APP"
    }
}
