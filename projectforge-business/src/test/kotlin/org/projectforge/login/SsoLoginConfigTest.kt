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
import org.junit.jupiter.api.assertDoesNotThrow
import org.junit.jupiter.api.assertThrows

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

    @Test
    fun `the Hub mode has no password login, not even an emergency access`() {
        val hub = config(clientId = "", autoLogin = true, passwordLogin = true).also { it.hubMode = true }
        assertTrue(hub.ssoEnabled)
        assertFalse(hub.passwordLogin)
        assertFalse(hub.autoLogin)
        assertFalse(hub.isPasswordLoginAllowed("admin"))
        assertDoesNotThrow { hub.checkHubMode() }

        val emergency = config(clientId = "", autoLogin = false, passwordLogin = false, users = "admin")
            .also { it.hubMode = true }
        assertFalse(emergency.isPasswordLoginAllowed("admin"))
        assertThrows<IllegalStateException> { emergency.checkHubMode() }
        // Without the Hub mode the emergency access stays.
        val sso = config(clientId = "pf", autoLogin = false, passwordLogin = false, users = "admin")
        assertTrue(sso.isPasswordLoginAllowed("admin"))
        assertDoesNotThrow { sso.checkHubMode() }
        // Nor another login beside the Hub: an OAuth2 client of its own, the gateway; both fine without the Hub mode.
        val client = config(clientId = "pf", autoLogin = false, passwordLogin = false).also { it.hubMode = true }
        assertThrows<IllegalStateException> { client.checkHubMode() }
        val gateway = config(clientId = "", autoLogin = false, passwordLogin = false).also {
            it.hubMode = true
            it.gatewayEnabled = true
        }
        assertThrows<IllegalStateException> { gateway.checkHubMode() }
        gateway.hubMode = false
        assertDoesNotThrow { gateway.checkHubMode() }
    }
}
