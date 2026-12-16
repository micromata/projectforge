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
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.File

/** The process of the managed mode, with shell scripts in place of an app. */
class AppProcessTest {
    @TempDir
    lateinit var dir: File

    private val logFile: File
        get() = File(dir, "logs/myapp.log")

    private fun start(binary: File, timeout: Long = 5_000, env: Map<String, String> = emptyMap()) =
        AppProcess.start("myapp", binary, logFile, timeout, env = env)

    @Test
    fun `starts, reads the address and ends with its stdin`() {
        val envFile = File(dir, "env.txt")
        val binary = script("echo 'PROJECTFORGE_APP_LISTENING 127.0.0.1:12345'\nenv > '$envFile'\necho 'to the log' >&2\nexec cat > /dev/null")
        val process = start(binary)
        assertEquals("127.0.0.1:12345", process.address)
        assertEquals("http://127.0.0.1:12345", process.baseUrl)
        assertTrue(process.isAlive)
        val started = System.currentTimeMillis()
        assertEquals(0, process.stop())
        assertTrue(System.currentTimeMillis() - started < AppProcess.STOP_GRACE_MILLIS, "ended by closing stdin")
        assertFalse(process.isAlive)
        assertTrue(logFile.readText().contains("to the log"))

        val env = envOf(envFile)
        assertEquals("127.0.0.1:0", env["PROJECTFORGE_APP_LISTEN"])
        assertEquals("127.0.0.1", env["PROJECTFORGE_APP_TRUSTED_PROXIES"])
        assertEquals("true", env["PROJECTFORGE_APP_WATCH_STDIN"])
        assertEquals(process.tokenSecret, env["PROJECTFORGE_APP_TOKEN_SECRET"])
        assertEquals(43, process.tokenSecret.length)
        // Nothing of the environment of ProjectForge but the few inherited keys (the shell adds PWD, SHLVL and _):
        val allowed = AppProcess.INHERITED_ENV + listOf("PROJECTFORGE_APP_LISTEN", "PROJECTFORGE_APP_TRUSTED_PROXIES",
            "PROJECTFORGE_APP_WATCH_STDIN", "PROJECTFORGE_APP_TOKEN_SECRET", "PWD", "OLDPWD", "SHLVL", "_")
        assertTrue(allowed.containsAll(env.keys), "unexpected: ${env.keys - allowed.toSet()}")
        assertFalse(env.containsKey("HOME"))
    }

    @Test
    fun `the further variables of the contract are given, nothing else`() {
        val envFile = File(dir, "env.txt")
        val binary = script("echo 'PROJECTFORGE_APP_LISTENING 127.0.0.1:1'\nenv > '$envFile'\nexec cat > /dev/null")
        start(binary, env = mapOf(AppProcess.DATA_DIR_ENV to "/x/apps/myapp", "MYAPP_DATABASE_URL" to "postgres://u:p@db/x")).stop()
        val env = envOf(envFile)
        assertEquals("/x/apps/myapp", env[AppProcess.DATA_DIR_ENV])
        assertFalse(env.containsKey("MYAPP_DATABASE_URL"))
    }

    @Test
    fun `every run has a secret of its own, not given by the further variables`() {
        val envFile = File(dir, "env.txt")
        val binary = script("echo 'PROJECTFORGE_APP_LISTENING 127.0.0.1:1'\nenv > '$envFile'\nexec cat > /dev/null")
        val first = start(binary, env = mapOf(AppProcess.TOKEN_SECRET_ENV to "chosen", AppProcess.LISTEN_ENV to "0.0.0.0:80"))
        first.stop()
        assertEquals(first.tokenSecret, envOf(envFile)[AppProcess.TOKEN_SECRET_ENV])
        assertEquals("127.0.0.1:0", envOf(envFile)[AppProcess.LISTEN_ENV])
        assertNotEquals("chosen", first.tokenSecret)
        val second = start(binary)
        second.stop()
        assertNotEquals(first.tokenSecret, second.tokenSecret)
    }

    @Test
    fun `an app not ending with its stdin is terminated`() {
        val binary = script("echo 'PROJECTFORGE_APP_LISTENING 127.0.0.1:1'\nexec sleep 60")
        val process = start(binary)
        assertNotEquals(0, process.stop(graceMillis = 300))
        assertFalse(process.isAlive)
    }

    @Test
    fun `a failed start is refused`() {
        val ended = assertThrows<IllegalStateException> { start(script("exit 3")) }
        assertTrue(ended.message!!.contains("ended before it listened"), ended.message)

        val silent = assertThrows<IllegalStateException> { start(script("exec sleep 60"), timeout = 300) }
        assertTrue(silent.message!!.contains("didn't listen within 300 ms"), silent.message)

        val public = assertThrows<IllegalStateException> {
            start(script("echo 'PROJECTFORGE_APP_LISTENING 0.0.0.0:8090'\nexec cat > /dev/null"))
        }
        assertTrue(public.message!!.contains("unexpected address"), public.message)

        // The line of another host isn't the one of ProjectForge.
        val other = assertThrows<IllegalStateException> { start(script("echo 'OTHER_LISTENING 127.0.0.1:1'"), timeout = 2_000) }
        assertTrue(other.message!!.contains("ended before it listened"), other.message)

        val missing = assertThrows<IllegalStateException> { start(File(dir, "none")) }
        assertTrue(missing.message!!.contains("isn't an executable file"), missing.message)
    }

    private fun envOf(file: File): Map<String, String> =
        file.readLines().filter { it.contains('=') }.associate { it.substringBefore('=') to it.substringAfter('=') }

    private fun script(body: String): File =
        File(dir, "app-${System.nanoTime()}.sh").apply {
            writeText("#!/bin/sh\n$body\n")
            setExecutable(true)
        }
}
