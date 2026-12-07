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

package org.projectforge.framework.integration

import com.sun.net.httpserver.HttpServer
import org.apache.hc.client5.http.impl.classic.HttpClients
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.web.client.RestClientException
import org.springframework.web.client.RestClient
import java.net.InetSocketAddress
import java.time.Duration

class DeadlineRequestFactoryTest {
    private lateinit var server: HttpServer

    private val client = HttpClients.createDefault()

    @BeforeEach
    fun startServer() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/fast") { exchange ->
            val body = "ok".toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        // Sends one byte every 100 ms: no single read waits long, but the whole response takes 10 s.
        server.createContext("/drip") { exchange ->
            exchange.sendResponseHeaders(200, 100)
            try {
                exchange.responseBody.use { out ->
                    repeat(100) {
                        out.write('x'.code)
                        out.flush()
                        Thread.sleep(100)
                    }
                }
            } catch (_: Exception) {
                // Client aborted.
            }
        }
        server.executor = java.util.concurrent.Executors.newCachedThreadPool()
        server.start()
    }

    @AfterEach
    fun stopServer() {
        server.stop(0)
        client.close()
    }

    @Test
    fun `slow response is aborted after the deadline`() {
        val restClient = restClient(Duration.ofMillis(500))
        val started = System.nanoTime()
        val e = runCatching { restClient.get().uri("/drip").retrieve().body(String::class.java) }.exceptionOrNull()
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        // Reading the body fails: RestClientException with the DeadlineTimeoutException as cause.
        assertTrue(e is RestClientException, "Expected RestClientException, got $e")
        assertTrue(IntegrationErrors.isTimeout(e!!), "Expected a timeout: $e")
        assertTrue(elapsedMs < 5_000, "Aborted after $elapsedMs ms")
    }

    @Test
    fun `fast responses are not affected`() {
        val restClient = restClient(Duration.ofMillis(500))
        repeat(3) {
            assertEquals("ok", restClient.get().uri("/fast").retrieve().body(String::class.java))
        }
        // Longer than the deadline: the deadlines of the finished requests must not abort anything.
        Thread.sleep(700)
        assertEquals("ok", restClient.get().uri("/fast").retrieve().body(String::class.java))
    }

    private fun restClient(deadline: Duration): RestClient {
        return RestClient.builder()
            .requestFactory(DeadlineRequestFactory(client, deadline))
            .baseUrl("http://127.0.0.1:${server.address.port}")
            .build()
    }
}
