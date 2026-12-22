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

package org.projectforge.rest.my2fa

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.projectforge.business.test.AbstractTestBase
import org.projectforge.framework.persistence.user.api.ThreadLocalUserContext
import org.projectforge.security.My2FARequestConfiguration
import org.springframework.beans.factory.annotation.Autowired

class My2FANextRestTest : AbstractTestBase() {
    @Autowired
    private lateinit var my2FANextRest: My2FANextRest

    @Autowired
    private lateinit var my2FARequestConfiguration: My2FARequestConfiguration

    @AfterEach
    fun resetSsoAmrValues() {
        my2FARequestConfiguration.internalSetSsoAmrValues4TestCases("")
    }

    @Test
    fun `fresh only if asked with an expiry period, and only for a second factor younger than that`() {
        logon(TEST_USER)
        val userContext = ThreadLocalUserContext.userContext!!
        userContext.lastSuccessful2FA = System.currentTimeMillis() - 30_000
        assertNull(my2FANextRest.getStatus().fresh, "Without expiry period: no statement.")
        assertTrue(my2FANextRest.getStatus(60_000).fresh!!)
        assertFalse(my2FANextRest.getStatus(10_000).fresh!!)
        userContext.lastSuccessful2FA = null
        assertFalse(my2FANextRest.getStatus(60_000).fresh!!, "No second factor at all.")
    }

    @Test
    fun `for the app login fresh by the age authorize accepts, at most its maximum`() {
        logon(TEST_USER)
        val userContext = ThreadLocalUserContext.userContext!!
        userContext.lastSuccessful2FA = System.currentTimeMillis() - 30 * 60_000 // 30 minutes ago.
        assertTrue(my2FANextRest.getStatus(3_600_000).fresh!!, "Not for the app: one hour asked, one hour taken.")
        assertFalse(my2FANextRest.getStatus(3_600_000, appLogin = true).fresh!!, "For the app capped at its maximum.")
        assertFalse(my2FANextRest.getStatus(appLogin = true).fresh!!, "Without expiry period: the maximum.")
        userContext.lastSuccessful2FA = System.currentTimeMillis() - 30_000
        assertTrue(my2FANextRest.getStatus(appLogin = true).fresh!!)
        assertFalse(my2FANextRest.getStatus(10_000, appLogin = true).fresh!!, "A fresher one asked.")
    }

    @Test
    fun `no SSO login url without an OAuth2 client, even if SSO would count as second factor`() {
        logon(TEST_USER)
        my2FARequestConfiguration.internalSetSsoAmrValues4TestCases("mfa")
        assertTrue(my2FARequestConfiguration.ssoLoginCountsAs2FA)
        assertNull(my2FANextRest.getStatus(60_000).ssoLoginUrl)
        my2FARequestConfiguration.internalSetSsoAmrValues4TestCases("")
        assertFalse(my2FARequestConfiguration.ssoLoginCountsAs2FA)
        assertEquals(null, my2FANextRest.getStatus(60_000).ssoLoginUrl)
    }
}
