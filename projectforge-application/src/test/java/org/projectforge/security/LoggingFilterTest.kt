/////////////////////////////////////////////////////////////////////////////
//
// Project ProjectForge Community Edition
//         www.projectforge.org
//
// Copyright (C) 2001-2027 Micromata GmbH, Germany (www.micromata.com)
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

package org.projectforge.web

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.projectforge.security.LoggingFilter
import jakarta.servlet.http.HttpServletRequest
import org.projectforge.commons.test.TestUtils
import org.projectforge.config.TomcatConfig

class LoggingFilterTest {

  @Test
  fun logSuspiciousURITest() {
    val request = Mockito.mock(HttpServletRequest::class.java)
    val knownUris = arrayOf(
      null,
      "/wa",
      "/wa/",
      "/react/mypage/dynamic",
      "/denied/../react/mypage",
      "/next",
      "/next/mypage/dynamic",
      "/rsApiKey/cveradar/component/1/libraries",
      "/auth/m-hub/enter",
    )
    var counter = 0
    Mockito.`when`(request.requestURI).thenAnswer { knownUris[counter] }
    knownUris.forEach {
      assertFalse(LoggingFilter.logSuspiciousURI(request, null), "uri '$it' should be accepted.")
      ++counter
    }

    val unknownUris = arrayOf("/wa/../ini.php", "cmd.exe", "/secure/Logo.png", "/auth/m-hub", "/auth/other")
    counter = 0
    Mockito.`when`(request.requestURI).thenAnswer { unknownUris[counter] }
    TestUtils.suppressErrorLogs {
      unknownUris.forEach {
        assertTrue(LoggingFilter.logSuspiciousURI(request, null), "uri '$it' shouldn't be accepted.")
        ++counter
      }
    }
  }

  /**
   * The connector's calls of the internal interface on its own port are known (one every few seconds); the same path
   * on the port of the application, another path on the internal port and the path without a port configured are not.
   */
  @Test
  fun mHubInternalTest() {
    fun suspicious(uri: String, localPort: Int, servletPath: String = uri): Boolean {
      val request = Mockito.mock(HttpServletRequest::class.java)
      Mockito.`when`(request.requestURI).thenReturn(uri)
      Mockito.`when`(request.servletPath).thenReturn(servletPath)
      Mockito.`when`(request.localPort).thenReturn(localPort)
      var result = false
      TestUtils.suppressErrorLogs { result = LoggingFilter.logSuspiciousURI(request, null) }
      return result
    }
    val before = TomcatConfig.internalPort
    try {
      TomcatConfig.internalPort = 8185
      assertFalse(suspicious("/internal/m-hub/outbox", 8185))
      assertTrue(suspicious("/internal/m-hub/outbox", 8080), "the path on the port of the application")
      assertTrue(suspicious("/internal/other", 8185), "another path on the internal port")
      assertTrue(suspicious("/internal/m-hub", 8185), "the prefix without its slash")
      assertTrue(suspicious("/internal/m-hub/%2e%2e/rs/x", 8185, servletPath = "/rs/x"), "the path as Tomcat maps it")
      TomcatConfig.internalPort = 0
      assertTrue(suspicious("/internal/m-hub/outbox", 0), "no internal port configured")
    } finally {
      TomcatConfig.internalPort = before
    }
  }
}
