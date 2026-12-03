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


package org.projectforge.rest.api

import io.github.oshai.kotlinlogging.KotlinLogging
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.projectforge.framework.persistence.user.api.ThreadLocalUserContext
import org.springframework.core.annotation.AnnotatedElementUtils
import org.springframework.web.method.HandlerMethod
import org.springframework.web.servlet.HandlerInterceptor

private val log = KotlinLogging.logger {}

/**
 * Deny by default for the api ([ApiPaths.V1]): an endpoint is only called if it declares a scope
 * ([ApiKeyScopeRequired]) and the request's api key has it. Registered by [ApiConfiguration].
 */
class ApiKeyScopeInterceptor : HandlerInterceptor {
    override fun preHandle(request: HttpServletRequest, response: HttpServletResponse, handler: Any): Boolean {
        val access = ThreadLocalUserContext.userContext?.apiKey
        if (access == null) {
            // The ApiKeyAuthenticationFilter wasn't passed: a misconfiguration, never let it through.
            log.error { "Api request ${request.requestURI} without api key in the user context, refused." }
            ApiResponses.sendError(response, HttpServletResponse.SC_UNAUTHORIZED, "Api key required.")
            return false
        }
        if (handler !is HandlerMethod) {
            ApiResponses.sendError(response, HttpServletResponse.SC_NOT_FOUND, "Not found.")
            return false
        }
        val required = getRequiredScope(handler)
        if (required == null) {
            log.error { "Api endpoint ${handler.beanType.name}#${handler.method.name} declares no @ApiKeyScopeRequired, refused." }
            ApiResponses.sendError(response, HttpServletResponse.SC_FORBIDDEN, "Access denied.")
            return false
        }
        if (!access.hasScope(required.value)) {
            log.warn { "Api request ${request.method} ${request.requestURI} refused: $access lacks scope ${required.value}." }
            ApiResponses.sendError(response, HttpServletResponse.SC_FORBIDDEN, "Access denied: the api key lacks the scope ${required.value}.")
            return false
        }
        return true
    }

    companion object {
        fun getRequiredScope(handler: HandlerMethod): ApiKeyScopeRequired? {
            return AnnotatedElementUtils.findMergedAnnotation(handler.method, ApiKeyScopeRequired::class.java)
                ?: AnnotatedElementUtils.findMergedAnnotation(handler.beanType, ApiKeyScopeRequired::class.java)
        }
    }
}
