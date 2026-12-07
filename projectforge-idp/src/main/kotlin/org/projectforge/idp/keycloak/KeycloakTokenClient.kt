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

package org.projectforge.idp.keycloak

import org.projectforge.framework.integration.HttpClientJson
import io.github.oshai.kotlinlogging.KotlinLogging
import org.projectforge.framework.integration.IntegrationConfig
import org.projectforge.framework.integration.PooledHttpClients
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.http.HttpEntity
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.stereotype.Service
import org.springframework.util.LinkedMultiValueMap
import java.time.Instant

private val log = KotlinLogging.logger {}

/**
 * Fetches and caches OAuth2 client_credentials tokens from Keycloak.
 * Tokens are renewed automatically 30 seconds before expiry.
 */
@Service
@ConditionalOnProperty(name = ["projectforge.idp.provider"], havingValue = "keycloak", matchIfMissing = true)
open class KeycloakTokenClient(private val keycloakConfig: KeycloakConfig) {

    // Pooled client with timeouts (IntegrationConfig "idp"), created on first use after the configuration is read.
    private val restTemplate by lazy { HttpClientJson.restTemplate(PooledHttpClients.requestFactory(IntegrationConfig.IDP)) }

    @Volatile
    private var cachedToken: String? = null

    @Volatile
    private var tokenExpiresAt: Instant = Instant.EPOCH

    @Synchronized
    fun getAccessToken(): String {
        if (cachedToken != null && Instant.now().isBefore(tokenExpiresAt)) {
            return cachedToken!!
        }
        log.debug { "Fetching new Keycloak access token for realm '${keycloakConfig.realm}'" }
        val tokenUrl = "${keycloakConfig.serverUrl}/realms/${keycloakConfig.realm}/protocol/openid-connect/token"
        val headers = HttpHeaders().apply {
            contentType = MediaType.APPLICATION_FORM_URLENCODED
        }
        val body = LinkedMultiValueMap<String, String>().apply {
            add("grant_type", "client_credentials")
            add("client_id", keycloakConfig.clientId)
            add("client_secret", keycloakConfig.clientSecret)
        }
        val response = restTemplate.postForObject(
            tokenUrl,
            HttpEntity(body, headers),
            Map::class.java
        ) ?: throw IllegalStateException("Empty token response from Keycloak at $tokenUrl")

        val accessToken = response["access_token"] as? String
            ?: throw IllegalStateException("No 'access_token' in Keycloak token response")
        val expiresIn = (response["expires_in"] as? Number)?.toLong() ?: 60L

        cachedToken = accessToken
        tokenExpiresAt = Instant.now().plusSeconds(expiresIn - 30)
        log.debug { "Keycloak access token obtained, expires in ${expiresIn}s" }
        return accessToken
    }
}
