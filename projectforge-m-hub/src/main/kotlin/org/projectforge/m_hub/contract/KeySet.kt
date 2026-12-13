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

import io.github.oshai.kotlinlogging.KotlinLogging
import java.io.IOException
import java.math.BigInteger
import java.net.InetAddress
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.PublicKey
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.security.spec.RSAPublicKeySpec
import java.time.Duration
import java.time.Instant
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

private val log = KotlinLogging.logger {}

/** A public signing key of a JWK Set with the one algorithm it signs with (ES256 or RS256). */
class SigningKey(val key: PublicKey, val alg: String) {
    /** Whether [signature] is the signature of [input] by this key. */
    fun verify(input: ByteArray, signature: ByteArray): Boolean = try {
        when (alg) {
            "ES256" -> {
                // The JWS form (R || S, 32 bytes each, RFC 7518, section 3.4), not DER.
                if (signature.size != 64) return false
                Signature.getInstance("SHA256withECDSAinP1363Format").run {
                    initVerify(key); update(input); verify(signature)
                }
            }

            "RS256" -> Signature.getInstance("SHA256withRSA").run {
                initVerify(key); update(input); verify(signature)
            }

            else -> false
        }
    } catch (ex: java.security.GeneralSecurityException) {
        false
    }
}

/**
 * A JWK Set of a platform (docs/platform-contract.md, section 3.7): only public signing keys of type EC (P-256) or RSA
 * (2048 to 8192 bits), `use` absent or `sig`; at most 50 keys and 64 KB. A set with private or symmetric key parts is
 * refused as a whole; keys of another kind are skipped.
 */
object JwkSet {
    const val MAX_BYTES = 64 * 1024
    const val MAX_KEYS = 50
    private const val MAX_KEY_ID = 128
    private const val MIN_RSA_BITS = 2048
    private const val MAX_RSA_BITS = 8192

    class PrivateKeyPartsException(kid: String) : IOException("a key with private or symmetric parts: \"${Rules.short(kid)}\"")

    /** The keys by kid, and the number of keys skipped. */
    data class Parsed(val keys: Map<String, SigningKey>, val skipped: Int)

    private val p256: ECParameterSpec by lazy {
        AlgorithmParameters.getInstance("EC").run {
            init(ECGenParameterSpec("secp256r1"))
            getParameterSpec(ECParameterSpec::class.java)
        }
    }

    fun parse(body: ByteArray): Parsed {
        val set = try {
            StrictJson.parseObject(body)
        } catch (ex: JsonFormatException) {
            throw IOException("not a key set: ${ex.message}")
        }
        val keysValue = set.members["keys"] as? JsonValue.Arr ?: throw IOException("not a key set: no keys")
        if (keysValue.elements.size > MAX_KEYS) throw IOException("${keysValue.elements.size} keys, at most $MAX_KEYS")
        val keys = LinkedHashMap<String, SigningKey>()
        var skipped = 0
        for (element in keysValue.elements) {
            val raw = ClaimSet((element as? JsonValue.Obj)?.members ?: throw IOException("a key not an object"))
            val kid = stringOf(raw, "kid")
            if (kid.isEmpty() || kid.length > MAX_KEY_ID) throw IOException("a key without kid or with a kid too long")
            if (PRIVATE_PARTS.any { raw.raw(it) != null }) throw PrivateKeyPartsException(kid)
            if (keys.containsKey(kid)) throw IOException("the kid \"${Rules.short(kid)}\" twice")
            val key = publicKey(raw)
            if (key == null) {
                skipped++
                continue
            }
            keys[kid] = key
        }
        if (keys.isEmpty()) throw IOException("no usable key")
        return Parsed(keys, skipped)
    }

    private val PRIVATE_PARTS = listOf("d", "p", "q", "dp", "dq", "qi", "oth", "k")

    private fun stringOf(raw: ClaimSet, name: String): String = (raw.raw(name) as? JsonValue.Str)?.value ?: ""

