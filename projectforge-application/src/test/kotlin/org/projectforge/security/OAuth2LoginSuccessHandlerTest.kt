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

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class OAuth2LoginSuccessHandlerTest {
    @Test
    fun `the new session keeps the later second factor of the same user`() {
        assertEquals(200L, OAuth2LoginSuccessHandler.mergeLastSuccessful2FA(100L, 200L), "The SSO login is newer.")
        assertEquals(200L, OAuth2LoginSuccessHandler.mergeLastSuccessful2FA(200L, 100L), "The session's own is newer.")
        assertEquals(100L, OAuth2LoginSuccessHandler.mergeLastSuccessful2FA(100L, null), "SSO doesn't count: kept.")
        assertEquals(100L, OAuth2LoginSuccessHandler.mergeLastSuccessful2FA(null, 100L))
        assertNull(OAuth2LoginSuccessHandler.mergeLastSuccessful2FA(null, null))
    }
}
