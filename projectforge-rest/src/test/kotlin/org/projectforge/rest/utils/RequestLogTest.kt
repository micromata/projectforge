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


package org.projectforge.rest.utils

import jakarta.servlet.http.Cookie
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.mock.web.MockHttpServletRequest

class RequestLogTest {
    @Test
    fun `cookies and credentials are logged without their values`() {
        val request = MockHttpServletRequest("GET", "/rs/test").also {
            it.addHeader("Cookie", "JSESSIONID=session-secret; __Host-pf_handover=ticket-secret")
            it.addHeader("Authorization", "Bearer token-secret")
            it.addHeader("User-Agent", "test-agent")
            it.setCookies(Cookie("JSESSIONID", "session-secret"), Cookie("__Host-pf_handover", "ticket-secret"))
        }
        for (longForm in listOf(false, true)) {
            val json = RequestLog.asJson(request, longForm)
            for (secret in listOf("session-secret", "ticket-secret", "token-secret")) {
                assertFalse(json.contains(secret), "$secret logged (longForm=$longForm): $json")
            }
            assertTrue(json.contains("test-agent"), "Other headers are logged: $json")
            if (longForm) {
                assertTrue(json.contains("__Host-pf_handover"), "The names of the cookies are logged: $json")
            }
        }
    }
}
