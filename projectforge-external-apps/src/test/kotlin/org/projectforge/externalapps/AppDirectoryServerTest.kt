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

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Instant
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** The directory on its loopback port: the client token of the running app only. */
class AppDirectoryServerTest {
    private val now = Instant.ofEpochSecond(1_798_761_600)

    private var secret: String? = "a-secret-of-the-directory-tests-0123456789"

    private val data = object : DirectoryData {
        val erika = DirectoryUser(1, "Erika", "erika@example.org", true, listOf("erika"))
        override fun user(id: Long) = erika.takeIf { id == 1L }
        override fun group(id: Long) = null
        override fun users() = listOf(erika)
        override fun groups() = emptyList<DirectoryGroup>()
        override fun groupIdsOf(userId: Long) = emptyList<Long>()
        override fun memberIdsOf(groupId: Long) = emptyList<Long>()
    }

    private val server = AppDirectoryServer("myapp", AppDirectory(data), { secret }, { now })

    private val http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build()

    @AfterEach
    fun stop() {
        server.stop()
    }

    /** A client token as an app signs it (golden/client-token.json pins the form). */
    private fun token(secret: String, claims: String = """{"aud":"projectforge","contract_version":"1.0","exp":${now.epochSecond + 60},"iat":${now.epochSecond},"iss":"myapp","jti":"j","sub":"myapp"}"""): String {
        val b64 = Base64.getUrlEncoder().withoutPadding()
        val signing = b64.encodeToString("""{"alg":"HS256","typ":"myapp-client+jwt"}""".toByteArray()) + "." + b64.encodeToString(claims.toByteArray())
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(AppClientToken.key("myapp", secret), "HmacSHA256")) }
        return signing + "." + b64.encodeToString(mac.doFinal(signing.toByteArray()))
    }

    private fun get(path: String, authorization: String? = "Bearer ${token(secret!!)}", contract: String? = "1.0", method: String = "GET"): HttpResponse<String> {
        val request = HttpRequest.newBuilder(URI("${server.baseUrl}$path")).method(method, HttpRequest.BodyPublishers.noBody())
        authorization?.let { request.header("Authorization", it) }
        contract?.let { request.header("Platform-Contract", it) }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString())
    }

    @Test
    fun `on the loopback interface, with the contract header on every answer`() {
        assertTrue(server.baseUrl.matches(Regex("""http://127\.0\.0\.1:\d+""")), server.baseUrl)
        val answer = get("/directory/v1/users/1")
        assertEquals(200, answer.statusCode())
        assertEquals("1.0", answer.headers().firstValue("Platform-Contract").orElse(null))
        assertEquals("application/json", answer.headers().firstValue("Content-Type").orElse(null))
        assertTrue(answer.body().contains("\"status\":\"active\""), answer.body())
        val missing = get("/directory/v1/users/2")
        assertEquals(404, missing.statusCode())
        assertEquals("1.0", missing.headers().firstValue("Platform-Contract").orElse(null))
        assertEquals("1.0", get("/directory/v1/users/1", authorization = null).headers().firstValue("Platform-Contract").orElse(null))
    }

    @Test
    fun `the client token of the running app only`() {
        val other = "another-secret-of-the-directory-tests-012345"
        for ((note, authorization) in listOf(
            "none" to null,
            "another secret" to "Bearer ${token(other)}",
            "the secret itself as key" to "Bearer ${AppToken.signSystem("myapp", secret!!, now)}",
            "basic" to "Basic ${token(secret!!)}",
            "expired" to "Bearer ${token(secret!!, """{"aud":"projectforge","contract_version":"1.0","exp":${now.epochSecond},"iat":${now.epochSecond - 60},"iss":"myapp","jti":"j","sub":"myapp"}""")}",
        )) {
            assertEquals(401, get("/directory/v1/users/1", authorization = authorization).statusCode(), note)
        }
        val before = token(secret!!)
        secret = other // The app restarted with a secret of its own.
        assertEquals(401, get("/directory/v1/users/1", authorization = "Bearer $before").statusCode(), "a token of the run before")
        assertEquals(200, get("/directory/v1/users/1", authorization = "Bearer ${token(other)}").statusCode())
        secret = null // No app running.
        assertEquals(401, get("/directory/v1/users/1", authorization = "Bearer ${token(other)}").statusCode())
    }

    @Test
    fun `GET only, with the major version 1 of the contract`() {
        assertEquals(405, get("/directory/v1/users/1", method = "POST").statusCode())
        assertEquals(405, get("/directory/v1/users/1", method = "DELETE").statusCode())
        assertEquals(400, get("/directory/v1/users/1", contract = null).statusCode())
        assertEquals(400, get("/directory/v1/users/1", contract = "2.0").statusCode())
        assertEquals(200, get("/directory/v1/users/1", contract = "1.4").statusCode())
        assertEquals(400, get("/directory/v1/users/1/visible-users?limit=0").statusCode())
        assertEquals(200, get("/directory/v1/users/1/visible-users?q=eri").statusCode())
    }
}
