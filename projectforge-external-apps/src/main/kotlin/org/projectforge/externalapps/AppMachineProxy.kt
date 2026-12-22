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

import io.github.oshai.kotlinlogging.KotlinLogging
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpFilter
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import java.net.URI
import java.net.URISyntaxException
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.time.Duration
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

private val log = KotlinLogging.logger {}

/**
 * Forwards the machine API of an app (its `machine.prefix` below `/rsApiKey/`, e.g. the uploads of CI pipelines with an
 * API key of the app) to the app (`/apikey/v1/…`), and the paths of `machine.public` ([publicPaths]) without a key.
 *
 * What reaches the app: the method, the path below [prefix] in its plain form ([AppProxies.plainPath]), the query, the
 * key (`Authorization: Bearer <token>` or `X-Api-Key`, of the form of a token only: the app decides whether it is
 * one of its keys), the address of the caller ([clientAddress], as `X-Forwarded-For`, never the caller's own header),
 * the body as it is (its length given, at most [MAX_BODY_BYTES]) with its plain media type, and an id of the call.
 * Never the cookies or other headers. The app authenticates the key; its answer passes with its status (401, 403, 429
 * and `Retry-After` mean something to a machine client), JSON or text, at most [MAX_ANSWER_BYTES]; its errors (5xx) become a
 * 502 without its body. At most [MAX_CALLS] at a time; no circuit breaker (a failing machine client must not pause the
 * users).
 * @param name The name of the app, in the refusals (plain text, read in the log of a machine client).
 * @param prefix `machine.prefix` of the descriptor, e.g. `/rsApiKey/myapp/`.
 */
