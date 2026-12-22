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

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.projectforge.framework.integration.SubsystemState
import java.io.File
import java.util.concurrent.TimeUnit

/** The supervision with a shell script in place of an app, a clock and a health check of the test. */
class AppSupervisionTest {
    @TempDir
    lateinit var dir: File

    private var now = 1_000_000L

    private var healthError: String? = null

    /** The answer of /readyz: null ready, else the reason it isn't. */
    private var notReady: String? = null

    private val checkedUrls = mutableListOf<String>()

    private val supervision by lazy {
        AppSupervision("myapp", File(dir, "myapp.log"), { url ->
            checkedUrls += url
            healthError?.let { throw IllegalStateException(it) }
            AppHealth("1.2.3", ready = notReady == null, notReadyReason = notReady)
        }, { now })
    }

    private val managed by lazy {
        val binary = File(dir, "app.sh").apply {
            writeText("#!/bin/sh\necho 'PROJECTFORGE_APP_LISTENING 127.0.0.1:4711'\nexec cat > /dev/null\n")
            setExecutable(true)
        }
        AppTarget(AppMode.MANAGED, binary = binary, startTimeoutMillis = 5_000)
    }

    @AfterEach
    fun shutdown() {
        supervision.shutdown()
    }

    @Test
    fun `managed mode starts the app and reports it`() {
        supervision.tick(managed)
        val status = supervision.status
        assertTrue(status.healthy)
        assertEquals("1.2.3", status.version)
        assertEquals("http://127.0.0.1:4711", status.baseUrl)
        assertNotNull(status.pid)
        assertEquals(1, status.starts)
        assertEquals(listOf("http://127.0.0.1:4711"), checkedUrls)
        assertEquals(SubsystemState.OK, AppStatusProvider.statusOf(status)!!.state)

        supervision.tick(managed) // Running: checked again, not started again.
        assertEquals(1, supervision.status.starts)
        assertEquals(status.pid, supervision.status.pid)
    }

    @Test
    fun `a crashed app is restarted after the backoff`() {
        supervision.tick(managed)
        val pid = supervision.status.pid!!
        kill(pid)
        supervision.tick(managed)
        assertNull(supervision.status.pid)
        assertTrue(supervision.status.lastError!!.contains("ended with exit code"), supervision.status.lastError)
        assertEquals(SubsystemState.DOWN, AppStatusProvider.statusOf(supervision.status)!!.state)

        now += 999
        supervision.tick(managed) // The backoff of the first failure is 1 s.
        assertNull(supervision.status.pid)
        now += 1
        supervision.tick(managed)
        assertNotEquals(pid, supervision.status.pid!!)
        assertEquals(2, supervision.status.starts)
        assertTrue(supervision.status.healthy)
        assertNull(supervision.status.lastError)

        kill(supervision.status.pid!!) // Again within a minute: 2 s.
        supervision.tick(managed)
        now += 1_999
        supervision.tick(managed)
        assertNull(supervision.status.pid)
        now += 1
        supervision.tick(managed)
        assertEquals(3, supervision.status.starts)
    }

    @Test
    fun `failed health checks in a row restart the app`() {
        supervision.tick(managed)
        val pid = supervision.status.pid!!
        healthError = "HTTP 500"
        repeat(AppSupervision.MAX_HEALTH_FAILURES - 1) {
            supervision.tick(managed)
            assertEquals(pid, supervision.status.pid)
        }
        assertEquals(SubsystemState.DEGRADED, AppStatusProvider.statusOf(supervision.status)!!.state)
        supervision.tick(managed)
        assertNull(supervision.status.pid)
        assertFalse(ProcessHandle.of(pid).map { it.isAlive }.orElse(false))
        healthError = null
        now += AppSupervision.backoffMillis(1)
        supervision.tick(managed)
        assertTrue(supervision.status.healthy)
        assertEquals(2, supervision.status.starts)
    }

    @Test
    fun `off and a changed target stop the app`() {
        supervision.tick(managed)
        val pid = supervision.status.pid!!
        supervision.tick(AppTarget.OFF)
        assertNull(supervision.status.pid)
        assertFalse(ProcessHandle.of(pid).map { it.isAlive }.orElse(false))
        assertNull(AppStatusProvider.statusOf(supervision.status))

        supervision.tick(managed)
        val second = supervision.status.pid!!
        supervision.tick(AppTarget(AppMode.EXTERNAL, url = "http://myapp.example.org:8090/"))
        assertFalse(ProcessHandle.of(second).map { it.isAlive }.orElse(false))
        assertEquals("http://myapp.example.org:8090", checkedUrls.last())
        val external = AppStatusProvider.statusOf(supervision.status)!!
        assertEquals(SubsystemState.OK, external.state)
        assertEquals("external, myapp.example.org, version 1.2.3", external.detail)
    }

