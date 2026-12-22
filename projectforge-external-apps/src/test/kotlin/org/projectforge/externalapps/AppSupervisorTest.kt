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

import com.sun.net.httpserver.HttpServer
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpFilter
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.projectforge.menu.builder.MenuItemDefId
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions

/**
 * The supervisor of an app with a shell script in place of its binary (listening on the port of a stub of the test,
 * which answers its health), and the filter handing the requests to the proxies of the apps.
 */
class AppSupervisorTest {
    @TempDir
    lateinit var dir: File

    private val health = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { exchange ->
            val body = """{"status":"ok","version":"1.0"}""".toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        start()
    }

    private var supervisor: AppSupervisor? = null

    @AfterEach
    fun stop() {
        supervisor?.stop()
        health.stop(0)
    }

    private val data = object : DirectoryData {
        override fun user(id: Long) = null
        override fun group(id: Long) = null
        override fun users() = emptyList<DirectoryUser>()
        override fun groups() = emptyList<DirectoryGroup>()
        override fun groupIdsOf(userId: Long) = emptyList<Long>()
        override fun memberIdsOf(groupId: Long) = emptyList<Long>()
    }

    private val descriptor = ExternalAppDescriptor(
        id = "myapp", name = "My App", description = "", i18nBundle = null, titleKey = "myapp.title", menuGroup = MenuItemDefId.MISC,
        roles = listOf("READER"), machinePrefix = null, machinePublic = emptyList(), binary = "myapp/bin/myapp",
    )

    @Test
    fun `a managed app gets the variables of the contract, its data dir owner only, its file if there`() {
        val baseDir = File(dir, "base")
        val envFile = File(dir, "env.txt")
        val binary = File(dir, "app.sh").apply {
            writeText("#!/bin/sh\nenv > '$envFile'\npwd > '$dir/pwd.txt'\necho 'PROJECTFORGE_APP_LISTENING 127.0.0.1:${health.address.port}'\nexec cat > /dev/null\n")
            setExecutable(true)
        }
        File(baseDir, "apps/myapp").mkdirs()
        File(baseDir, "apps/myapp/myapp.properties").writeText("MYAPP_X=1\n")
        val running = AppSupervisor(descriptor, ExternalAppSettings(binary = binary), baseDir, { true }, data).also { supervisor = it }
        running.start()
        val endpoint = waitFor { running.endpoint }
        assertEquals("http://127.0.0.1:${health.address.port}", endpoint.baseUrl)
        val env = envFile.readLines().filter { it.contains('=') }.associate { it.substringBefore('=') to it.substringAfter('=') }
        val dataDir = File(baseDir, "apps/myapp")
        assertEquals(dataDir.absolutePath, env[AppProcess.DATA_DIR_ENV])
        assertEquals(File(dataDir, "myapp.properties").absolutePath, env[AppProcess.CONFIG_FILE_ENV])
        assertTrue(env[AppProcess.DIRECTORY_URL_ENV]!!.startsWith("http://127.0.0.1:"), env.toString())
        assertFalse(env.containsKey("MYAPP_X"), "the file is the app's to read")
        assertEquals("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(dataDir.toPath())))
        assertEquals("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(dataDir.parentFile.toPath())))
        assertTrue(File(baseDir, "logs/apps").isDirectory, "a log directory of the apps")
        assertEquals(dataDir.canonicalPath, File(File(dir, "pwd.txt").readText().trim()).canonicalPath, "started in its data dir")
        assertEquals(AppMode.MANAGED, running.status.mode)
        assertTrue(running.status.ready)
        assertTrue(endpoint.systemAuthorization().startsWith("Bearer "))
    }

    @Test
    fun `an inactive app isn't started, an app off not supervised at all`() {
        val inactive = AppSupervisor(descriptor, ExternalAppSettings(binary = File(dir, "none")), File(dir, "base"), { false }, data)
            .also { supervisor = it }
        inactive.start()
        Thread.sleep(300)
        assertNull(inactive.endpoint)
        assertEquals(AppMode.OFF, inactive.status.mode)
        inactive.stop()
        val off = AppSupervisor(descriptor, ExternalAppSettings(mode = AppMode.OFF), File(dir, "base"), { true }, data)
        off.start()
        assertEquals(AppMode.OFF, off.status.mode)
        assertNull(AppStatusProvider("app-myapp", "myapp.title") { off.status }.status(), "no tile")
        off.stop()
    }

    @Test
    fun `the filter hands a request to the proxy of its app, the longest prefix first`() {
        val calls = mutableListOf<String>()
        fun proxy(name: String) = object : HttpFilter() {
            override fun doFilter(request: HttpServletRequest, response: HttpServletResponse, chain: FilterChain) {
                calls += name
            }
        }
        var made = 0
        val filter = ExternalAppFilter(listOf("/myapp", "/rsApiKey/my", "/rsApiKey/my/app", "/notrun")) {
            made++
            listOf(
                ExternalAppFilter.Route("/myapp", exact = true, proxy("web")),
                ExternalAppFilter.Route("/myapp/", exact = false, proxy("web")),
                ExternalAppFilter.Route("/rsApiKey/my/", exact = false, proxy("machine")),
                ExternalAppFilter.Route("/rsApiKey/my/app/", exact = false, proxy("other machine")),
            )
        }
        assertEquals(0, made, "the routes made on the first request")
        val statuses = mutableListOf<Int>()
        for (path in listOf("/myapp", "/myapp/x", "/rsApiKey/my/x", "/rsApiKey/my/app/x", "/myappx", "/rsApiKey/other/x", "/notrun/x", "/rsApiKey/my")) {
            val response = MockHttpServletResponse()
            filter.doFilter(MockHttpServletRequest("GET", path).also { it.contextPath = "" }, response) { _, _ -> calls += "chain" }
            statuses += response.status
        }
        assertEquals(1, made)
        assertEquals(listOf("web", "web", "machine", "other machine", "chain", "chain"), calls)
        assertEquals(404, statuses[6], "a path of an app not run")
        assertEquals(404, statuses[7])
    }

    private fun <T : Any> waitFor(value: () -> T?): T {
        val until = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < until) {
            value()?.let { return it }
            Thread.sleep(50)
        }
        return value() ?: throw AssertionError("not in time")
    }
}
