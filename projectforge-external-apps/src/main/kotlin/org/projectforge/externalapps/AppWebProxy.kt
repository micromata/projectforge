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
import org.projectforge.common.json.PfJsonMapper
import org.projectforge.framework.persistence.user.entities.PFUserDO
import java.net.URI
import java.net.URISyntaxException
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.nio.charset.StandardCharsets
import java.time.Duration
import java.util.Locale
import java.util.MissingResourceException
import java.util.ResourceBundle
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

private val log = KotlinLogging.logger {}

/**
 * Passes the pages of an app through: `<origin of ProjectForge>/<id>/...` ([prefix]) to the app without the prefix. The
 * pages are the app's, in a window of their own; they call the API of the app below `/<id>/api/`.
 *
 * - **The shell** (the pages, GET and HEAD) and **its assets** (`/<id>/assets/`) pass as the app answers them, its
 *   headers the app's (its CSP in place of the one of ProjectForge), without a token: the same for anybody. A page
 *   without a user logged in leads to the login of ProjectForge, which comes back to it (`returnUrl`).
 * - **The API** (`/<id>/api/v1/...`) for the user logged in only (the session of ProjectForge, its stay-logged-in
 *   cookie and its second factor, [login]), with a token signed for the user with the user's roles and groups:
 *   the roles of the moment, a logout of ProjectForge ends the access at once. Not from another site
 *   ([sameSite], as the REST API of ProjectForge), a state-changing call with the header [REQUEST_HEADER] besides (a
 *   page of another origin can't send it without CORS, which ProjectForge doesn't grant): no CSRF on the cookie of
 *   ProjectForge.
 * - Nothing else (`auth`, `platform`, `apikey` and the probes of the app): not found.
 *
 * What reaches the app: the method, the path (segments of letters, digits, `.`, `_`, `-` only: the same route on
 * both sides), the query, the body (JSON of at most [AppProxies.MAX_REQUEST_BYTES], or an upload of a plain media
 * type and a length given, streamed), the language of the user, an id of the call ([AppProxies.REQUEST_ID_HEADER])
 * and for the API the token. Never the cookies or other headers of the browser. What comes back: the status, the body
 * and the headers of [PASSED_HEADERS]; a 401 of the app (the token refused: a secret of another start, never the
 * session of the user), a redirect and its errors (5xx but 503) a 502 of its own; at most [AppProxies.MAX_CONCURRENT]
 * calls (and [AppProxies.MAX_UPLOADS] uploads) at a time, a circuit breaker on failures of the app.
 * @param prefix `/<id>`.
 */