class AppMachineProxy(
    private val name: String,
    private val prefix: String,
    private val publicPaths: Collection<String> = emptyList(),
    /** Null while the app isn't healthy. */
    private val endpoint: () -> ExternalAppEndpoint?,
    /** Nothing passes (403) while the app is inactive. */
    private val active: () -> Boolean,
    /** Whether the caller's network may call (`machine.allowedNetworks`, the client address by the trusted proxies). */
    private val allowedFrom: (HttpServletRequest) -> Boolean,
    /**
     * The address of the caller by the trusted proxies of ProjectForge (null: unknown), sent as `X-Forwarded-For`: the
     * app may count the wrong keys per caller by it (it trusts the loopback, `PROJECTFORGE_APP_TRUSTED_PROXIES`).
     */
    private val clientAddress: (HttpServletRequest) -> String? = { null },
    private val httpClient: HttpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(5))
        .followRedirects(HttpClient.Redirect.NEVER)
        .build(),
) : HttpFilter() {
    private val slots = Semaphore(MAX_CALLS)

    /** Never the chain: the paths below [prefix] are the app's only. */
    override fun doFilter(request: HttpServletRequest, response: HttpServletResponse, chain: FilterChain) {
        handle(request, response)
    }

    private fun handle(request: HttpServletRequest, response: HttpServletResponse) {
        val raw = request.requestURI.removePrefix(request.contextPath)
        val path = if (raw.startsWith(prefix)) AppProxies.plainPath(raw.removePrefix(prefix)) else null
        if (path == null) {
            return plain(response, HttpServletResponse.SC_BAD_REQUEST, "invalid path")
        }
        if (!active()) {
            // Switched off: as its pages (AppWebProxy), the machine API isn't there (dev-docs/external-apps.md).
            return plain(response, HttpServletResponse.SC_NOT_FOUND, "not found")
        }
        if (!allowedFrom(request)) {
            log.warn { "External app $name, machine API: a call refused, its address isn't in machine.allowedNetworks." }
            return plain(response, HttpServletResponse.SC_FORBIDDEN, "not allowed from this network")
        }
        // No key of the form of a token: refused here, before a slot and a call of the app. A public path needs none
        // (e.g. a script a server fetches before it has its configuration) and gets none.
        val public = request.method == "GET" && path in publicPaths
        val bearer = request.getHeader("Authorization")?.trim()?.takeIf { !public && BEARER_TOKEN.matches(it) }
        val headerKey = request.getHeader("X-Api-Key")?.trim()?.takeIf { !public && TOKEN.matches(it) }
        if (!public && bearer == null && headerKey == null) {
            return plain(response, HttpServletResponse.SC_UNAUTHORIZED, "invalid API key")
        }
        val endpoint = endpoint() ?: return unavailable(response)
        val query = request.queryString
        if (query != null && (query.length > AppProxies.MAX_QUERY_LENGTH || query.any { it.code < 0x21 || it.code > 0x7e })) {
            return plain(response, HttpServletResponse.SC_BAD_REQUEST, "invalid query")
        }
        val uri = try {
            URI("${endpoint.baseUrl}$SERVICE_PREFIX$path${query?.let { "?$it" } ?: ""}")
        } catch (_: URISyntaxException) {
            return plain(response, HttpServletResponse.SC_BAD_REQUEST, "invalid query")
        }
        val length = request.contentLengthLong
        val type = request.contentType?.trim()
        // A body without its length (chunked) would reach the app empty: e.g. an upload replacing data by nothing.
        if (length < 0 && (request.getHeader("Transfer-Encoding") != null || type != null)) {
            return plain(response, HttpServletResponse.SC_LENGTH_REQUIRED, "the length of the body is required (Content-Length)")
        }
        // Spring's FormContentFilter reads a form of a PUT, PATCH or DELETE before: it would reach the app empty.
        if (length > 0 && type != null && isForm(type) && request.method != "POST") {
            return plain(response, HttpServletResponse.SC_UNSUPPORTED_MEDIA_TYPE, "send the body with its media type (Content-Type), not as a form")
        }
        if (length > MAX_BODY_BYTES || (length > 0 && (type == null || !MEDIA_TYPE.matches(type)))) {
            return plain(response, if (length > MAX_BODY_BYTES) HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE else HttpServletResponse.SC_UNSUPPORTED_MEDIA_TYPE, "invalid body")
        }
        if (!slots.tryAcquire(AppProxies.SLOT_WAIT_MILLIS, TimeUnit.MILLISECONDS)) {
            response.setHeader("Retry-After", "5")
            return plain(response, HttpServletResponse.SC_SERVICE_UNAVAILABLE, "busy")
        }
        try {
            forward(request, response, path, uri, length, type, bearer, headerKey, clientAddress(request))
        } finally {
            slots.release()
        }
    }

    private fun forward(
        request: HttpServletRequest,
        response: HttpServletResponse,
        path: String,
        uri: URI,
        length: Long,
        type: String?,
        bearer: String?,
        headerKey: String?,
        client: String?,
    ) {
        val id = AppProxies.newRequestId()
        response.setHeader(AppProxies.REQUEST_ID_HEADER, id)
        val builder = HttpRequest.newBuilder(uri)
            .timeout(Duration.ofSeconds(TIMEOUT_SECONDS))
            .header(AppProxies.REQUEST_ID_HEADER, id)
        // The key only in the form of a key: nothing else of the request's headers.
        bearer?.let { builder.header("Authorization", it) }
        headerKey?.let { builder.header("X-Api-Key", it) }
        // An ip literal only (clientAddress gives one): nothing of the request's own header.
        client?.takeIf { ADDRESS.matches(it) }?.let { builder.header("X-Forwarded-For", it) }
        if (length > 0) {
            builder.header("Content-Type", type!!).method(
                request.method,
                HttpRequest.BodyPublishers.fromPublisher(HttpRequest.BodyPublishers.ofInputStream { request.inputStream }, length),
            )
        } else {
            builder.method(request.method, HttpRequest.BodyPublishers.noBody())
        }
        val call = "${request.method} $prefix$path [$id]"
        val answer = try {
            BoundedHttp.send(httpClient, builder.build(), TIMEOUT_SECONDS, MAX_ANSWER_BYTES)
        } catch (ex: Exception) {
            log.warn { "External app $name, machine API: $call failed: ${ex.message}" }
            plain(response, HttpServletResponse.SC_BAD_GATEWAY, "no answer")
            return
        }
        val status = answer.statusCode()
        if (status >= 500 || status < 200 || status in 300..399) {
            log.warn { "External app $name, machine API: $call answered $status." }
            plain(response, HttpServletResponse.SC_BAD_GATEWAY, "failed")
            return
        }
        val answerType = answer.headers().firstValue("Content-Type").orElse("").substringBefore(';').trim().lowercase()
        val bytes = answer.body()
        if (bytes.isNotEmpty() && answerType !in ANSWER_TYPES) {
            log.error { "External app $name, machine API: $call answered '${answerType.take(100)}'." }
            plain(response, HttpServletResponse.SC_BAD_GATEWAY, "failed")
            return
        }
        response.status = status
        response.setHeader("Cache-Control", "no-store")
        response.setHeader("X-Content-Type-Options", "nosniff")
        answer.headers().firstValue("Retry-After").orElse(null)?.takeIf { RETRY_AFTER.matches(it) }?.let { response.setHeader("Retry-After", it) }
        if (bytes.isNotEmpty()) {
            response.contentType = "$answerType;charset=UTF-8"
            response.setContentLength(bytes.size)
            response.outputStream.write(bytes)
        }
    }

    private fun unavailable(response: HttpServletResponse) {
        response.setHeader("Retry-After", "30")
        plain(response, HttpServletResponse.SC_SERVICE_UNAVAILABLE, "not available")
    }

    /** A refusal of the proxy itself as plain text (a machine client shows it in its log). */
    private fun plain(response: HttpServletResponse, status: Int, text: String) {
        response.status = status
        response.contentType = "text/plain;charset=UTF-8"
        response.setHeader("Cache-Control", "no-store")
        response.outputStream.write("$name: $text\n".toByteArray())
    }

    companion object {
        /** The machine API of the app below its base url. */
        const val SERVICE_PREFIX = "/apikey/v1/"

        const val MAX_CALLS = 4

        /** The largest body (1 GB). */
        const val MAX_BODY_BYTES = 1L shl 30

        const val MAX_ANSWER_BYTES = 32L shl 20

        const val TIMEOUT_SECONDS = 600L

        private val ANSWER_TYPES = setOf("application/json", "text/plain")

        /** A token as RFC 6750 has it (b64token), long enough to be a key: nothing to escape in a header. */
        private val TOKEN = Regex("""[A-Za-z0-9._~+/-]{16,512}=*""")

        private val BEARER_TOKEN = Regex("""Bearer [A-Za-z0-9._~+/-]{16,512}=*""")

        /** An ip literal as clientAddress gives it (IPv4 dotted, IPv6 hex with colons), nothing to escape in a header. */
        private val ADDRESS = Regex("""[0-9a-fA-F.:]{2,45}""")

        /** A plain media type, a charset allowed. */
        private val MEDIA_TYPE = Regex("""[A-Za-z0-9][A-Za-z0-9.+-]{0,63}/[A-Za-z0-9][A-Za-z0-9.+-]{0,63}(; ?charset=[A-Za-z0-9_-]{1,40})?""")

        private val RETRY_AFTER = Regex("""[0-9]{1,5}""")

        internal fun isForm(type: String) = type.substringBefore(';').trim().equals("application/x-www-form-urlencoded", ignoreCase = true)
    }
}
