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

package org.projectforge.rest.pub

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus

class PublicScriptsRestTest {
    private val rest = PublicScriptsRest()

    @Test
    fun `the server script is delivered as a download`() {
        val answer = rest.script(PublicScriptsRest.CVE_PILOT_SERVER_SBOMS)
        assertEquals(HttpStatus.OK, answer.statusCode)
        val text = answer.body!!.inputStream.use { String(it.readBytes()) }
        assertTrue(text.startsWith("#!/usr/bin/env bash"), "starts with its shebang")
        assertTrue(text.contains("PF_AREA_ID"), "is the current script")
        assertTrue(answer.headers.getFirst(HttpHeaders.CONTENT_DISPOSITION)!!.contains("attachment"))
    }

    @Test
    fun `only the scripts of the whitelist, nothing else of the class path`() {
        listOf("unknown.sh", "../application.properties", "application.properties", "").forEach {
            assertEquals(HttpStatus.NOT_FOUND, rest.script(it).statusCode, it)
        }
    }
}
