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

package org.projectforge.login

import jakarta.servlet.http.HttpSession
import org.projectforge.framework.persistence.user.api.UserContext

/**
 * A check of a web session on every request, beside those of [LoginService] (system access, password change, app
 * device): a session it refuses is logged out at once. E.g. the Micromata Hub (module projectforge-m-hub) ends the
 * sessions of a logout at the Hub. Spring beans of this type are asked in any order; each must be cheap (cache).
 */
interface SessionValidityCheck {
    /** False if the session must end now. */
    fun isValid(session: HttpSession, userContext: UserContext): Boolean
}
