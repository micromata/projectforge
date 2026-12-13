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

import org.projectforge.m_hub.contract.Product
import tools.jackson.databind.json.JsonMapper
import java.math.BigInteger
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.time.Instant
import java.util.Base64
import java.util.UUID

/** A Hub for the tests: an ES256 key of its own, its JWK Set, tokens of the profiles signed by it. */
class TestHub(val issuer: String = "https://hub.example", val product: Product = Product.PROJECTFORGE) {
    private val mapper = JsonMapper.builder().build()
    private val keyPair: KeyPair = KeyPairGenerator.getInstance("EC").run {
        initialize(ECGenParameterSpec("secp256r1"))
        generateKeyPair()
    }
    val kid = "test-1"

    fun jwks(): ByteArray {
        val pub = keyPair.public as ECPublicKey
        return mapper.writeValueAsBytes(
            mapOf("keys" to listOf(mapOf(
                "kty" to "EC", "crv" to "P-256", "kid" to kid, "use" to "sig", "alg" to "ES256",
                "x" to b64(unsigned(pub.w.affineX)), "y" to b64(unsigned(pub.w.affineY)),
            )))
        )
    }

    fun sign(typ: String, claims: Map<String, Any?>): String {
        val header = b64(mapper.writeValueAsBytes(mapOf("alg" to "ES256", "kid" to kid, "typ" to typ)))
        val payload = b64(mapper.writeValueAsBytes(claims.filterValues { it != null }))
        val input = "$header.$payload"
        val signature = Signature.getInstance("SHA256withECDSAinP1363Format").run {
            initSign(keyPair.private); update(input.toByteArray()); sign()
        }
        return "$input.${b64(signature)}"
    }

    fun systemToken(scope: String = "projectforge.provision", tenant: String? = null, now: Instant = Instant.now()) =
        sign("projectforge-system+jwt", base(now, 60) + mapOf(
            "sub" to "hub-provisioner", "scope" to scope,
            "tenant" to tenant?.let { mapOf("id" to it, "name" to "Acme") },
        ))

    fun launchToken(
        sub: String,
        tenant: String,
        groups: List<Pair<String, String>> = emptyList(),
        sid: String? = "sid-1",
        name: String = "Ann Example",
        email: String = "ann@acme.example",
        now: Instant = Instant.now(),
        jti: String = UUID.randomUUID().toString(),
    ) = sign("projectforge-launch+jwt", base(now, 30, jti) + mapOf(
        "sub" to sub, "tenant" to mapOf("id" to tenant, "name" to "Acme"), "name" to name, "email" to email,
        "sid" to sid, "groups" to groups.map { mapOf("id" to it.first, "name" to it.second) },
    ))

    fun accessToken(sub: String, tenant: String, now: Instant = Instant.now()) =
        sign("projectforge-access+jwt", base(now, 60) + mapOf("sub" to sub, "tenant" to mapOf("id" to tenant, "name" to "Acme")))

    fun event(tenant: String, type: String, payload: Map<String, Any?>, jti: String = UUID.randomUUID().toString(), now: Instant = Instant.now()) =
        sign("secevent+jwt", mapOf(
            "iss" to issuer, "aud" to product.audience, "iat" to now.epochSecond, "jti" to jti,
            "contract_version" to "1.0", "tenant" to mapOf("id" to tenant), "events" to mapOf(type to payload),
        ))

    private fun base(now: Instant, lifetime: Long, jti: String = UUID.randomUUID().toString()) = mapOf(
        "iss" to issuer, "aud" to product.audience, "iat" to now.epochSecond, "exp" to now.epochSecond + lifetime,
        "jti" to jti, "contract_version" to "1.0",
    )

    private fun b64(bytes: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    private fun unsigned(n: BigInteger): ByteArray {
        val bytes = n.toByteArray()
        return when {
            bytes.size == 32 -> bytes
            bytes.size > 32 -> bytes.copyOfRange(bytes.size - 32, bytes.size)
            else -> ByteArray(32 - bytes.size) + bytes
        }
    }
}