class AppWebProxy(
    private val prefix: String,
    /** Null while the app isn't healthy. */
    private val endpoint: () -> ExternalAppEndpoint?,
    /**
     * Nothing passes (404, logged in or not, the API included) while the app is inactive or switched off as a feature
     * of ProjectForge (`projectforge.features`; its `FeatureFilter` covers `/rs`, `/rsPublic` and `/next` only).
     */
    private val enabled: () -> Boolean,
    /** The user logged in at ProjectForge (`LoginService.checkLogin`), null if none; registered for the call until [done]. */
    private val login: (HttpServletRequest, HttpServletResponse) -> PFUserDO?,
    /** Ends what [login] registered for the call (the user of the thread). */
    private val done: () -> Unit,
    /** The roles of the user in the app ([AppRoles]). */
    private val roles: (PFUserDO) -> Collection<String>,
    /** The ids of the groups of ProjectForge of the user. */
    private val groups: (PFUserDO) -> Collection<Long>,
    private val locale: (PFUserDO?) -> Locale?,
    /** Not a request another site initiated (`RestCsrfProtection.isSameSiteRequest`). */
    private val sameSite: (HttpServletRequest) -> Boolean,
    private val httpClient: HttpClient = defaultHttpClient(),
    private val breaker: CircuitBreaker = CircuitBreaker(threshold = 5, openMillis = 30_000L),
    private val timeoutSeconds: Long = AppProxies.TIMEOUT_SECONDS,
) : HttpFilter() {
    private val slots = Semaphore(AppProxies.MAX_CONCURRENT)
    private val uploadSlots = Semaphore(AppProxies.MAX_UPLOADS)

    override fun doFilter(request: HttpServletRequest, response: HttpServletResponse, chain: FilterChain) {
        // Never the chain: /<id>/... is the app's only, nothing of ProjectForge answers there.
        if (!enabled()) {
            // The status only, as the FeatureFilter: the error page of ProjectForge would log an error for each request.
            response.status = HttpServletResponse.SC_NOT_FOUND
            return
        }
        val route = routeOf(prefix, request.requestURI.removePrefix(request.contextPath))
        when (route) {
            null -> response.sendError(HttpServletResponse.SC_NOT_FOUND)
            is Route.Base -> {
                // As the app would: the start page with the slash, the query kept.
                response.status = HttpServletResponse.SC_MOVED_PERMANENTLY
                response.setHeader("Location", "${request.contextPath}$prefix/${request.queryString?.let { "?$it" } ?: ""}")
            }
            is Route.Asset -> if (readOnly(request.method)) forward(request, response, route.path, null, null) else notAllowed(response)
            is Route.Page -> if (readOnly(request.method)) page(request, response, route.path) else notAllowed(response)
            is Route.Api -> api(request, response, route.path)
        }
    }

    /** A page: the shell for a user logged in, else the login of ProjectForge leading back to it. */
    private fun page(request: HttpServletRequest, response: HttpServletResponse, path: String) {
        try {
            val user = login(request, response)
            if (user == null) {
                val back = "$prefix$path${request.queryString?.let { "?$it" } ?: ""}"
                response.status = HttpServletResponse.SC_FOUND
                response.setHeader("Cache-Control", "no-store")
                response.setHeader("Location", "${request.contextPath}$LOGIN_URL?returnUrl=${URLEncoder.encode(back, StandardCharsets.UTF_8)}")
                return
            }
            forward(request, response, path, user, null)
        } finally {
            done()
        }
    }

    /** A call of the API: of a page of ProjectForge's origin, by the user logged in, with the token of the user. */
    private fun api(request: HttpServletRequest, response: HttpServletResponse, path: String) {
        if (request.method !in API_METHODS) {
            notAllowed(response)
            return
        }
        if (!sameSite(request) || (!readOnly(request.method) && request.getHeader(REQUEST_HEADER) != "1")) {
            log.warn { "External app web: ${request.method} $prefix$path refused, not of a page of ProjectForge (Sec-Fetch-Site ${request.getHeader("Sec-Fetch-Site")})." }
            error(response, null, HttpServletResponse.SC_FORBIDDEN, AppProxies.KEY_ACCESS_DENIED)
            return
        }
        try {
            val user = login(request, response)
                ?: return error(response, null, HttpServletResponse.SC_UNAUTHORIZED, AppProxies.KEY_NOT_LOGGED_IN)
            forward(request, response, path, user) { it.authorization(user.id!!, roles(user), groups(user)) }
        } finally {
            done()
        }
    }

    /**
     * Forwards the request to [path] of the app (with the token of [authorize] for the API, signed with the secret of
     * the endpoint it is sent to) and passes its answer back.
     */
    private fun forward(
        request: HttpServletRequest,
        response: HttpServletResponse,
        path: String,
        user: PFUserDO?,
        authorize: ((ExternalAppEndpoint) -> String)? = null,
    ) {
        val endpoint = endpoint() ?: return unavailable(response, user, AppProxies.KEY_NOT_AVAILABLE)
        val authorization = authorize?.invoke(endpoint)
        if (breaker.isOpen) {
            return unavailable(response, user, AppProxies.KEY_PAUSED)
        }
        val query = request.queryString
        val uri = try {
            if (query != null && (query.length > AppProxies.MAX_QUERY_LENGTH || query.any { it.code < 0x21 || it.code > 0x7e })) null
            else URI("${endpoint.baseUrl}$path${query?.let { "?$it" } ?: ""}")
        } catch (_: URISyntaxException) {
            null
        } ?: return error(response, user, HttpServletResponse.SC_BAD_REQUEST, AppProxies.KEY_INVALID_QUERY)
        val body = bodyOf(request)
        if (body is Body.Refused) {
            return error(response, user, body.status, body.key)
        }
        val callSlots = if (body is Body.Upload) uploadSlots else slots
        if (!callSlots.tryAcquire(AppProxies.SLOT_WAIT_MILLIS, TimeUnit.MILLISECONDS)) {
            log.warn { "External app web: all slots busy, ${request.method} $prefix$path refused." }
            return unavailable(response, user, AppProxies.KEY_BUSY)
        }
        try {
            send(request, response, path, uri, body, user, authorization)
        } finally {
            callSlots.release()
        }
    }

    private fun send(
        request: HttpServletRequest,
        response: HttpServletResponse,
        path: String,
        uri: URI,
        body: Body,
        user: PFUserDO?,
        authorization: String?,
    ) {
        val timeout = if (body is Body.Upload) AppProxies.UPLOAD_TIMEOUT_SECONDS else timeoutSeconds
        val id = AppProxies.newRequestId()
        response.setHeader(AppProxies.REQUEST_ID_HEADER, id)
        val call = "${request.method} $prefix$path [$id]"
        val builder = HttpRequest.newBuilder(uri)
            .timeout(Duration.ofSeconds(timeout))
            .header(AppProxies.REQUEST_ID_HEADER, id)
        authorization?.let { builder.header("Authorization", it) }
        request.getHeader("Accept")?.takeIf { it.length <= 200 && it.all { c -> c.code in 0x20..0x7e } }?.let { builder.header("Accept", it) }
        locale(user)?.toLanguageTag()?.takeIf { LANGUAGE_TAG.matches(it) }?.let { builder.header("Accept-Language", it) }
        when (body) {
            is Body.Upload -> builder.header("Content-Type", body.type).method(
                request.method,
                HttpRequest.BodyPublishers.fromPublisher(HttpRequest.BodyPublishers.ofInputStream { request.inputStream }, body.length),
            )
            is Body.Read -> if (body.bytes == null) {
                builder.method(request.method, HttpRequest.BodyPublishers.noBody())
            } else {
                builder.header("Content-Type", JSON).method(request.method, HttpRequest.BodyPublishers.ofByteArray(body.bytes))
            }
            is Body.Refused -> throw IllegalStateException("a refused body forwarded")
        }
        val answer = try {
            BoundedHttp.send(httpClient, builder.build(), timeout, AppProxies.MAX_DOWNLOAD_BYTES)
        } catch (ex: BoundedHttp.LimitExceeded) {
            log.warn { "External app web: $call: ${ex.message}" }
            return error(response, user, HttpServletResponse.SC_BAD_GATEWAY, AppProxies.KEY_NO_ANSWER)
        } catch (ex: Exception) {
            if (body !is Body.Upload) {
                breaker.failure()
            }
            log.warn { "External app web: $call failed: ${ex.message}" }
            return error(response, user, HttpServletResponse.SC_BAD_GATEWAY, AppProxies.KEY_NO_ANSWER)
        }
        val status = answer.statusCode()
        when {
            status == HttpServletResponse.SC_UNAUTHORIZED -> {
                // The token of ProjectForge refused (a secret of another start, a clock off), never the session of the
                // user: not a 401 to the browser, the app's pages would send the user to the login again and again.
                breaker.failure()
                log.error { "External app web: the app refused the token for $call." }
                return error(response, user, HttpServletResponse.SC_BAD_GATEWAY, AppProxies.KEY_REFUSED)
            }
            status == HttpServletResponse.SC_SERVICE_UNAVAILABLE -> Unit // Busy or not ready: its answer, tried again.
            status >= 500 || status < 200 || status in 300..399 -> {
                breaker.failure()
                log.warn { "External app web: $call answered $status." }
                return error(response, user, HttpServletResponse.SC_BAD_GATEWAY, AppProxies.KEY_FAILED)
            }
            else -> breaker.success()
        }
        response.status = status
        for (name in PASSED_HEADERS) {
            answer.headers().firstValue(name).orElse(null)
                ?.takeIf { it.length <= MAX_HEADER_LENGTH && it.all { c -> c.code in 0x20..0x7e } }
                ?.let { response.setHeader(name, it) }
        }
        val bytes = answer.body()
        if (bytes.isNotEmpty() && request.method != "HEAD") {
            response.setContentLength(bytes.size)
            response.outputStream.write(bytes)
        }
    }

    private sealed interface Body {
        class Read(val bytes: ByteArray?) : Body
        class Upload(val length: Long, val type: String) : Body
        class Refused(val status: Int, val key: String) : Body
    }

    /** None (a GET), JSON of at most [AppProxies.MAX_REQUEST_BYTES], or an upload of a plain media type and its length. */
    private fun bodyOf(request: HttpServletRequest): Body {
        val length = request.contentLengthLong
        val type = request.contentType?.trim()
        if (readOnly(request.method) || length == 0L || (length < 0 && type == null)) {
            return Body.Read(null)
        }
        if (type != null && isJson(type)) {
            if (length > AppProxies.MAX_REQUEST_BYTES) {
                return Body.Refused(HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE, AppProxies.KEY_TOO_LARGE)
            }
            val bytes = AppProxies.readAtMost(request.inputStream, AppProxies.MAX_REQUEST_BYTES)
                ?: return Body.Refused(HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE, AppProxies.KEY_TOO_LARGE)
            return Body.Read(bytes.takeIf { it.isNotEmpty() })
        }
        // Not a form: Spring's FormContentFilter reads a form of a PUT or DELETE before, it would reach the app empty.
        if (type == null || !UPLOAD_TYPE.matches(type) || AppMachineProxy.isForm(type)) {
            return Body.Refused(HttpServletResponse.SC_UNSUPPORTED_MEDIA_TYPE, AppProxies.KEY_UPLOAD_TYPE)
        }
        if (length <= 0 || length > AppProxies.MAX_UPLOAD_BYTES) {
            return Body.Refused(HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE, AppProxies.KEY_TOO_LARGE)
        }
        return Body.Upload(length, type)
    }

    private fun notAllowed(response: HttpServletResponse) {
        response.setHeader("Allow", "GET, HEAD")
        response.sendError(HttpServletResponse.SC_METHOD_NOT_ALLOWED)
    }

    /** An error of the proxy itself, as the app answers one: `{"message": the text of [key], "key": [key]}`. */
    private fun error(response: HttpServletResponse, user: PFUserDO?, status: Int, key: String) {
        response.status = status
        response.setHeader("Cache-Control", "no-store")
        response.contentType = "$JSON;charset=UTF-8"
        response.outputStream.write(PfJsonMapper.plain.writeValueAsBytes(mapOf("message" to text(user, key), "key" to key)))
    }

    private fun unavailable(response: HttpServletResponse, user: PFUserDO?, key: String) {
        response.setHeader("Retry-After", "$RETRY_AFTER_SECONDS")
        error(response, user, HttpServletResponse.SC_SERVICE_UNAVAILABLE, key)
    }

    private fun text(user: PFUserDO?, key: String): String = try {
        ResourceBundle.getBundle(BUNDLE, locale(user) ?: Locale.ENGLISH, NO_FALLBACK).getString(key)
    } catch (_: MissingResourceException) {
        "???$key???"
    }

    /** What a path below the prefix is. */
    sealed interface Route {
        /** `/<id>` itself: to the start page, `/<id>/`. */
        data object Base : Route
        data class Page(val path: String) : Route
        data class Asset(val path: String) : Route
        data class Api(val path: String) : Route
    }

    companion object {
        /** The header of a state-changing call of the API, sent by the pages of the app. */
        const val REQUEST_HEADER = "X-App-Request"

        /** The login of ProjectForge (Constants.NEXT_LOGIN_URL), back by `returnUrl`. */
        const val LOGIN_URL = "/next/login"

        /** The headers of an answer of the app passed to the browser (the shell's own policies among them). */
        val PASSED_HEADERS = listOf(
            "Content-Type", "Content-Security-Policy", "Cache-Control", "Referrer-Policy", "X-Frame-Options",
            "X-Content-Type-Options", "Content-Disposition", "Retry-After", "Content-Language", "Vary",
        )

        private val API_METHODS = setOf("GET", "HEAD", "POST", "PUT", "DELETE")

        /** First segments of the app that are neither a page nor the assets nor the API. */
        private val NOT_PASSED = setOf("auth", "platform", "apikey", "healthz", "readyz")

        private val SEGMENT = Regex("""[A-Za-z0-9_-][A-Za-z0-9._-]*""")

        /**
         * The route of [path] (the raw path of the request without the context path), null if none: below [prefix],
         * every segment one of [SEGMENT] (nothing encoded, no `.` or `..`, no parameters, no empty segment but a slash at
         * the end), so that it names the same route on both sides; the path for the app without [prefix].
         */
        fun routeOf(prefix: String, path: String): Route? {
            if (path == prefix) return Route.Base
            if (!path.startsWith("$prefix/") || path.length > 1000) return null
            val rest = path.removePrefix(prefix)
            val segments = rest.removePrefix("/").removeSuffix("/").split('/')
            if (rest != "/" && !segments.all { SEGMENT.matches(it) }) return null
            return when (val first = segments.first()) {
                "api" -> if (segments.size > 2 && segments[1] == "v1") Route.Api(rest) else null
                "assets" -> if (segments.size > 1) Route.Asset(rest) else null
                in NOT_PASSED -> null
                else -> if (first.startsWith(".")) null else Route.Page(rest)
            }
        }

        private fun readOnly(method: String) = method == "GET" || method == "HEAD"

        private const val JSON = "application/json"
        private fun isJson(contentType: String): Boolean = contentType.substringBefore(';').trim().equals(JSON, ignoreCase = true)

        private val UPLOAD_TYPE = Regex("""[A-Za-z0-9][A-Za-z0-9.+-]{0,63}/[A-Za-z0-9][A-Za-z0-9.+-]{0,63}""")
        private val LANGUAGE_TAG = Regex("""[A-Za-z0-9-]{1,35}""")
        private const val MAX_HEADER_LENGTH = 4096
        private const val RETRY_AFTER_SECONDS = 5
        private const val BUNDLE = "I18nResources"
        private val NO_FALLBACK: ResourceBundle.Control = ResourceBundle.Control.getNoFallbackControl(ResourceBundle.Control.FORMAT_PROPERTIES)

        private fun defaultHttpClient(): HttpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build()
    }
}
