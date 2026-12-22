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

import io.github.oshai.kotlinlogging.KotlinLogging
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermission
import java.security.MessageDigest

private val log = KotlinLogging.logger {}

/**
 * The authentication of the internal interface (`/internal/m-hub/…`, mode connector): the bearer token of the
 * connector is the secret of the instance (a file, at least 32 bytes, open to its owner only), compared in constant
 * time. Read at the first call, again when the file changed (a rotation).
 */
@Component
class MHubInternalAuth {
    @Autowired
    private lateinit var service: MHubService

    private var secret: ByteArray? = null
    private var secretModified: Long = 0

    /** Whether the request carries the secret of the instance. False in any other mode or without a valid secret. */
    fun isConnector(request: HttpServletRequest): Boolean {
        if (!service.connector) return false
        val token = MHubHttp.bearer(request) ?: return false
        val expected = currentSecret() ?: return false
        return MessageDigest.isEqual(token.toByteArray(Charsets.UTF_8), expected)
    }

    @Synchronized
    private fun currentSecret(): ByteArray? {
        val path = Path.of(service.config.internalSecretFile)
        return try {
            val modified = Files.getLastModifiedTime(path).toMillis()
            if (secret == null || modified != secretModified) {
                secret = readSecret(path)
                secretModified = modified
            }
            secret
        } catch (ex: Exception) {
            log.error { "The secret of the internal interface (${service.config.internalSecretFile}) not readable: ${ex.message}" }
            null
        }
    }

    companion object {
        const val MIN_SECRET_BYTES = 32

        /** The secret of [path]: trimmed, at least [MIN_SECRET_BYTES] bytes, the file open to its owner only. */
        fun readSecret(path: Path): ByteArray {
            val real = path.toRealPath()
            require(Files.isRegularFile(real, LinkOption.NOFOLLOW_LINKS)) { "not a regular file" }
            runCatching { Files.getPosixFilePermissions(real) }.getOrNull()?.let { permissions ->
                val others = permissions - setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE)
                require(others.isEmpty()) { "open to others than its owner ($permissions)" }
            }
            val bytes = String(Files.readAllBytes(real), Charsets.UTF_8).trim().toByteArray(Charsets.UTF_8)
            require(bytes.size >= MIN_SECRET_BYTES) { "shorter than $MIN_SECRET_BYTES bytes" }
            return bytes
        }
    }
}

/**
 * With an internal port (`projectforge.m-hub.internal-port`), the internal interface answers there only, and nothing
 * else does: the port isn't routed by the ingress, and the application's port never reaches the interface.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
class MHubInternalPortFilter : OncePerRequestFilter() {
    @Autowired
    private lateinit var service: MHubService

    override fun doFilterInternal(request: HttpServletRequest, response: HttpServletResponse, chain: FilterChain) {
        val internalPort = service.config.internalPort
        val internalPath = (request.servletPath + (request.pathInfo ?: "")).startsWith(MHubInternalRest.PATH + "/")
        if (internalPort > 0 && (request.localPort == internalPort) != internalPath) {
            response.sendError(HttpServletResponse.SC_NOT_FOUND)
            return
        }
        chain.doFilter(request, response)
    }
}
