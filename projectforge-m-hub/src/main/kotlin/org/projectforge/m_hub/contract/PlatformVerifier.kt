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

import java.time.Duration
import java.time.Instant

/** The tenant of a token: the external id and the name of the platform. */
data class TenantRef(val id: String, val name: String)

/** A group of a token: the external id and the name of the platform (the name for display only). */
data class GroupRef(val id: String, val name: String)

/** The state of the binding of a tenant (section 4.1). */
enum class TenantStatus { ACTIVE, SUSPENDED, DELETING, PURGED }

/**
 * Resolves the binding (issuer, external id) of a tenant (section 4.2): its state, null if not provisioned. Throws
 * [TokenUncheckedException] if it can't tell (the database not ready).
 */
fun interface TenantBindings {
    fun status(issuer: String, externalId: String): TenantStatus?
}

/**
 * The caller of a valid token of a platform: who, of which tenant (only ever from the token), with which groups. The
 * roles never come with it (section 3.1), but from the role mapping of the tenant (section 5.3).
 */
data class Identity(
    val profile: Profile,
    val issuer: String,
    val subject: String,
    val tokenId: String,
    val contractVersion: String,
    /** None for a system token of the provisioning. */
    val tenant: TenantRef?,
    val tenantStatus: TenantStatus?,
    val groups: List<GroupRef> = emptyList(),
    /** The known scopes of a system token, without the prefix of the product. */
    val scopes: Set<Scope> = emptySet(),
    val name: String = "",
    val email: String = "",
    /** The session id of the platform: for the audit and the logout only, never a credential. */
    val sessionId: String = "",
    /** The service acting for the user (claim act), if any. */
    val actor: String = "",
    /** The claim tenant_admin: a role only if the deployment trusts it of the issuer (section 4.4). */
    val tenantAdmin: Boolean = false,
    val locale: String = "",
    val tz: String = "",
    /** The time the token was issued (`iat`). */
    val issuedAt: Instant,
) {
    val isUser: Boolean get() = profile == Profile.ACCESS || profile == Profile.LAUNCH

    fun hasScope(scope: Scope): Boolean = profile == Profile.SYSTEM && scope in scopes
}

/** A valid event of a platform (sections 3.5 and 8.2). */
data class Event(
    val issuer: String,
    val tokenId: String,
    val contractVersion: String,
    val tenant: TenantRef,
    val type: String,
    /** Whether the type is one of section 8.2; an unknown one is accepted and ignored. */
    val known: Boolean,
    val user: String = "",
    val group: String = "",
    val name: String = "",
    val sessionId: String = "",
)

/**
 * Checks the tokens of the platform ProjectForge is integrated into (docs/platform-contract.md, section 3): ES256 or
 * RS256, signed with a key of its JWK Set (by kid, section 3.7), issued by the configured [issuer] for [product], of
 * the profile expected by its header `typ`, of a major version of the contract accepted. A port of the verifier of the
 * CVE-Pilot (service/internal/auth), checked against the same golden files.
 */
