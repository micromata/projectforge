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
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Instant
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * The directory as the supervisor wires it: its url in the environment of the managed app while it runs, the secret of
 * the run of the app running now, stopped with the supervision; a directory that can't be started leaves the app
 * without one.
 */
class ManagedDirectoryTest {
    private val now = Instant.now()

    @Volatile
    private var secret: String? = null

    private val data = object : DirectoryData {
        val erika = DirectoryUser(1, "Erika", "erika@example.org", true, listOf("erika"))
        override fun user(id: Long) = erika.takeIf { id == 1L }
        override fun group(id: Long) = null
        override fun users() = listOf(erika)
        override fun groups() = emptyList<DirectoryGroup>()
        override fun groupIdsOf(userId: Long) = emptyList<Long>()
        override fun memberIdsOf(groupId: Long) = emptyList<Long>()
    }

    private val directory = ManagedDirectory { AppDirectoryServer("myapp", AppDirectory(data), { secret }) }

    private val http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build()

    @AfterEach
    fun stop() {
        directory.stop()
    }

    /** A client token as an app signs it (golden/client-token.json pins the form). */
    private fun token(secret: String): String {
        val claims = """{"aud":"projectforge","contract_version":"1.0","exp":${now.epochSecond + 60},"iat":${now.epochSecond},"iss":"myapp","jti":"j","sub":"myapp"}"""
        val b64 = Base64.getUrlEncoder().withoutPadding()
        val signing = b64.encodeToString("""{"alg":"HS256","typ":"myapp-client+jwt"}""".toByteArray()) + "." + b64.encodeToString(claims.toByteArray())
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(AppClientToken.key("myapp", secret), "HmacSHA256")) }
        return signing + "." + b64.encodeToString(mac.doFinal(signing.toByteArray()))
    }

    private fun user(url: String, secret: String): Int {
        val request = HttpRequest.newBuilder(URI("$url/directory/v1/users/1")).header("Authorization", "Bearer ${token(secret)}")
            .header("Platform-Contract", "1.0").GET().build()
        return http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode()
    }

    @Test
    fun `its url in the environment while it runs, the secret of the running app`() {
        assertEquals(emptyMap<String, String>(), directory.env(), "before the start")
        directory.start()
        val url = directory.env()[AppProcess.DIRECTORY_URL_ENV]
        assertTrue(url != null && url.startsWith("http://127.0.0.1:"), "the url: $url")
        assertEquals(401, user(url!!, "a-secret-of-the-wiring-tests-0123456789"), "no app running")
        secret = "a-secret-of-the-wiring-tests-0123456789"
        assertEquals(200, user(url, secret!!), "the running app")
        assertEquals(401, user(url, "another-secret-of-the-wiring-tests-012345"), "a run before")
        directory.stop()
        assertEquals(emptyMap<String, String>(), directory.env(), "after the stop")
        assertThrows(IOException::class.java) { user(url, secret!!) }
    }

    @Test
    fun `a directory not started leaves the app without one`() {
        val failing = ManagedDirectory { throw IllegalStateException("no port") }
        failing.start()
        assertEquals(emptyMap<String, String>(), failing.env())
        failing.stop()
    }
}