    private fun publicKey(raw: ClaimSet): SigningKey? {
        val use = stringOf(raw, "use")
        if (use != "" && use != "sig") return null
        val alg = stringOf(raw, "alg")
        return when (stringOf(raw, "kty")) {
            "EC" -> {
                if (stringOf(raw, "crv") != "P-256" || (alg != "" && alg != "ES256")) return null
                val x = Jws.decodeBase64Url(stringOf(raw, "x"))
                val y = Jws.decodeBase64Url(stringOf(raw, "y"))
                if (x == null || y == null || x.size != 32 || y.size != 32) return null
                val point = ECPoint(BigInteger(1, x), BigInteger(1, y))
                if (!onP256(point)) return null
                val key = KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(point, p256)) as ECPublicKey
                SigningKey(key, "ES256")
            }

            "RSA" -> {
                if (alg != "" && alg != "RS256") return null
                val n = Jws.decodeBase64Url(stringOf(raw, "n"))
                val e = Jws.decodeBase64Url(stringOf(raw, "e"))
                if (n == null || e == null || e.isEmpty() || e.size > 4 || n.isEmpty() || n[0] == 0.toByte()) return null
                val modulus = BigInteger(1, n)
                val exponent = BigInteger(1, e)
                val bits = modulus.bitLength()
                if (bits < MIN_RSA_BITS || bits > MAX_RSA_BITS || exponent < BigInteger.valueOf(3) || !exponent.testBit(0)) {
                    return null
                }
                SigningKey(KeyFactory.getInstance("RSA").generatePublic(RSAPublicKeySpec(modulus, exponent)), "RS256")
            }

            else -> null
        }
    }

    /** Whether [point] lies on P-256 (y² = x³ - 3x + b mod p), not the point at infinity and within the field. */
    private fun onP256(point: ECPoint): Boolean {
        val curve = p256.curve
        val p = (curve.field as java.security.spec.ECFieldFp).p
        val x = point.affineX
        val y = point.affineY
        if (x.signum() < 0 || y.signum() < 0 || x >= p || y >= p) return false
        val left = y.multiply(y).mod(p)
        val right = x.multiply(x).multiply(x).add(curve.a.multiply(x)).add(curve.b).mod(p)
        return left == right
    }
}

/** Fetches the body of a JWK Set. */
fun interface JwksFetcher {
    @Throws(IOException::class)
    fun fetch(): ByteArray
}

/**
 * Fetches a JWK Set over https (http to a loopback address only): 5 s, at most 64 KB, no redirect.
 */
class HttpJwksFetcher(url: String) : JwksFetcher {
    private val uri: URI = checkUrl(url)
    private val client: HttpClient = HttpClient.newBuilder()
        .connectTimeout(TIMEOUT)
        .followRedirects(HttpClient.Redirect.NEVER)
        .build()

    override fun fetch(): ByteArray {
        val request = HttpRequest.newBuilder(uri).timeout(TIMEOUT).header("Accept", "application/json").GET().build()
        val response = try {
            client.send(request, HttpResponse.BodyHandlers.ofInputStream())
        } catch (ex: InterruptedException) {
            Thread.currentThread().interrupt()
            throw IOException("interrupted")
        }
        response.body().use { body ->
            if (response.statusCode() != 200) throw IOException("HTTP ${response.statusCode()}")
            val bytes = body.readNBytes(JwkSet.MAX_BYTES + 1)
            if (bytes.size > JwkSet.MAX_BYTES) throw IOException("more than ${JwkSet.MAX_BYTES} bytes")
            return bytes
        }
    }

    override fun toString(): String = uri.toString()

    companion object {
        private val TIMEOUT: Duration = Duration.ofSeconds(5)

        /** An absolute https url without user info and fragment; http to a loopback address only. */
        fun checkUrl(url: String): URI {
            val uri = try {
                URI(url)
            } catch (ex: Exception) {
                throw IllegalArgumentException("url \"$url\": not a url")
            }
            require(uri.isAbsolute && !uri.host.isNullOrEmpty() && uri.userInfo == null && uri.fragment == null) {
                "url \"$url\": an absolute url without user info expected"
            }
            require(uri.scheme == "https" || (uri.scheme == "http" && isLoopback(uri.host))) {
                "url \"$url\": https expected (http only to a loopback address)"
            }
            return uri
        }

        fun isLoopback(host: String): Boolean {
            if (host == "localhost") return true
            val literal = host.removePrefix("[").removeSuffix("]")
            // Only literal addresses: a name is never resolved here.
            if (!literal.matches(Regex("^[0-9.]+$")) && !literal.contains(':')) return false
            return try {
                InetAddress.getByName(literal).isLoopbackAddress
            } catch (ex: Exception) {
                false
            }
        }
    }
}

