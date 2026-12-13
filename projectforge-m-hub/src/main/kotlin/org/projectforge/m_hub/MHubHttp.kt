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

package org.projectforge.m_hub

import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.projectforge.m_hub.contract.ContractVersion
import tools.jackson.databind.json.JsonMapper
import java.util.Collections
import java.util.UUID

/**
 * The answers of the endpoints of the contract (sections 10.1 and 12): the header `Platform-Contract`, the
 * `X-Request-Id`, the error bodies `{"error": code}` (the events: `{"err": code}`), nothing of a reason.
 */
object MHubHttp {
    const val REQUEST_ID = "X-Request-Id"
    private val REQUEST_ID_PATTERN = Regex("^[A-Za-z0-9._-]{1,64}$")
    private val mapper = JsonMapper.builder().build()

    /** The request id of the caller if exactly one valid one is given, else a new one; set on the answer. */
    fun requestId(request: HttpServletRequest, response: HttpServletResponse): String {
        val given = Collections.list(request.getHeaders(REQUEST_ID) ?: Collections.emptyEnumeration())
        val id = given.singleOrNull()?.takeIf { REQUEST_ID_PATTERN.matches(it) } ?: UUID.randomUUID().toString()
        response.setHeader(REQUEST_ID, id)
        return id
    }

    /** The values of the header `Platform-Contract` of the request. */
    fun contractHeader(request: HttpServletRequest): List<String> =
        Collections.list(request.getHeaders(ContractVersion.HEADER) ?: Collections.emptyEnumeration())

    fun json(response: HttpServletResponse, status: Int, body: Any?) {
        response.status = status
        response.setHeader(ContractVersion.HEADER, ContractVersion.CURRENT)
        response.setHeader("Cache-Control", "no-store")
        if (body == null) return
        response.contentType = "application/json"
        response.characterEncoding = "UTF-8"
        response.outputStream.write(mapper.writeValueAsBytes(body))
    }

    fun error(response: HttpServletResponse, status: Int, code: String) {
        if (status == HttpServletResponse.SC_UNAUTHORIZED) {
            response.setHeader("WWW-Authenticate", "Bearer realm=\"projectforge\"")
        }
        if (status == HttpServletResponse.SC_SERVICE_UNAVAILABLE) {
            response.setHeader("Retry-After", "5")
        }
        json(response, status, mapOf("error" to code))
    }

    /** The bearer token of the request, null if there is none (or more than one header). */
    fun bearer(request: HttpServletRequest): String? {
        val headers = Collections.list(request.getHeaders("Authorization") ?: Collections.emptyEnumeration())
        val header = headers.singleOrNull() ?: return null
        if (!header.startsWith("Bearer ", ignoreCase = true)) return null
        return header.substring(7).trim().ifEmpty { null }
    }

    /**
     * The body of the request, at most [limit] bytes; null if it is longer.
     */
    fun body(request: HttpServletRequest, limit: Int): ByteArray? {
        val bytes = request.inputStream.readNBytes(limit + 1)
        return if (bytes.size > limit) null else bytes
    }
}
