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
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.projectforge.common.json.PfJsonMapper
import tools.jackson.databind.JsonNode
import java.io.File
import java.time.Instant

/**
 * The tokens against the golden files of the contract of the first app (copies, `src/test/resources/golden/`), which
 * the app checks as well: both must give the same results. Their app is `cvepilot` ([GOLDEN_APP]).
 */
class GoldenFilesTest {
    private fun golden(name: String): JsonNode {
        val url = javaClass.getResource("/golden/$name") ?: throw AssertionError("Golden file not found: $name")
        return PfJsonMapper.plain.readTree(File(url.toURI()).readText())
    }

    private fun JsonNode.str(field: String): String? = get(field)?.takeUnless { it.isNull }?.asString()

    private fun JsonNode.strings(): List<String> = toList().map { it.asString() }

    /** The cases of [section], each with its index and note for the messages. */
    private fun JsonNode.cases(section: String): List<JsonNode> {
        val cases = get(section) ?: error("Section $section missing.")
        assertTrue(cases.size() > 0, "Section $section is empty.")
        return cases.toList()
    }

    private fun JsonNode.label(section: String, index: Int): String = "$section[$index] $this"

    @Test
    fun `service token`() {
        val golden = golden("service-token.json")
        val secret = golden.str("secret")!!
        golden.cases("sign").forEachIndexed { i, c ->
            val roles = c.get("roles")?.strings().orEmpty().reversed() // sorted by the token
            val issuedAt = Instant.ofEpochSecond(c.get("issuedAt").asLong())
            val token = when (c.str("type")) {
                "system" -> AppToken.signSystem(GOLDEN_APP, secret, issuedAt, c.str("id")!!).also { assertEquals(AppToken.SYSTEM, c.str("subject")) }
                "user" -> AppToken.signUser(GOLDEN_APP, secret, c.str("subject")!!, issuedAt, c.str("id")!!, roles,
                    c.get("groups")?.toList()?.map { it.asLong() }.orEmpty())
                else -> throw AssertionError("type ${c.str("type")}")
            }
            assertEquals(c.str("token"), token, c.label("sign", i))
            assertEquals(c.get("expiresAt").asLong(), c.get("issuedAt").asLong() + AppToken.TTL_SECONDS, c.label("sign", i))
        }
    }

    @Test
    fun `client token`() {
        val golden = golden("client-token.json")
        val key = AppClientToken.key(GOLDEN_APP, golden.str("secret")!!)
        assertEquals(golden.str("key"), key.joinToString("") { "%02x".format(it) })
        val sign = golden.get("sign")
        assertTrue(AppClientToken.verify(GOLDEN_APP, sign.str("token")!!, key, Instant.ofEpochSecond(sign.get("issuedAt").asLong())), "the token the app signs")
        golden.cases("verify").forEachIndexed { i, c ->
            val now = Instant.ofEpochSecond((c.get("now") ?: golden.get("now")).asLong())
            assertEquals(c.get("valid").asBoolean(), AppClientToken.verify(GOLDEN_APP, c.str("token")!!, key, now), c.label("verify", i))
        }
    }

    companion object {
        /** The app of the golden files. */
        const val GOLDEN_APP = "cvepilot"
    }
}