/**
 * The cached JWK Set of an issuer (section 3.7): kept 10 minutes, fetched again for an unknown kid at most every 30 s;
 * while the endpoint fails, the last set stays valid for 24 h, then every token is refused (fail closed). A set with
 * private key parts drops the keys kept.
 */
class KeySet(private val fetcher: JwksFetcher, private val clock: () -> Instant = Instant::now) {
    private val fetchLock = ReentrantLock()
    private val lock = Any()
    private var keys: Map<String, SigningKey>? = null
    private var fetched: Instant? = null
    private var lastAttempt: Instant? = null
    private var failing = false

    /**
     * The key [kid] for a token of [alg]: refused (class key) if the set doesn't have it, (class algorithm) if it signs
     * with another algorithm; [TokenUncheckedException] if the set can't be fetched.
     */
    fun key(kid: String, alg: String): SigningKey {
        lookup(kid, REFRESH)?.let { return checkAlg(it, alg) }
        fetchLock.withLock {
            lookup(kid, REFRESH)?.let { return checkAlg(it, alg) }
            val now = clock()
            val allowed = synchronized(lock) {
                val last = lastAttempt
                (last == null || Duration.between(last, now) >= MIN_INTERVAL).also { if (it) lastAttempt = now }
            }
            if (allowed) {
                val error = try {
                    refresh()
                    null
                } catch (ex: IOException) {
                    log.warn { "JWKS of $fetcher not fetched, the keys of the last fetch kept: ${ex.message}" }
                    ex
                }
                synchronized(lock) { failing = error != null }
            }
            lookup(kid, MAX_STALE)?.let { return checkAlg(it, alg) }
            val unavailable = synchronized(lock) { failing || fetched == null }
            if (unavailable) {
                throw TokenUncheckedException("the key \"${Rules.short(kid)}\" unknown, the key set not fetched")
            }
            refuse(Refusal.KEY, "unknown key \"${Rules.short(kid)}\"")
        }
    }

    /** Fetches the set now (for a check at the start); its kids. */
    fun check(): List<String> = fetchLock.withLock {
        refresh()
        synchronized(lock) { keys.orEmpty().keys.sorted() }
    }

    private fun lookup(kid: String, maxAge: Duration): SigningKey? = synchronized(lock) {
        val current = keys ?: return null
        val at = fetched ?: return null
        if (Duration.between(at, clock()) >= maxAge) return null
        current[kid]
    }

    private fun checkAlg(key: SigningKey, alg: String): SigningKey {
        if (key.alg != alg) refuse(Refusal.ALGORITHM, "key of ${key.alg}, token of ${Rules.short(alg)}")
        return key
    }

    private fun refresh() {
        val parsed = try {
            JwkSet.parse(fetcher.fetch())
        } catch (ex: JwkSet.PrivateKeyPartsException) {
            synchronized(lock) { keys = null }
            log.error { "JWKS of $fetcher with private or symmetric key parts: every token refused until the platform publishes public keys only" }
            throw ex
        }
        if (parsed.skipped > 0) {
            log.info { "JWKS of $fetcher: ${parsed.skipped} keys skipped (not a public signing key of ES256 or RS256)" }
        }
        synchronized(lock) {
            keys = parsed.keys
            fetched = clock()
        }
    }

    companion object {
        val REFRESH: Duration = Duration.ofMinutes(10)
        val MIN_INTERVAL: Duration = Duration.ofSeconds(30)
        val MAX_STALE: Duration = Duration.ofHours(24)
    }
}