    @Test
    fun `switched off and on, the app starts at once despite the backoff of earlier crashes`() {
        supervision.tick(managed)
        repeat(3) {
            kill(supervision.status.pid!!)
            supervision.tick(managed)
            now += AppSupervision.backoffMillis(it + 1)
            supervision.tick(managed)
        }
        kill(supervision.status.pid!!)
        supervision.tick(managed) // Crashed: the next start in 16 s.
        assertNull(supervision.status.pid)
        supervision.tick(AppTarget.OFF)
        supervision.tick(managed)
        assertNotNull(supervision.status.pid)
    }

    @Test
    fun `after the shutdown a tick starts nothing`() {
        supervision.tick(managed)
        val pid = supervision.status.pid!!
        supervision.shutdown()
        assertFalse(ProcessHandle.of(pid).map { it.isAlive }.orElse(false))
        supervision.tick(managed) // A supervisor thread that missed its stop.
        assertNull(supervision.status.pid)
        assertEquals(1, supervision.status.starts)
    }

    @Test
    fun `a binary that can't be started is tried again after the backoff`() {
        val broken = AppTarget(AppMode.MANAGED, binary = File(dir, "missing"))
        supervision.tick(broken)
        assertTrue(supervision.status.lastError!!.contains("isn't an executable file"))
        assertEquals(0, supervision.status.starts)
        assertEquals(SubsystemState.DOWN, AppStatusProvider.statusOf(supervision.status)!!.state)
    }

    @Test
    fun `managed mode without a binary starts the one of the jar`() {
        val bundled = managed.binary!!
        var installs = 0
        var installError: String? = "The jar has no binary myapp/bin/myapp for darwin-arm64"
        val supervision = AppSupervision("myapp", File(dir, "myapp.log"), { AppHealth("1.2.3") }, { now }) {
            installs++
            installError?.let { throw IllegalStateException(it) }
            AppBinary.Installed(bundled, AppBinary.sha256(bundled))
        }
        try {
            val target = AppTarget(AppMode.MANAGED, startTimeoutMillis = 5_000)
            supervision.tick(target)
            assertEquals(installError, supervision.status.lastError)
            assertEquals(SubsystemState.DOWN, AppStatusProvider.statusOf(supervision.status)!!.state)
            installError = null
            supervision.tick(target)
            assertEquals(1, installs, "tried again after the backoff only")
            now += AppSupervision.backoffMillis(1)
            supervision.tick(target)
            assertEquals(2, installs)
            assertTrue(supervision.status.healthy)
            supervision.tick(target)
            assertEquals(2, installs, "running: not unpacked again")
        } finally {
            supervision.shutdown()
        }
    }

    @Test
    fun backoff() {
        assertEquals(listOf(0L, 1_000L, 2_000L, 4_000L, 8_000L, 16_000L, 32_000L, 60_000L, 60_000L),
            (0..8).map { AppSupervision.backoffMillis(it) })
        assertEquals(60_000L, AppSupervision.backoffMillis(100))
    }

    @Test
    fun `a changed environment restarts the app`() {
        supervision.tick(managed)
        val pid = supervision.status.pid!!
        supervision.tick(AppTarget(AppMode.MANAGED, binary = managed.binary, startTimeoutMillis = 5_000, env = mapOf("X" to "1")))
        assertNotEquals(pid, supervision.status.pid)
        assertFalse(ProcessHandle.of(pid).map { it.isAlive }.orElse(false))
    }

    @Test
    fun `credentials of an external url are shown nowhere`() {
        assertEquals("http://***@host:8090/x", withoutCredentials("http://user:p@ss word@host:8090/x"))
        assertEquals("http://host:8090", withoutCredentials("http://host:8090"))
        healthError = "Illegal character in authority at index 7: http://user:p@ss word@host:8090/healthz"
        supervision.tick(AppTarget(AppMode.EXTERNAL, url = "http://user:p@ss word@host:8090"))
        val detail = AppStatusProvider.statusOf(supervision.status)!!.detail!!
        assertFalse(detail.contains("p@ss") || detail.contains("user"), detail)
        assertTrue(detail.contains("invalid url"), detail)
    }

    @Test
    fun `the endpoint is known while the managed app is healthy, with the secret of its run`() {
        assertNull(supervision.endpoint)
        supervision.tick(managed)
        val endpoint = supervision.endpoint!!
        assertEquals("http://127.0.0.1:4711", endpoint.baseUrl)
        assertTrue(endpoint.systemAuthorization().startsWith("Bearer ey"))
        healthError = "down"
        supervision.tick(managed)
        assertNull(supervision.endpoint)
        healthError = null
        supervision.tick(managed)
        assertNotNull(supervision.endpoint)
        supervision.tick(AppTarget.OFF)
        assertNull(supervision.endpoint)
        supervision.tick(managed)
        supervision.shutdown()
        assertNull(supervision.endpoint)
    }

