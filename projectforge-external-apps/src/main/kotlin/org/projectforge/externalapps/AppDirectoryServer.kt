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
import io.github.oshai.kotlinlogging.KotlinLogging
import java.net.InetAddress
import java.net.InetSocketAddress
import java.time.Instant
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

private val log = KotlinLogging.logger {}

/**
 * Serves the directory ([AppDirectory]) to the app [product] ProjectForge runs: on a port of its own of the loopback
 * interface (never reachable from outside, apart from the servlets of ProjectForge), its url given to the app by
 * `PROJECTFORGE_APP_DIRECTORY_URL`.
 * - Every call needs a client token ([AppClientToken]) of [product] signed with the key of the secret of the running
 *   app ([secret]; none while none runs: every call refused with 401).
 * - GET only; the header `Platform-Contract` with the major version 1 on the call and on every answer.
 * @param secret The shared secret of the app running now, null if none.
 */
class AppDirectoryServer(
    private val product: String,
    private val directory: AppDirectory,
    private val secret: () -> String?,
    private val clock: () -> Instant = Instant::now,
) {
    private val server: HttpServer = HttpServer.create(InetSocketAddress(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)), 0), BACKLOG)

    /**
     * A virtual thread per call: a local process holding connections open (a slow request, before its token is
     * read) doesn't stall the calls of the app.
     */
    private val executor: ExecutorService = Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("app-$product-directory-", 0).factory())

    /** The key of the last secret, computed once per secret. */
    @Volatile
    private var keyOf: Pair<String, ByteArray>? = null

    /** `http://127.0.0.1:<port>`. */
    val baseUrl: String
        get() = "http://127.0.0.1:${server.address.port}"

    init {
        server.executor = executor
        server.createContext("/") { exchange ->
            try {
                handle(exchange)
            } catch (ex: Exception) {
                // Neither the path nor the message: they may name users and search texts.
                log.error { "Directory of the external app $product: ${ex.javaClass.name} at ${ex.stackTrace.firstOrNull()}" }
                runCatching { send(exchange, 500, null) }
            } finally {
                exchange.close()
            }
        }
        server.start()
    }

    fun stop() {
        server.stop(0)
        executor.shutdownNow()
        executor.awaitTermination(STOP_MILLIS, TimeUnit.MILLISECONDS)
    }

    private fun handle(exchange: HttpExchange) {
        exchange.requestBody.close()
        if (exchange.requestMethod != "GET") {
            exchange.responseHeaders.set("Allow", "GET")
            send(exchange, 405, null)
            return
        }
        if (!authorized(exchange.requestHeaders.getFirst("Authorization"))) {
            send(exchange, 401, null)
            return
        }
        val contract = exchange.requestHeaders[CONTRACT_HEADER]
        if (contract?.size != 1 || contract[0].substringBefore('.') != AppClientToken.CONTRACT_MAJOR) {
            send(exchange, 400, null)
            return
        }
        val answer = directory.answer(exchange.requestURI.rawPath, exchange.requestURI.rawQuery)
        send(exchange, answer.status, answer.body)
    }

    private fun authorized(header: String?): Boolean {
        val token = header?.takeIf { it.startsWith(BEARER) }?.removePrefix(BEARER) ?: return false
        val current = secret() ?: return false
        val key = keyOf?.takeIf { it.first == current }?.second ?: AppClientToken.key(product, current).also { keyOf = current to it }
        return AppClientToken.verify(product, token, key, clock())
    }

    private fun send(exchange: HttpExchange, status: Int, body: ByteArray?) {
        exchange.responseHeaders.set(CONTRACT_HEADER, CONTRACT_VERSION)
        exchange.responseHeaders.set("Cache-Control", "no-store")
        if (body == null) {
            exchange.sendResponseHeaders(status, -1)
            return
        }
        exchange.responseHeaders.set("Content-Type", "application/json")
        exchange.sendResponseHeaders(status, body.size.toLong())
        exchange.responseBody.use { it.write(body) }
    }

    companion object {
        const val CONTRACT_HEADER = "Platform-Contract"

        const val CONTRACT_VERSION = "1.0"

        private const val BEARER = "Bearer "

        private const val BACKLOG = 32

        private const val STOP_MILLIS = 2_000L
    }
}
