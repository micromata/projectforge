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

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.projectforge.common.json.PfJsonMapper
import java.time.Instant
import java.util.Base64

/** The tokens of the calls of an app; their exact form is pinned by the golden file (GoldenFilesTest). */
class AppTokenTest {
    private val secret = "a-secret-of-the-token-tests-0123456789"

    @Test
    fun `a token has the claims an app checks`() {
        val token = AppToken.signUser("myapp", secret, "42", Instant.ofEpochSecond(1_000))
        val parts = token.split('.')
        assertEquals(3, parts.size)
        val claims = PfJsonMapper.plain.readTree(String(Base64.getUrlDecoder().decode(parts[1])))
        assertEquals("projectforge", claims.get("iss").asString())
        assertEquals("myapp", claims.get("aud").asString())
        assertEquals("42", claims.get("sub").asString())
        assertEquals("user", claims.get("typ").asString())
        assertEquals(1_000, claims.get("iat").asLong())
        assertEquals(1_060, claims.get("exp").asLong())
        assertEquals(22, claims.get("jti").asString().length)
        assertNotEquals(AppToken.signUser("myapp", secret, "42"), AppToken.signUser("myapp", secret, "42"), "a random jti each")
    }

    @Test
    fun `the groups of a user token are positive, distinct, sorted, at most MAX_GROUPS`() {
        fun groupsOf(token: String) = PfJsonMapper.plain.readTree(String(Base64.getUrlDecoder().decode(token.split('.')[1]))).get("groups")
        assertEquals(null, groupsOf(AppToken.signUser("myapp", secret, "42")), "no claim without groups")
        assertEquals(null, groupsOf(AppToken.signUser("myapp", secret, "42", groups = listOf(0L, -3L))))
        val many = groupsOf(AppToken.signUser("myapp", secret, "42", groups = (1L..2_000L).reversed().toList()))
        assertEquals(AppToken.MAX_GROUPS, many.size())
        assertEquals(1L, many.get(0).asLong())
        assertEquals(AppToken.MAX_GROUPS.toLong(), many.get(AppToken.MAX_GROUPS - 1).asLong())
    }

    @Test
    fun `a system token is of the system only, without roles`() {
        val claims = PfJsonMapper.plain.readTree(String(Base64.getUrlDecoder().decode(AppToken.signSystem("myapp", secret).split('.')[1])))
        assertEquals("system", claims.get("sub").asString())
        assertEquals("system", claims.get("typ").asString())
        assertEquals(null, claims.get("roles"))
        // A user token never for the system: an app would refuse it.
        assertThrows<IllegalArgumentException> { AppToken.signUser("myapp", secret, AppToken.SYSTEM) }
    }

    @Test
    fun `a short secret and a subject to escape are refused`() {
        assertThrows<IllegalArgumentException> { AppToken.signUser("myapp", "x".repeat(31), "42") }
        assertThrows<IllegalArgumentException> { AppToken.signSystem("myapp", "x".repeat(31)) }
        listOf("", "a\"b", "a\nb", "a b", "ü", "x".repeat(201)).forEach {
            assertThrows<IllegalArgumentException>(it) { AppToken.signUser("myapp", secret, it) }
        }
    }

    @Test
    fun `roles are sorted names, the audience an id of an app`() {
        fun claimsOf(token: String) = PfJsonMapper.plain.readTree(String(Base64.getUrlDecoder().decode(token.split('.')[1])))
        assertEquals(listOf("READER", "WRITER"), claimsOf(AppToken.signUser("myapp", secret, "42", roles = listOf("WRITER", "READER", "WRITER")))
            .get("roles").toList().map { it.asString() })
        assertThrows<IllegalArgumentException> { AppToken.signUser("myapp", secret, "42", roles = listOf("a\"b")) }
        listOf("", "MyApp", "my-app", "a\"").forEach {
            assertThrows<IllegalArgumentException>(it) { AppToken.signSystem(it, secret) }
        }
    }

    @Test
    fun `secrets are random and long enough`() {
        val secrets = List(10) { AppToken.generateSecret() }
        assertEquals(10, secrets.toSet().size)
        assertTrue(secrets.all { it.length == 43 && it.toByteArray().size >= AppToken.MIN_SECRET_LENGTH })
    }

    @Test
    fun `the endpoint never shows its secret`() {
        assertEquals("ExternalAppEndpoint(baseUrl=http://127.0.0.1:1)", ExternalAppEndpoint("http://127.0.0.1:1", secret, "myapp").toString())
    }
}
