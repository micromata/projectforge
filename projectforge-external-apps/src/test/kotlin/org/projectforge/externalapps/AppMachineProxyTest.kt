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
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The machine API forwarded ([AppMachineProxy]): the path below `/rsApiKey/myapp/` to `/apikey/v1/`, the key
 * and the body as they are, nothing else of the request; the answer with its status (401, 429 and Retry-After pass),
 * the errors of the app a 502.
 */
class AppMachineProxyTest {
    private lateinit var server: HttpServer

    private class Received(val method: String, val uri: String, val headers: Map<String, List<String>>, val body: ByteArray)

    private val received = CopyOnWriteArrayList<Received>()
    private var answer: (HttpExchange) -> Unit = { reply(it, 200, "application/json", """{"stored":1}""") }
    private var allowed = true
    private var active = true
    private var client: String? = null
    private lateinit var proxy: AppMachineProxy

    @BeforeEach
    fun start() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            received.add(Received(exchange.requestMethod, exchange.requestURI.toString(),
                exchange.requestHeaders.mapKeys { it.key.lowercase() }, exchange.requestBody.readAllBytes()))
            answer(exchange)
        }
        server.start()
        val endpoint = ExternalAppEndpoint("http://127.0.0.1:${server.address.port}", "a-secret-of-the-proxy-tests-0123456789", "myapp")
        proxy = AppMachineProxy("MyApp", "/rsApiKey/myapp/", listOf(SCRIPT), endpoint = { endpoint }, active = { active },
            allowedFrom = { allowed }, clientAddress = { client })
    }

    @AfterEach
    fun stop() = server.stop(0)

    private fun upload(uri: String = "/rsApiKey/myapp/component/5/libraries", query: String? = "filename=bom.json", body: ByteArray = BODY) =
        MockHttpServletRequest("POST", uri).also {
            it.contextPath = ""
            it.queryString = query
            it.contentType = "application/json"
            it.setContent(body)
            it.addHeader("Authorization", "Bearer $KEY")
            it.addHeader("Cookie", "JSESSIONID=x")
            it.addHeader("X-Forwarded-For", "10.0.0.1")
        }

    private fun handle(request: MockHttpServletRequest): Pair<Boolean, MockHttpServletResponse> {
        val response = MockHttpServletResponse()
        var chained = false
        proxy.doFilter(request, response) { _, _ -> chained = true }
        return chained to response
    }

    @Test
    fun `the address of the caller is sent, never the caller's own header`() {
        client = "203.0.113.7"
        handle(upload().also { it.addHeader("X-Forwarded-For", "10.9.9.9") })
        assertEquals(listOf("203.0.113.7"), received.single().headers["x-forwarded-for"])
        received.clear()
        client = "2001:db8::1"
        handle(upload())
        assertEquals(listOf("2001:db8::1"), received.single().headers["x-forwarded-for"])
        received.clear()
        client = "1.2.3.4\r\nX: y"
        handle(upload())
        assertNull(received.single().headers["x-forwarded-for"])
    }

    @Test
    fun `an upload is forwarded with its key and body only`() {
        val (goOn, response) = handle(upload())
        assertEquals(false, goOn)
        assertEquals(200, response.status)
        assertEquals("""{"stored":1}""", response.contentAsString)
        val r = received.single()
        assertEquals("POST", r.method)
        assertEquals("/apikey/v1/component/5/libraries?filename=bom.json", r.uri)
        assertEquals("Bearer $KEY", r.headers["authorization"]?.single())
        assertEquals("application/json", r.headers["content-type"]?.single())
        assertNull(r.headers["cookie"])
        assertNull(r.headers["x-forwarded-for"])
        assertTrue(BODY.contentEquals(r.body))
    }

    @Test
    fun `a key not of the form of a token is not forwarded, the app decides on the others`() {
        val request = upload().also {
            it.removeHeader("Authorization")
            it.addHeader("Authorization", "Basic dXNlcjpwYXNz")
            it.addHeader("X-Api-Key", "short\r\nX: y")
        }
        // Refused by the proxy, the app not asked.
        assertEquals(401, handle(request).second.status)
        assertEquals("MyApp: invalid API key\n", handle(request).second.contentAsString)
        assertEquals(0, received.size)
        handle(upload().also { it.removeHeader("Authorization"); it.addHeader("X-Api-Key", KEY) })
        assertEquals(KEY, received.single().headers["x-api-key"]?.single())
        assertNull(received.single().headers["authorization"])
    }

    @Test
    fun `a form of a PUT is refused (Spring reads it before), of a POST passed`() {
        val form = { method: String -> upload().also { it.method = method; it.contentType = "application/x-www-form-urlencoded" } }
        assertEquals(415, handle(form("PUT")).second.status)
        assertEquals(415, handle(form("DELETE")).second.status)
        assertEquals(0, received.size)
        assertEquals(200, handle(form("POST")).second.status)
        assertTrue(BODY.contentEquals(received.single().body))
    }

    @Test
    fun `nothing passes while the app is switched off, never the chain`() {
        active = false
        val (chained, response) = handle(upload())
        assertEquals(false, chained)
        assertEquals(404, response.status, "as its pages")
        // The public paths neither.
        assertEquals(404, handle(MockHttpServletRequest("GET", "/rsApiKey/myapp/$SCRIPT").also { it.contextPath = "" }).second.status)
        assertEquals(0, received.size)
    }

    @Test
    fun `a public path is fetched without a key, a key sent is not forwarded, the networks checked`() {
        answer = { reply(it, 200, "text/plain; charset=utf-8", "#!/usr/bin/env bash") }
        val get = { MockHttpServletRequest("GET", "/rsApiKey/myapp/$SCRIPT").also { it.contextPath = "" } }
        handle(get()).second.let {
            assertEquals(200, it.status)
            assertEquals("#!/usr/bin/env bash", it.contentAsString)
        }
        handle(get().also { it.addHeader("Authorization", "Bearer $KEY") })
        assertEquals(listOf("/apikey/v1/$SCRIPT", "/apikey/v1/$SCRIPT"), received.map { it.uri })
        assertNull(received.last().headers["authorization"])
        // Another path or method needs a key as before.
        assertEquals(401, handle(MockHttpServletRequest("POST", "/rsApiKey/myapp/$SCRIPT").also { it.contextPath = "" }).second.status)
        assertEquals(401, handle(MockHttpServletRequest("GET", "/rsApiKey/myapp/scripts/other.sh").also { it.contextPath = "" }).second.status)
        allowed = false
        assertEquals(403, handle(get()).second.status)
        assertEquals(2, received.size)
    }

    @Test
    fun `the answers of the app pass with their status, its errors become a 502`() {
        answer = {
            it.responseHeaders.add("Retry-After", "7")
            reply(it, 429, "text/plain; charset=utf-8", "too many")
        }
        handle(upload()).second.let {
            assertEquals(429, it.status)
            assertEquals("7", it.getHeader("Retry-After"))
            assertEquals("too many", it.contentAsString)
        }
        answer = { reply(it, 500, "text/plain", "secret stack trace") }
        handle(upload()).second.let {
            assertEquals(502, it.status)
            assertTrue(!it.contentAsString.contains("secret"))
        }
        answer = { reply(it, 200, "text/html", "<script>") }
        assertEquals(502, handle(upload()).second.status)
    }

    @Test
    fun `refused outside the networks allowed, a body without its length, a charset taken`() {
        allowed = false
        assertEquals(403, handle(upload()).second.status)
        allowed = true
        val chunked = upload().also {
            it.addHeader("Transfer-Encoding", "chunked")
            it.setContent(null)
        }
        assertEquals(411, handle(chunked).second.status)
        assertEquals(0, received.size)
        assertEquals(200, handle(upload().also { it.contentType = "application/json; charset=utf-8" }).second.status)
        assertEquals("application/json; charset=utf-8", received.single().headers["content-type"]?.single())
    }

    @Test
    fun `refused a path not plain and a body of another form`() {
        assertEquals(400, handle(upload("/rsApiKey/myapp/component/%2e%2e/x")).second.status)
        assertEquals(400, handle(upload(query = "a=ä")).second.status)
        val form = upload().also { it.contentType = "application/json; x=y" }
        assertEquals(415, handle(form).second.status)
        assertEquals(0, received.size)
    }

    private fun reply(exchange: HttpExchange, status: Int, type: String, body: String) {
        val bytes = body.toByteArray()
        exchange.responseHeaders.add("Content-Type", type)
        exchange.sendResponseHeaders(status, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
    }

    companion object {
        private const val KEY = "myapp_0123456789abcdefghijABCDEFGHIJ0123456789abcd"
        private const val SCRIPT = "scripts/server.sh"
        private val BODY = """{"bomFormat":"CycloneDX","components":[]}""".toByteArray()
    }
}
