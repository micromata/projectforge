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

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import jakarta.servlet.FilterChain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.projectforge.common.json.PfJsonMapper
import org.projectforge.framework.persistence.user.entities.PFUserDO
import org.projectforge.externalapps.AppWebProxy.Route
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import java.net.InetSocketAddress
import java.util.Base64
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The pages of an app passed through below `/myapp/` against a stub of the app: the routes (the shell,
 * its assets, the API, nothing else), the login of ProjectForge (a page leads to it and back, the API answers 401), the
 * token for the API only, the checks of another site, what is forwarded (never the cookies of the browser) and what
 * comes back (the headers of the app in place of ProjectForge's, its errors as a 502).
 */
class AppWebProxyTest {
    private lateinit var server: HttpServer

    private class Received(val method: String, val uri: String, val headers: Map<String, List<String>>, val body: String)

    private val received = CopyOnWriteArrayList<Received>()

    private var answer: (HttpExchange) -> Unit = {
        it.responseHeaders.add("Content-Security-Policy", "default-src 'none'; script-src 'self'")
        it.responseHeaders.add("Set-Cookie", "evil=1")
        reply(it, 200, "text/html; charset=utf-8", "<html>shell</html>")
    }

    private var endpoint: ExternalAppEndpoint? = null
    private var active = true
    private var user: PFUserDO? = PFUserDO().also { it.id = 42 }
    private var sameSite = true
    private var logins = 0
    private var dones = 0

    private lateinit var proxy: AppWebProxy

    @BeforeEach
    fun start() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            received.add(
                Received(
                    exchange.requestMethod, exchange.requestURI.toString(), exchange.requestHeaders.mapKeys { it.key.lowercase() },
                    String(exchange.requestBody.readAllBytes()),
                )
            )
            answer(exchange)
        }
        server.start()
        endpoint = ExternalAppEndpoint("http://127.0.0.1:${server.address.port}", SECRET, "myapp")
        proxy = AppWebProxy(
            prefix = "/myapp",
            endpoint = { endpoint },
            enabled = { active },
            login = { _, _ -> logins++; user },
            done = { dones++ },
            roles = { listOf("WRITER") },
            groups = { listOf(17L, 3L) },
            locale = { Locale.GERMAN },
            sameSite = { sameSite },
        )
    }

    @AfterEach
    fun stop() = server.stop(0)

    private fun request(method: String, uri: String, query: String? = null) = MockHttpServletRequest(method, uri).also {
        it.contextPath = ""
        it.queryString = query
        it.addHeader("Cookie", "JSESSIONID=the-session")
        it.addHeader("Authorization", "Basic c2VjcmV0")
    }

    private fun handle(request: MockHttpServletRequest): MockHttpServletResponse {
        val response = MockHttpServletResponse()
        // As SecurityHeaderFilter of ProjectForge before the filter.
        response.setHeader("Content-Security-Policy", "default-src 'self'; script-src 'self' 'unsafe-inline'")
        response.setHeader("X-Frame-Options", "SAMEORIGIN")
        proxy.doFilter(request, response, FilterChain { _, _ -> throw AssertionError("the chain of ProjectForge called") })
        return response
    }

    private fun key(response: MockHttpServletResponse) = PfJsonMapper.plain.readTree(response.contentAsByteArray).get("key").asString()

    @Test
    fun `the routes below the prefix`() {
        assertEquals(Route.Base, AppWebProxy.routeOf("/myapp", "/myapp"))
        assertEquals(Route.Page("/"), AppWebProxy.routeOf("/myapp", "/myapp/"))
        assertEquals(Route.Page("/cases/42"), AppWebProxy.routeOf("/myapp", "/myapp/cases/42"))
        assertEquals(Route.Asset("/assets/index-ab1.js"), AppWebProxy.routeOf("/myapp", "/myapp/assets/index-ab1.js"))
        assertEquals(Route.Api("/api/v1/cases/42"), AppWebProxy.routeOf("/myapp", "/myapp/api/v1/cases/42"))
        for (path in listOf(
            "/myappx", "/myapp//", "/myapp/cases//42", "/myapp/cases/%34%32", "/myapp/cases/..",
            "/myapp/./cases", "/myapp/cases;x=1", "/myapp/api", "/myapp/api/v1", "/myapp/api/v1/",
            "/myapp/api/v2/me", "/myapp/assets", "/myapp/auth/launch", "/myapp/auth/logout",
            "/myapp/platform/v1/events", "/myapp/apikey/x", "/myapp/healthz", "/myapp/readyz",
            "/myapp/.well-known/jwks.json", "/rs/myapp/x", "/myapp/" + "a/".repeat(500),
        )) {
            assertNull(AppWebProxy.routeOf("/myapp", path), path)
        }
    }

    @Test
    fun `a page passes for a user logged in, with the headers of the app and without a token`() {
        val response = handle(request("GET", "/myapp/cases/42", "tab=1"))
        assertEquals(200, response.status)
        assertEquals("<html>shell</html>", response.contentAsString)
        assertEquals("default-src 'none'; script-src 'self'", response.getHeader("Content-Security-Policy"))
        assertEquals("text/html; charset=utf-8", response.contentType)
        assertNull(response.getHeader("Set-Cookie"))
        val call = received.single()
        assertEquals("/cases/42?tab=1", call.uri)
        assertNull(call.headers["authorization"])
        assertNull(call.headers["cookie"])
        assertEquals(listOf("de"), call.headers["accept-language"])
        assertEquals(1, dones)
    }

    @Test
    fun `a page without a user leads to the login of ProjectForge and back`() {
        user = null
        val response = handle(request("GET", "/myapp/cases/42", "tab=1"))
        assertEquals(302, response.status)
        assertEquals("/next/login?returnUrl=%2Fmyapp%2Fcases%2F42%3Ftab%3D1", response.getHeader("Location"))
        assertTrue(received.isEmpty())
        assertEquals(1, dones)
    }

    @Test
    fun `the assets pass without a login`() {
        user = null
        val response = handle(request("GET", "/myapp/assets/index-ab1.js"))
        assertEquals(200, response.status)
        assertEquals("/assets/index-ab1.js", received.single().uri)
        assertEquals(0, logins)
    }

    @Test
    fun `the API for the user logged in, with a token of the user`() {
        answer = { reply(it, 200, "application/json", """{"user":{"id":"42"}}""") }
        val response = handle(request("GET", "/myapp/api/v1/me"))
        assertEquals(200, response.status)
        assertEquals("""{"user":{"id":"42"}}""", response.contentAsString)
        val call = received.single()
        assertEquals("/api/v1/me", call.uri)
        assertNull(call.headers["cookie"])
        val token = call.headers["authorization"]!!.single().removePrefix("Bearer ")
        val claims = PfJsonMapper.plain.readTree(String(Base64.getUrlDecoder().decode(token.split('.')[1])))
        assertEquals("42", claims.get("sub").asString())
        assertEquals("WRITER", claims.get("roles").get(0).asString())
        assertEquals("[3,17]", claims.get("groups").toString())
        assertEquals(1, dones)
    }

    @Test
    fun `a state-changing call of the API needs its header and the same site`() {
        answer = { reply(it, 201, "application/json", """{"id":7}""") }
        val post = { header: Boolean ->
            request("POST", "/myapp/api/v1/cases").also {
                it.contentType = "application/json"
                it.setContent("""{"title":"x"}""".toByteArray())
                if (header) it.addHeader(AppWebProxy.REQUEST_HEADER, "1")
            }
        }
        assertEquals(403, handle(post(false)).status)
        sameSite = false
        assertEquals(403, handle(post(true)).status)
        assertEquals(403, handle(request("GET", "/myapp/api/v1/me")).status)
        assertTrue(received.isEmpty())
        sameSite = true
        val response = handle(post(true))
        assertEquals(201, response.status)
        assertEquals("""{"title":"x"}""", received.single().body)
        assertEquals(listOf("application/json"), received.single().headers["content-type"])
    }

    @Test
    fun `an upload passes streamed with its type, a form is refused`() {
        answer = { reply(it, 200, "application/json", """{"stored":1}""") }
        val upload = { type: String ->
            request("PUT", "/myapp/api/v1/files/1").also {
                it.contentType = type
                it.setContent("PK-zip".toByteArray())
                it.addHeader(AppWebProxy.REQUEST_HEADER, "1")
            }
        }
        val form = handle(upload("application/x-www-form-urlencoded"))
        assertEquals(415, form.status)
        assertEquals(AppProxies.KEY_UPLOAD_TYPE, key(form))
        assertTrue(received.isEmpty())
        assertEquals(200, handle(upload("application/zip")).status)
        assertEquals("PK-zip", received.single().body)
        assertEquals(listOf("application/zip"), received.single().headers["content-type"])
    }

    @Test
    fun `the API without a user answers 401`() {
        user = null
        val response = handle(request("GET", "/myapp/api/v1/me"))
        assertEquals(401, response.status)
        assertEquals(AppProxies.KEY_NOT_LOGGED_IN, key(response))
        assertTrue(received.isEmpty())
    }

    @Test
    fun `the errors of the app`() {
        answer = { reply(it, 401, "application/json", """{"message":"no"}""") }
        handle(request("GET", "/myapp/api/v1/me")).let {
            assertEquals(502, it.status)
            assertEquals(AppProxies.KEY_REFUSED, key(it))
        }
        answer = { reply(it, 500, "application/json", """{"secret":"stack"}""") }
        handle(request("GET", "/myapp/api/v1/me")).let {
            assertEquals(502, it.status)
            assertEquals(AppProxies.KEY_FAILED, key(it))
        }
        answer = {
            it.responseHeaders.add("Retry-After", "7")
            reply(it, 503, "application/json", """{"message":"busy","key":"myapp.x"}""")
        }
        handle(request("GET", "/myapp/api/v1/me")).let {
            assertEquals(503, it.status)
            assertEquals("7", it.getHeader("Retry-After"))
        }
        answer = { reply(it, 404, "application/json", """{"key":"notFound"}""") }
        assertEquals(404, handle(request("GET", "/myapp/api/v1/cases/9")).status)
    }

    @Test
    fun `nothing else passes`() {
        assertEquals(404, handle(request("GET", "/myapp/auth/launch")).status)
        assertEquals(405, handle(request("POST", "/myapp/cases")).status)
        assertEquals(405, handle(request("PATCH", "/myapp/api/v1/cases/1")).status)
        handle(request("GET", "/myapp", "x=1")).let {
            assertEquals(301, it.status)
            assertEquals("/myapp/?x=1", it.getHeader("Location"))
        }
        assertTrue(received.isEmpty())
    }

    @Test
    fun `nothing passes while the plugin is inactive or switched off as a feature`() {
        active = false
        // The pages, the assets, the API, the base: 404, the status only, before any login.
        for ((method, path) in listOf(
            "GET" to "/myapp/cases", "GET" to "/myapp/", "GET" to "/myapp", "GET" to "/myapp/assets/app.js",
            "GET" to "/myapp/api/v1/me", "POST" to "/myapp/api/v1/cases/save",
        )) {
            val response = handle(request(method, path))
            assertEquals(404, response.status, "$method $path")
            assertNull(response.errorMessage, "$method $path")
            assertNull(response.getHeader("Location"), "$method $path")
        }
        assertEquals(0, logins)
        assertTrue(received.isEmpty())
        active = true
        assertEquals(200, handle(request("GET", "/myapp/cases")).status)
    }

    @Test
    fun `the app not healthy`() {
        endpoint = null
        assertEquals(503, handle(request("GET", "/myapp/cases")).status)
        assertEquals(1, dones)
    }

    private fun reply(exchange: HttpExchange, status: Int, type: String, body: String) {
        val bytes = body.toByteArray()
        exchange.responseHeaders.add("Content-Type", type)
        exchange.sendResponseHeaders(status, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
    }

    companion object {
        private const val SECRET = "a-secret-of-the-web-proxy-tests-0123456"
    }
}
