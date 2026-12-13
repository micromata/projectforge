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

package org.projectforge.m_hub.contract

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.fail
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.TestFactory
import org.projectforge.m_hub.LaunchRules
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.time.Instant

/**
 * The golden files of the platform contract (`golden/` of the CVE-Pilot's repository, vendored into the test
 * resources): every case checked by the verifier of ProjectForge must give the outcome of the CVE-Pilot's verifier,
 * the identity or the class of the refusal. They are written for the product `cvepilot`; the verifier is the same for
 * `projectforge`.
 */
class GoldenFilesTest {
    private val mapper = JsonMapper.builder().build()

    private fun load(name: String): JsonNode =
        mapper.readTree(GoldenFilesTest::class.java.getResourceAsStream("/golden/$name")!!.readAllBytes())

    private val product = Product("cvepilot")

    private fun verifier(file: JsonNode, now: Long): PlatformVerifier {
        val jwks = load("platform-token.json")["jwks"]
        val keys = KeySet({ mapper.writeValueAsBytes(jwks) }, { Instant.ofEpochSecond(now) })
        // Every tenant of the cases is provisioned and active.
        return PlatformVerifier(
            product, file["issuer"].asString(), keys, { _, _ -> TenantStatus.ACTIVE },
            clock = { Instant.ofEpochSecond(now) }, reservedTenants = setOf("projectforge"),
        )
    }

    @TestFactory
    fun platformTokens(): List<DynamicTest> {
        val file = load("platform-token.json")
        return (file["cases"] as Iterable<JsonNode>).map { case ->
            DynamicTest.dynamicTest(case["name"].asString()) {
                val now = case["now"]?.asLong() ?: file["now"].asLong()
                val verifier = verifier(file, now)
                val profile = if (case["expect"].asString() == "system") Profile.SYSTEM else Profile.ACCESS
                check(case) { verifier.verifyAs(case["token"].asString(), profile) }
            }
        }
    }

    @TestFactory
    fun launchTokens(): List<DynamicTest> {
        val file = load("launch-token.json")
        return (file["cases"] as Iterable<JsonNode>).map { case ->
            DynamicTest.dynamicTest(case["name"].asString()) {
                val now = case["now"]?.asLong() ?: file["now"].asLong()
                check(case) { verifier(file, now).verifyAs(case["token"].asString(), Profile.LAUNCH) }
            }
        }
    }

    @TestFactory
    fun events(): List<DynamicTest> {
        val file = load("platform-event.json")
        return (file["cases"] as Iterable<JsonNode>).map { case ->
            DynamicTest.dynamicTest(case["name"].asString()) {
                val now = case["now"]?.asLong() ?: file["now"].asLong()
                val refused = case["refused"]?.asString()
                try {
                    val event = verifier(file, now).verifyEvent(case["token"].asString())
                    if (refused != null) fail<Unit>("accepted, refusal $refused expected")
                    val expected = case["event"]
                    assertEquals(expected["type"].asString(), event.type)
                    assertEquals(expected["tenant"].asString(), event.tenant.id)
                    assertEquals(expected["ignored"]?.asBoolean() == true, !event.known)
                    expected["user"]?.let { assertEquals(it.asString(), event.user) }
                    expected["group"]?.let { assertEquals(it.asString(), event.group) }
                    expected["name"]?.let { assertEquals(it.asString(), event.name) }
                    expected["sid"]?.let { assertEquals(it.asString(), event.sessionId) }
                } catch (ex: TokenRefusedException) {
                    if (refused == null) fail<Unit>("refused (${ex.refusal.code}: ${ex.reason}), accepted expected")
                    assertEquals(refused, ex.refusal.code, ex.reason)
                }
            }
        }
    }

    @TestFactory
    fun launchTargets(): List<DynamicTest> {
        val file = load("launch-token.json")
        val base = file["basePath"].asString()
        return (file["targets"] as Iterable<JsonNode>).map { case ->
            val target = case["target"]?.takeIf { !it.isNull }?.asString()
            DynamicTest.dynamicTest("target ${target}") {
                assertEquals(case["location"].asString(), LaunchRules.target(base, target))
            }
        }
    }

    @TestFactory
    fun launchOrigins(): List<DynamicTest> {
        val file = load("launch-token.json")
        val origins = (file["platformOrigins"] as Iterable<JsonNode>).map { it.asString() }
        return (file["origins"] as Iterable<JsonNode>).map { case ->
            val origin = case["origin"]?.takeIf { !it.isNull }?.asString()
            val site = case["secFetchSite"]?.takeIf { !it.isNull }?.asString()
            DynamicTest.dynamicTest("origin $origin, Sec-Fetch-Site $site") {
                val accepted = LaunchRules.fromPlatform(listOfNotNull(origin), site, origins)
                assertEquals(case["outcome"].asString() == "accepted", accepted)
            }
        }
    }

    private fun check(case: JsonNode, verify: () -> Identity) {
        val refused = case["refused"]?.asString()
        val identity = try {
            verify()
        } catch (ex: TokenRefusedException) {
            if (refused == null) fail<Unit>("refused (${ex.refusal.code}: ${ex.reason}), accepted expected")
            assertEquals(refused, ex.refusal.code, ex.reason)
            return
        }
        if (refused != null) fail<Unit>("accepted, refusal $refused expected")
        val expected = case["identity"]
        assertEquals(expected["profile"].asString(), identity.profile.name.lowercase())
        assertEquals(expected["issuer"].asString(), identity.issuer)
        assertEquals(expected["subject"].asString(), identity.subject)
        assertEquals(expected["tokenId"].asString(), identity.tokenId)
        assertEquals(expected["contractVersion"].asString(), identity.contractVersion)
        val tenant = expected["tenant"]
        if (tenant == null) {
            assertEquals(null, identity.tenant)
        } else {
            assertEquals(tenant["id"].asString(), identity.tenant?.id)
            assertEquals(tenant["name"]?.asString() ?: "", identity.tenant?.name)
        }
        assertEquals(expected["name"]?.asString() ?: "", identity.name)
        assertEquals(expected["email"]?.asString() ?: "", identity.email)
        assertEquals(expected["sessionId"]?.asString() ?: "", identity.sessionId)
        assertEquals(expected["actor"]?.asString() ?: "", identity.actor)
        assertEquals(expected["tenantAdmin"]?.asBoolean() ?: false, identity.tenantAdmin)
        assertEquals(expected["locale"]?.asString() ?: "", identity.locale)
        assertEquals(expected["tz"]?.asString() ?: "", identity.tz)
        val groups = (expected["groups"] as Iterable<JsonNode>?)?.map { GroupRef(it["id"].asString(), it["name"]?.asString() ?: "") } ?: emptyList()
        assertEquals(groups, identity.groups)
        expected["scopes"]?.let { scopes ->
            assertEquals((scopes as Iterable<JsonNode>).map { it.asString() }.toSet(), identity.scopes.map { product.scopeClaim(it) }.toSet())
        }
        assertTrue(identity.issuedAt.epochSecond > 0)
    }
}
