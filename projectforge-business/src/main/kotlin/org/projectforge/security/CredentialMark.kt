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


package org.projectforge.security

import jakarta.servlet.http.HttpServletResponse

/**
 * Marks the answer to a request whose credential was taken (a token, an api key, a code of the app, an image's token)
 * with the header [HEADER], when [marked] (the Micromata Hub's mode connector, set at its start). The connector of the
 * Hub passes on an answer to a request of such a credential only so marked; any other (a refusal, whatever layer
 * answered it: the firewall, a filter before the authentication, the binding of a body, an error) it replaces by a
 * refusal of its own, the same at the host of every tenant, whether the tenant exists and whatever the state of its
 * instance (the platform contract, 4.1, "the hosts of the tenants tell nothing"). It never passes the header on.
 *
 * Every route the connector passes a token on to calls [authenticated] once the credential is taken: the api keys, the
 * app and REST clients and the calendar subscriptions ([org.projectforge.web.rest.RestAuthenticationUtils]), CardDAV,
 * the images of addresses and the code of the app.
 */
object CredentialMark {
    const val HEADER = "X-Pf-M-Hub-Authenticated"

    @Volatile
    @JvmStatic
    var marked: Boolean = false

    @JvmStatic
    fun authenticated(response: HttpServletResponse) {
        if (marked) {
            response.setHeader(HEADER, "1")
        }
    }
}
