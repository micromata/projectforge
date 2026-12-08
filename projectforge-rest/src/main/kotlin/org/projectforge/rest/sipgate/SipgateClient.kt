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

package org.projectforge.rest.sipgate

import org.projectforge.framework.integration.HttpClientJson
import io.github.oshai.kotlinlogging.KotlinLogging
import jakarta.annotation.PostConstruct
import org.apache.commons.codec.binary.Base64
import org.projectforge.business.sipgate.SipgateConfiguration
import org.projectforge.framework.integration.IntegrationConfig
import org.projectforge.framework.integration.PooledHttpClients
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.client.ClientHttpRequestInterceptor
import org.springframework.stereotype.Service
import org.springframework.web.client.RestClient
import java.nio.charset.StandardCharsets
import java.time.ZonedDateTime

private val log = KotlinLogging.logger {}

/**
 *
 * @author K. Reinhard
 */
@Service
class SipgateClient {
  @Autowired
  internal lateinit var sipgateConfiguration: SipgateConfiguration

  /**
   * Only a dependency: the pooled client is created in [postConstruct] and reads the timeouts of the initialized
   * IntegrationConfig (otherwise the built-in defaults, ignoring projectforge.integration.clients.sipgate.*).
   */
  @Autowired
  private lateinit var integrationConfig: IntegrationConfig

  private var debugConsoleOutForTesting = false

  internal lateinit var restClient: RestClient

  class HttpException(val httpStatus: Any, message: String) : RuntimeException(message)

  @PostConstruct
  internal fun postConstruct() {
    val base64 = base64Credentials(tokenId = sipgateConfiguration.tokenId, token = sipgateConfiguration.token)
    // Pooled client with the timeouts of IntegrationConfig; no redirects: they would send the credentials elsewhere.
    restClient = createBuilder(sipgateConfiguration.baseUri, base64)
      .requestFactory(PooledHttpClients.requestFactory(IntegrationConfig.SIPGATE, disableRedirects = true))
      .build()
  }

  /**
   * @throws HttpException
   */
  internal fun <T : Any> execute(
    headersSpec: RestClient.RequestHeadersSpec<*>,
    expectedReturnClass: Class<T>,
    successStatus: HttpStatus = HttpStatus.OK
  ): T? {
    return headersSpec
      .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
      .accept(MediaType.APPLICATION_JSON)
      .acceptCharset(StandardCharsets.UTF_8)
      .ifNoneMatch("*")
      .ifModifiedSince(ZonedDateTime.now())
      .exchange { request, response ->
        val status = response.statusCode
        if (status.value() == successStatus.value()) {
          if (debugConsoleOutForTesting) {
            println("Success")
          }
          return@exchange response.bodyTo(expectedReturnClass)
        }
        // The caller logs (or swallows) the HttpException, so a warning is enough here.
        log.warn { "Sipgate answered $status instead of $successStatus: ${request.method} ${request.uri.path}" }
        if (debugConsoleOutForTesting) {
          println("Error: $status")
        }
        // The body of an error answer holds Sipgate's reason (e.g. which field is invalid): keep it for the log.
        val body = response.body.readNBytes(MAX_ERROR_BODY_BYTES).toString(StandardCharsets.UTF_8)
        val reason = if (body.isBlank()) "" else ": ${body.take(500)}"
        throw HttpException(status, "Error response: $status$reason")
      }
  }

  companion object {
    private const val MAX_ERROR_BODY_BYTES = 4096

    internal fun base64Credentials(tokenId: String, token: String): String {
      return Base64.encodeBase64String("$tokenId:$token".toByteArray(Charsets.UTF_8))
    }

    /**
     * Without the request factory, so tests can bind a mock server.
     */
    internal fun createBuilder(baseUri: String, base64Credentials: String): RestClient.Builder {
      return HttpClientJson.restClientBuilder()
        .baseUrl(baseUri)
        .defaultHeader(HttpHeaders.AUTHORIZATION, "Basic $base64Credentials")
        .requestInterceptor(logRequest)
    }

    /** Method and url only: the headers hold the credentials. */
    private val logRequest = ClientHttpRequestInterceptor { request, body, execution ->
      log.debug { "Request: ${request.method} ${request.uri}" }
      execution.execute(request, body)
    }
  }
}