    @Test
    fun `the secret of the run is known from its start until it is stopped (the directory of the bundle)`() {
        val envFile = File(dir, "secret.txt")
        val binary = File(dir, "secret.sh").apply {
            writeText("#!/bin/sh\necho \"\$PROJECTFORGE_APP_TOKEN_SECRET\" > '${envFile.absolutePath}'\necho 'PROJECTFORGE_APP_LISTENING 127.0.0.1:4711'\nexec cat > /dev/null\n")
            setExecutable(true)
        }
        val target = AppTarget(AppMode.MANAGED, binary = binary, startTimeoutMillis = 5_000)
        assertNull(supervision.tokenSecret)
        supervision.tick(target)
        val first = supervision.tokenSecret!!
        assertEquals(first, envFile.readText().trim())
        supervision.tick(AppTarget.OFF)
        assertNull(supervision.tokenSecret)
        supervision.tick(target)
        assertNotEquals(first, supervision.tokenSecret)
        assertEquals(supervision.tokenSecret, envFile.readText().trim())
        supervision.shutdown()
        assertNull(supervision.tokenSecret)
    }

    @Test
    fun `the endpoint of an external app needs its secret`() {
        val secret = "an-external-secret-of-the-test-0123456789"
        supervision.tick(AppTarget(AppMode.EXTERNAL, url = "http://myapp.example.org:8090/"))
        assertTrue(supervision.status.healthy)
        assertNull(supervision.endpoint)
        supervision.tick(AppTarget(AppMode.EXTERNAL, url = "http://myapp.example.org:8090/", tokenSecret = "too-short"))
        assertNull(supervision.endpoint)
        val target = AppTarget(AppMode.EXTERNAL, url = "http://myapp.example.org:8090/", tokenSecret = secret)
        supervision.tick(target)
        assertEquals("http://myapp.example.org:8090", supervision.endpoint!!.baseUrl)
        assertFalse(target.toString().contains(secret), target.toString())
        assertFalse(supervision.endpoint.toString().contains(secret))
    }

    @Test
    fun `the endpoint waits for the app to be ready`() {
        notReady = "starting"
        supervision.tick(managed)
        assertTrue(supervision.status.healthy)
        assertFalse(supervision.status.ready)
        assertNull(supervision.endpoint)
        val starting = AppStatusProvider.statusOf(supervision.status)!!
        assertEquals(SubsystemState.UNKNOWN, starting.state)
        assertTrue(starting.detail!!.contains("not ready: starting"), starting.detail)

        notReady = null
        supervision.tick(managed)
        assertNotNull(supervision.endpoint)
        assertEquals(SubsystemState.OK, AppStatusProvider.statusOf(supervision.status)!!.state)

        notReady = "database" // Runs, but its database is gone: no calls, not restarted.
        val pid = supervision.status.pid
        repeat(AppSupervision.MAX_HEALTH_FAILURES + 1) { supervision.tick(managed) }
        assertNull(supervision.endpoint)
        assertEquals(pid, supervision.status.pid)
        assertEquals(SubsystemState.DEGRADED, AppStatusProvider.statusOf(supervision.status)!!.state)
    }

    @Test
    fun `after ten failures in a row the app isn't started any more until switched off and on`() {
        val failing = AppTarget(AppMode.MANAGED, binary = File(dir, "failing.sh").apply {
            writeText("#!/bin/sh\nexit 3\n")
            setExecutable(true)
        }, startTimeoutMillis = 5_000)
        repeat(AppSupervision.MAX_FAILURES) {
            supervision.tick(failing)
            now += AppSupervision.MAX_BACKOFF_MILLIS
        }
        assertEquals(0, supervision.status.starts)
        supervision.tick(failing)
        assertTrue(supervision.status.givenUp)
        assertTrue(supervision.status.lastError!!.startsWith("Given up after 10 failures"), supervision.status.lastError)
        val logged = supervision.status.lastError
        now += AppSupervision.MAX_BACKOFF_MILLIS
        supervision.tick(failing) // No further try.
        assertEquals(logged, supervision.status.lastError)
        assertEquals(SubsystemState.DOWN, AppStatusProvider.statusOf(supervision.status)!!.state)

        supervision.tick(AppTarget.OFF)
        supervision.tick(managed)
        assertFalse(supervision.status.givenUp)
        assertTrue(supervision.status.healthy)
    }

    private fun kill(pid: Long) {
        val handle = ProcessHandle.of(pid).orElseThrow()
        handle.destroyForcibly()
        handle.onExit().get(10, TimeUnit.SECONDS)
    }
}
