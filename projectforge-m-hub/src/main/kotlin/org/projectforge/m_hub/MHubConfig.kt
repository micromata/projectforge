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

import org.projectforge.m_hub.contract.HttpJwksFetcher
import org.projectforge.m_hub.contract.KeySet
import org.projectforge.m_hub.contract.PlatformVerifier
import org.projectforge.m_hub.contract.Product
import org.projectforge.m_hub.contract.TenantBindings
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.context.annotation.Configuration
import java.net.URI

/**
 * ProjectForge as a product of the Micromata Hub (`dev-docs/m-hub.md`). Off by default; when on, the users and groups
 * are mirrored from the Hub and nobody logs in by password. Two modes:
 * - [Mode.CONNECTOR] (the architecture): the connector of the instance (Go, on the Product Kit) speaks the platform
 *   contract with the Hub and drives ProjectForge by its internal interface (`/internal/m-hub/…`, [MHubInternalRest]),
 *   authenticated by the secret of the instance:
 *   ```
 *   projectforge.m-hub.enabled=true
 *   projectforge.m-hub.internal-secret-file=/etc/projectforge/m-hub-internal.secret
 *   projectforge.m-hub.internal-port=8081
 *   ```
 * - [Mode.DIRECT] (the proof of concept): ProjectForge checks the Hub's tokens itself (provisioning, launch, events):
 *   ```
 *   projectforge.m-hub.mode=direct
 *   projectforge.m-hub.issuer=https://hub.example
 *   projectforge.m-hub.jwks-url=https://hub.example/.well-known/jwks.json
 *   projectforge.m-hub.launch-origins=https://hub.example
 *   ...
 *   ```
 */
@Configuration
@ConfigurationProperties(prefix = "projectforge.m-hub")
open class MHubConfig {
    /** ProjectForge as a product of the Hub. */
    var enabled: Boolean = false

    var mode: Mode = Mode.CONNECTOR

    enum class Mode { CONNECTOR, DIRECT }

    /**
     * The file of the secret of the instance, shared with its connector (at least 32 bytes, a file open to its owner
     * only): the connector's bearer token at the internal interface.
     */
    var internalSecretFile: String = ""

    /**
     * The port of the internal interface (a connector of Tomcat of its own, not routed by the ingress); 0: none, the
     * interface on the port of the application (development only). With a port, the interface answers there only, and
     * nothing else does.
     */
    var internalPort: Int = 0

    /**
     * The address the internal port binds to, e.g. `127.0.0.1` with the connector as a sidecar in the same pod; empty:
     * every address (then a NetworkPolicy lets only the connector in).
     */
    var internalAddress: String = ""

    /**
     * Where the login page of ProjectForge leads to: the connector's `/auth/login` (the kit sends it on to the Hub), by
     * default in the mode connector; the Hub's url in the mode direct.
     */
    var loginUrl: String = ""

    /** The issuer of the Hub's tokens (`iss`), compared exactly. */
    var issuer: String = ""

    /** The JWK Set of the Hub (https; http to a loopback address only). */
    var jwksUrl: String = ""

    /** The origins a launch may be posted from (contract 6.1), compared exactly, scheme and port included. */
    var launchOrigins: List<String> = emptyList()

    /** The base url of this ProjectForge, as the Hub knows it; the `iss` of its client tokens at the directory. */
    var publicUrl: String = ""

    /** The base url of the Hub's directory API (contract 7). */
    var directoryUrl: String = ""

    /** The ES256 key of the client tokens of ProjectForge at the directory (PKCS #8 PEM), a file open to its owner only. */
    var clientKeyFile: String = ""

    /** Where the logout of ProjectForge leads to (contract 6.3). */
    var logoutUrl: String = ""

    /**
     * The values of `amr` of a login at the Hub that count as a second factor of ProjectForge (e.g. `mfa,otp,hwk`); none
     * by default: the pages of ProjectForge behind its 2FA ask for it as before.
     */
    var trustedAmr: List<String> = emptyList()

    /**
     * The errors of the configuration, empty if valid or off. ProjectForge doesn't start with an invalid one.
     */
    fun errors(): List<String> {
        if (!enabled) return emptyList()
        val errors = mutableListOf<String>()
        if (mode == Mode.CONNECTOR) {
            if (internalSecretFile.isBlank()) errors += "projectforge.m-hub.internal-secret-file: required"
            if (internalPort < 0 || internalPort > 65535) errors += "projectforge.m-hub.internal-port: 0 or a port"
            return errors
        }
        if (issuer.isBlank() || issuer.trim() != issuer) errors += "projectforge.m-hub.issuer: required, without white space"
        for ((name, value) in listOf(
            "jwks-url" to jwksUrl, "public-url" to publicUrl, "directory-url" to directoryUrl, "logout-url" to logoutUrl,
        )) {
            try {
                HttpJwksFetcher.checkUrl(value)
            } catch (ex: IllegalArgumentException) {
                errors += "projectforge.m-hub.$name: ${ex.message}"
            }
        }
        if (launchOrigins.isEmpty()) errors += "projectforge.m-hub.launch-origins: at least one origin"
        launchOrigins.filterNot { isOrigin(it) }.forEach {
            errors += "projectforge.m-hub.launch-origins: \"$it\" is no origin (scheme://host[:port], nothing else)"
        }
        if (clientKeyFile.isBlank()) errors += "projectforge.m-hub.client-key-file: required"
        return errors
    }

    /** The login url of the login page, see [loginUrl]. */
    val effectiveLoginUrl: String
        get() = loginUrl.ifBlank { if (mode == Mode.CONNECTOR) CONNECTOR_LOGIN_URL else issuer.removeSuffix("/") + "/" }

    /** The verifier of the Hub's tokens for ProjectForge. */
    fun createVerifier(bindings: TenantBindings): PlatformVerifier =
        PlatformVerifier(Product.PROJECTFORGE, issuer, KeySet(HttpJwksFetcher(jwksUrl)), bindings)

    companion object {
        /** The login of the kit on the origin of the instance (contract 6.2: without OIDC to the Hub's open url). */
        const val CONNECTOR_LOGIN_URL = "/auth/login"

        /** An origin: scheme, host and an optional port, no path, query, fragment or user info. */
        fun isOrigin(value: String): Boolean {
            val uri = try {
                URI(value)
            } catch (ex: Exception) {
                return false
            }
            return (uri.scheme == "https" || uri.scheme == "http") && !uri.host.isNullOrEmpty() &&
                    uri.rawPath.isNullOrEmpty() && uri.rawQuery == null && uri.rawFragment == null &&
                    uri.rawUserInfo == null && value == "${uri.scheme}://${uri.rawAuthority}"
        }
    }
}
