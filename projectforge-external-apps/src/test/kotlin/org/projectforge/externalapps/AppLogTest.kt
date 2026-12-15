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

package org.projectforge.externalapps

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class AppLogTest {
    @TempDir
    lateinit var dir: File

    @Test
    fun `the log is rotated at its maximum size, one older file kept`() {
        val file = File(dir, "logs/myapp.log").apply { parentFile.mkdirs() }
        val log = AppLog(file, maxBytes = 10)
        log.append("12345") // 6 bytes
        log.append("67890") // 12 bytes: full
        log.append("a")
        assertEquals("a\n", file.readText())
        assertEquals("12345\n67890\n", File(dir, "logs/myapp.log.1").readText())
        repeat(3) { log.append("bcdef") }
        assertEquals("bcdef\n", file.readText())
        assertEquals("a\nbcdef\nbcdef\n", File(dir, "logs/myapp.log.1").readText())
        assertFalse(File(dir, "logs/myapp.log.2").exists())
    }
}