class PlatformVerifier(
    val product: Product,
    val issuer: String,
    private val keys: KeySet,
    private val bindings: TenantBindings,
    private val clock: () -> Instant = Instant::now,
    /** Tenant ids the product reserves (compared case-insensitively), refused from any platform (section 4.2). */
    private val reservedTenants: Set<String> = emptySet(),
) {
    init {
        require(issuer.isNotEmpty() && issuer.trim() == issuer && issuer.length <= Rules.MAX_TEXT_LENGTH) {
            "platform issuer \"$issuer\": not blank, without surrounding white space"
        }
    }

    /** The identity of a valid token for the API: an access or a system token, by its typ. */
    fun verify(token: String): Identity {
        val jws = Jws.parse(token)
        return verify(jws, if (jws.isType(product.typ(Profile.SYSTEM))) Profile.SYSTEM else Profile.ACCESS)
    }

    /** The identity of a valid token of [profile] (access, system or launch); a token of another profile is refused. */
    fun verifyAs(token: String, profile: Profile): Identity = verify(Jws.parse(token), profile)

    private fun verify(jws: Jws, profile: Profile): Identity {
        val lifetime = when (profile) {
            Profile.ACCESS -> ACCESS_LIFETIME
            Profile.SYSTEM -> SYSTEM_LIFETIME
            Profile.LAUNCH -> LAUNCH_LIFETIME
            Profile.EVENT -> throw IllegalArgumentException("an event is checked by verifyEvent")
        }
        val version = checkSigned(jws, profile, lifetime)
        val c = jws.claims
        val tokenId = c.tokenId(required = true)
        val subject = claims { c.id("sub") } ?: refuse(Refusal.CLAIMS, "no subject")
        val tenant = readTenant(c)
        if (tenant == null && profile != Profile.SYSTEM) refuse(Refusal.CLAIMS, "no tenant")
        val issuedAt = Instant.ofEpochSecond(c.numericDate("iat")!!)
        var identity = Identity(
            profile = profile, issuer = issuer, subject = subject, tokenId = tokenId, contractVersion = version,
            tenant = tenant, tenantStatus = null, issuedAt = issuedAt,
        )
        identity = if (profile == Profile.SYSTEM) {
            identity.copy(scopes = readScopes(c, tenant))
        } else {
            readUser(c, profile, identity)
        }
        if (tenant != null) {
            val accepted = if (profile == Profile.SYSTEM) NOT_PURGED else ACTIVE_ONLY
            val status = bind(tenant.id, accepted)
            if (status != TenantStatus.ACTIVE) {
                // A system token of a tenant not active: the outbox only, no aggregated figures.
                val scopes = identity.scopes - Scope.READ
                if (scopes.isEmpty()) refuse(Refusal.TENANT, "tenant \"${Rules.short(tenant.id)}\" $status: no scope left")
                identity = identity.copy(scopes = scopes)
            }
            identity = identity.copy(tenantStatus = status)
        }
        return identity
    }

    /** A valid event (section 3.5): one member of `events`, its payload by its type (section 8.2). */
    fun verifyEvent(token: String): Event {
        val jws = Jws.parse(token)
        val version = checkSigned(jws, Profile.EVENT, EVENT_LIFETIME)
        val c = jws.claims
        val tokenId = c.tokenId(required = true)
        val tenant = readTenant(c) ?: refuse(Refusal.CLAIMS, "no tenant")
        claims { c.text("txn") }
        val events = claims { c.obj("events") }
        if (events == null || events.size != 1) refuse(Refusal.CLAIMS, "events: exactly one expected")
        val type = events.members.keys.single()
        if (!EVENT_TYPE.matches(type)) refuse(Refusal.CLAIMS, "event type malformed")
        val payload = try {
            events.obj(type)
        } catch (ex: ClaimException) {
            null
        } ?: refuse(Refusal.CLAIMS, "the payload: an object expected")
        val known = type in EventType.ALL
        var event = Event(issuer, tokenId, version, tenant, type, known)
        if (known) event = readPayload(event, payload)
        bind(tenant.id, NOT_PURGED)
        return event
    }

    private fun readPayload(event: Event, p: ClaimSet): Event {
        fun idOf(name: String): Pair<String?, Boolean> = try {
            p.id(name) to true
        } catch (ex: ClaimException) {
            null to false
        }

        val (user, validUser) = idOf("user")
        val (group, validGroup) = idOf("group")
        val result: Event? = when (event.type) {
            EventType.USER_DEACTIVATED, EventType.USER_REACTIVATED, EventType.USER_DELETED, EventType.USER_CHANGED ->
                if (user != null && validUser) event.copy(user = user) else null

            EventType.GROUP_RENAMED -> {
                val name = try {
                    p.text("name")
                } catch (ex: ClaimException) {
                    null
                }
                if (group != null && validGroup && !name.isNullOrEmpty()) event.copy(group = group, name = name) else null
            }

            EventType.GROUP_DELETED -> if (group != null && validGroup) event.copy(group = group) else null
            EventType.MEMBERSHIP_CHANGED ->
                if ((group != null) != (user != null) && validGroup && validUser) {
                    event.copy(group = group ?: "", user = user ?: "")
                } else null

            EventType.SESSION_LOGOUT -> {
                val sid = try {
                    p.text("sid")
                } catch (ex: ClaimException) {
                    null
                }
                if (sid != null && (sid != "") != (user != null) && validUser) {
                    event.copy(sessionId = sid, user = user ?: "")
                } else null
            }

            EventType.TENANT_DELETED -> event
            else -> event
        }
        return result ?: refuse(Refusal.CLAIMS, "the payload of ${event.type}")
    }

    /**
     * Checks the header and the signature for [profile] (section 3.1): the algorithm, the typ, the key by kid and its
     * algorithm, the signature; then the issuer, the audience, the time, the contract version and that no roles are
     * claimed. Gives the contract version.
     */
    private fun checkSigned(jws: Jws, profile: Profile, lifetime: Lifetime): String {
        if (jws.alg != "ES256" && jws.alg != "RS256") refuse(Refusal.ALGORITHM, "alg \"${Rules.short(jws.alg)}\"")
        val typ = product.typ(profile)
        if (!jws.isType(typ)) refuse(Refusal.TYPE, "typ \"${Rules.short(jws.typ ?: "")}\", \"$typ\" expected")
        val kid = jws.kid
        if (kid.isNullOrEmpty()) refuse(Refusal.KEY, "no kid")
        val key = keys.key(kid, jws.alg)
        if (!key.verify(jws.signingInput, jws.signature)) refuse(Refusal.SIGNATURE, "the signature doesn't verify")
        val c = jws.claims
        c.checkIssuer(issuer)
        c.checkAudience(product.audience)
        c.checkTime(clock(), lifetime)
        val version = c.checkContractVersion(required = true)
        if (c.has("roles") || c.has(product.rolesClaim)) refuse(Refusal.ROLES, "roles in a token of a platform")
        return version
    }

    private fun readTenant(c: ClaimSet): TenantRef? {
        val obj = claims { c.obj("tenant") } ?: return null
        val id = claims { obj.id("id") } ?: refuse(Refusal.CLAIMS, "tenant without an id")
        val name = claims { obj.text("name") }
        if (reservedTenants.any { it.equals(id, ignoreCase = true) }) refuse(Refusal.CLAIMS, "a reserved tenant")
        return TenantRef(id, name)
    }

    private fun readUser(c: ClaimSet, profile: Profile, identity: Identity): Identity {
        var result = identity.copy(
            name = claims { c.text("name") },
            email = claims { c.text("email") },
            sessionId = claims { c.text("sid") },
            locale = claims { c.text("locale") },
            tz = claims { c.text("tz") },
            tenantAdmin = claims { c.boolean("tenant_admin") },
        )
        if (c.has("act")) {
            val act = try {
                c.obj("act")
            } catch (ex: ClaimException) {
                null
            }
            if (act == null || profile != Profile.ACCESS) refuse(Refusal.CLAIMS, "act: in an access token only, an object")
            val actor = try {
                act.text("sub")
            } catch (ex: ClaimException) {
                ""
            }
            if (actor.isEmpty()) refuse(Refusal.CLAIMS, "act without a sub")
            result = result.copy(actor = actor)
        }
        val groups = claims { c.array("groups") } ?: emptyList()
        if (groups.size > Rules.MAX_GROUPS) refuse(Refusal.CLAIMS, "${groups.size} groups, at most ${Rules.MAX_GROUPS}")
        val read = ArrayList<GroupRef>(groups.size)
        for (raw in groups) {
            val group = ClaimSet((raw as? JsonValue.Obj)?.members ?: refuse(Refusal.CLAIMS, "a group not an object"))
            val id = try {
                group.id("id")
            } catch (ex: ClaimException) {
                null
            } ?: refuse(Refusal.CLAIMS, "a group without a valid id")
            val name = claims { group.text("name") }
            if (read.any { it.id == id }) refuse(Refusal.CLAIMS, "the group ${Rules.short(id)} twice")
            read.add(GroupRef(id, name))
        }
        return result.copy(groups = read)
    }

    /**
     * The scopes of a system token (section 3.3): unknown ones ignored (those of another product as well), at least one
     * known; the provisioning without a tenant and alone, the others for a tenant.
     */
    private fun readScopes(c: ClaimSet, tenant: TenantRef?): Set<Scope> {
        val scope = try {
            c.str("scope")
        } catch (ex: ClaimException) {
            null
        }
        if (scope == null || scope.length > Rules.MAX_TEXT_LENGTH * 4) refuse(Refusal.SCOPE, "no scope")
        val scopes = LinkedHashSet<Scope>()
        for (s in scope.split(' ')) {
            if (!SCOPE_TOKEN.matches(s)) refuse(Refusal.SCOPE, "scope malformed")
            Scope.entries.firstOrNull { product.scopeClaim(it) == s }?.let { scopes.add(it) }
        }
        val provision = Scope.PROVISION in scopes
        when {
            scopes.isEmpty() -> refuse(Refusal.SCOPE, "no known scope")
            provision && (tenant != null || scopes.size > 1) ->
                refuse(Refusal.SCOPE, "the provisioning with a tenant or another scope")

            !provision && tenant == null -> refuse(Refusal.SCOPE, "a scope for a tenant without one")
        }
        return scopes
    }

    private fun bind(externalId: String, accepted: Set<TenantStatus>): TenantStatus {
        val status = bindings.status(issuer, externalId)
            ?: refuse(Refusal.TENANT, "tenant \"${Rules.short(externalId)}\" not provisioned")
        if (status !in accepted) refuse(Refusal.TENANT, "tenant \"${Rules.short(externalId)}\" $status")
        return status
    }

    /** Runs [block], a [ClaimException] refused as of class claims. */
    private inline fun <T> claims(block: () -> T): T = try {
        block()
    } catch (ex: ClaimException) {
        refuse(Refusal.CLAIMS, ex.message ?: "claims")
    }

    companion object {
        val ACCESS_LIFETIME = Lifetime(longest = Duration.ofMinutes(5))
        val SYSTEM_LIFETIME = Lifetime(longest = Duration.ofMinutes(5))
        val LAUNCH_LIFETIME = Lifetime(longest = Duration.ofSeconds(30))
        val EVENT_LIFETIME = Lifetime(maxAge = Duration.ofMinutes(5))

        private val ACTIVE_ONLY = setOf(TenantStatus.ACTIVE)
        private val NOT_PURGED = setOf(TenantStatus.ACTIVE, TenantStatus.SUSPENDED, TenantStatus.DELETING)

        /** A scope token of RFC 6749, section 3.3. */
        private val SCOPE_TOKEN = Regex("^[\\x21\\x23-\\x5b\\x5d-\\x7e]+$")
        private val EVENT_TYPE = Regex("^[a-z0-9_]{1,32}(\\.[a-z0-9_]{1,32}){1,3}$")
    }
}

/** The event types of section 8.2. */
object EventType {
    const val USER_DEACTIVATED = "user.deactivated"
    const val USER_REACTIVATED = "user.reactivated"
    const val USER_DELETED = "user.deleted"
    const val USER_CHANGED = "user.changed"
    const val GROUP_RENAMED = "group.renamed"
    const val GROUP_DELETED = "group.deleted"
    const val MEMBERSHIP_CHANGED = "membership.changed"
    const val SESSION_LOGOUT = "session.logout"
    const val TENANT_DELETED = "tenant.deleted"

    val ALL = setOf(
        USER_DEACTIVATED, USER_REACTIVATED, USER_DELETED, USER_CHANGED, GROUP_RENAMED, GROUP_DELETED,
        MEMBERSHIP_CHANGED, SESSION_LOGOUT, TENANT_DELETED,
    )
}
