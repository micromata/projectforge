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

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SsoLoginConfigTest {
    private fun config(clientId: String, autoLogin: Boolean, passwordLogin: Boolean, users: String = "") =
        SsoLoginConfig().also {
            it.clientId = clientId
            it.autoLoginProperty = autoLogin
            it.passwordLoginProperty = passwordLogin
            it.passwordLoginUsersProperty = users
        }

    @Test
    fun `without OAuth2 client the properties have no effect`() {
        val config = config(clientId = "", autoLogin = true, passwordLogin = false)
        assertFalse(config.ssoEnabled)
        assertNull(config.ssoLoginUrl)
        assertFalse(config.autoLogin)
        assertTrue(config.passwordLogin, "Nobody could log in otherwise.")
        assertTrue(config.isPasswordLoginAllowed("anybody"))
    }

    @Test
    fun `with OAuth2 client`() {
        val config = config(clientId = "pf", autoLogin = true, passwordLogin = false, users = " admin ,, ops")
        assertEquals(SsoLoginConfig.SSO_LOGIN_URL, config.ssoLoginUrl)
        assertTrue(config.autoLogin)
        assertFalse(config.passwordLogin)
        assertTrue(config.isPasswordLoginAllowed("admin"))
        assertTrue(config.isPasswordLoginAllowed("ops"))
        assertFalse(config.isPasswordLoginAllowed("user"))
        assertFalse(config.isPasswordLoginAllowed(""), "An empty entry of the list matches nobody.")
        assertFalse(config.isPasswordLoginAllowed(null))

        val both = config(clientId = "pf", autoLogin = false, passwordLogin = true)
        assertFalse(both.autoLogin)
        assertTrue(both.passwordLogin)
        assertTrue(both.isPasswordLoginAllowed("user"))
    }
}
