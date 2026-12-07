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

package org.projectforge.rest.config

import io.github.oshai.kotlinlogging.KotlinLogging
import jakarta.servlet.Filter
import jakarta.servlet.FilterChain
import jakarta.servlet.ServletRequest
import jakarta.servlet.ServletResponse
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.projectforge.rest.core.RestCsrfProtection
import java.io.File

private val log = KotlinLogging.logger {}

/**
 * Keeps an outdated projectforge-next (a browser tab opened before a deploy, or a cached page) from writing to this
 * backend: an old form doesn't know the fields a newer backend expects and may save an entry without them.
 *
 * Every build of the frontend has an id (`projectforge-next/scripts/pf-build-id.mjs`), packaged with the export as
 * `static/next/pf-build-id.txt` and sent with every call as [HEADER]. This filter
 * - answers every call with the id of the frontend this backend serves, so a tab learns that it is outdated (and
 *   reloads on its next navigation, see `components/shared/frontend-outdated-guard.tsx`);
 * - refuses a state changing call under `/rs` of another id with 409 and `{"frontendOutdated":true}`, before it
 *   reaches any endpoint. The form stays as it is until the user reloads. Except the reads that are POSTs
 *   ([READING_POSTS]: lists, searches).
 *
 * Calls without the header (the mobile app, scripts) are not checked, nor is anything without a packaged id (dev,
 * tests). `/rsPublic` (login, password reset) only gets the header: an outdated login page must not lock its user
 * out, the page after the login is a navigation and reloads anyway. The logout isn't refused either.
 */
class FrontendVersionFilter(
    /**
     * The id of the served frontend, null if there is none (dev, tests): the check is off then. Asked per call: an
     * exploded export (a run from the IDE) can be rebuilt under the running server.
     */
    private val servedBuildIdSupplier: () -> String? = NextFrontendBuild::id,
) : Filter {
    override fun doFilter(request: ServletRequest, response: ServletResponse, chain: FilterChain) {
        val httpRequest = request as HttpServletRequest
        val httpResponse = response as HttpServletResponse
        val servedBuildId = servedBuildIdSupplier()
        if (servedBuildId == null) {
            chain.doFilter(request, response)
            return
        }
        httpResponse.setHeader(HEADER, servedBuildId)
        val clientBuildId = httpRequest.getHeader(HEADER)
        if (clientBuildId.isNullOrBlank() || clientBuildId == servedBuildId || !isChecked(httpRequest)) {
            chain.doFilter(request, response)
            return
        }
        log.info { "Refused ${httpRequest.method} ${httpRequest.requestURI} of an outdated frontend (build $clientBuildId, served: $servedBuildId)." }
        httpResponse.status = HttpServletResponse.SC_CONFLICT
        httpResponse.contentType = "application/json"
        httpResponse.characterEncoding = "UTF-8"
        httpResponse.writer.write("""{"frontendOutdated":true}""")
    }

    private fun isChecked(request: HttpServletRequest): Boolean {
        if (!RestCsrfProtection.isStateChangingMethod(request.method)) {
            return false
        }
        val path = request.requestURI.removePrefix(request.contextPath ?: "")
        if (!path.startsWith("/rs/") || path == LOGOUT_PATH) {
            return false
        }
        return path.substringAfterLast('/') !in READING_POSTS
    }

    companion object {
        const val HEADER = "X-PF-Frontend-Build"
        private const val LOGOUT_PATH = "/rs/logout"

        /**
         * The last path segments of the calls that read with a POST (the filter or the query in the body): a list, its
         * page, a search, an autocompletion. They store at most the user's current filter, so an outdated frontend
         * may still make them; the tab learns from the answer that it is outdated anyway. A read missing here is only
         * refused (the dialog asks for a reload), nothing is lost: the list leans to refusing.
         */
        private val READING_POSTS = setOf("list", "listPage", "search", "ac", "preview", "stats", "query")
    }
}

/**
 * The id of the projectforge-next build packaged into this jar (see [FrontendVersionFilter]).
 *
 * Read once from a jar. An exploded export (`build/resources/main`, a run from the IDE) is rebuilt by every Gradle
 * build under the running server: the server then serves the new pages, and a cached id would mark every tab
 * outdated for good, even after a reload. So a file is read again whenever it changed.
 */
object NextFrontendBuild {
    private const val RESOURCE = "static/next/pf-build-id.txt"

    private val file: File? by lazy {
        NextFrontendBuild::class.java.classLoader.getResource(RESOURCE)
            ?.takeIf { it.protocol == "file" }
            ?.let { runCatching { File(it.toURI()) }.getOrNull() }
    }

    private val packagedId: String? by lazy {
        val id = NextFrontendBuild::class.java.classLoader.getResourceAsStream(RESOURCE)
            ?.use { it.readBytes().toString(Charsets.UTF_8).trim() }
            ?.takeIf { it.isNotEmpty() }
        if (id == null) {
            log.info { "No frontend build id packaged ($RESOURCE): writes of outdated frontends aren't refused." }
        } else {
            log.info { "Frontend build id: $id" }
        }
        id
    }

    @Volatile
    private var fileState: Pair<Long, String?>? = null

    /** Null if no export is packaged (dev, tests) or it has no id (built before the id was introduced). */
    val id: String?
        get() {
            val file = file ?: return packagedId
            val lastModified = file.lastModified() // 0 while the file is missing (a build in progress).
            fileState?.let { (modified, id) -> if (modified == lastModified) return id }
            val previous = fileState?.second ?: packagedId
            val id = runCatching { file.readText().trim() }.getOrNull()?.takeIf { it.isNotEmpty() }
            if (id != previous) {
                log.info { "Frontend build id changed (rebuilt export): $previous -> $id" }
            }
            fileState = lastModified to id
            return id
        }
}
