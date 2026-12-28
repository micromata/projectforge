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

import io.github.oshai.kotlinlogging.KotlinLogging
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import java.time.Duration
import java.time.Instant
import org.projectforge.business.user.ProjectForgeGroup
import org.projectforge.business.user.UserDao
import org.projectforge.m_hub.contract.ClaimException
import org.projectforge.m_hub.contract.ClaimSet
import org.projectforge.m_hub.contract.GroupRef
import org.projectforge.m_hub.contract.JsonFormatException
import org.projectforge.m_hub.contract.JsonValue
import org.projectforge.m_hub.contract.Rules
import org.projectforge.m_hub.contract.StrictJson
import org.projectforge.m_hub.contract.TenantStatus
import org.projectforge.m_hub.persistence.MHubStore
import org.projectforge.m_hub.persistence.MHubTenantDO
import org.projectforge.rest.core.AccessChecked
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

private val log = KotlinLogging.logger {}

/**
 * The internal interface of ProjectForge for the connector of its instance (mode connector, `dev-docs/m-hub.md`): the
 * connector speaks the platform contract with the Hub (Product Kit) and brings its state here. Only the connector
 * reaches it (the secret of the instance, [MHubInternalAuth]; the internal port, [MHubInternalPortFilter]). JSON, the
 * ids and texts by the rules of contract 3.1; errors `{"error": code}`.
 *
 * - `PUT  /internal/m-hub/tenant` `{"id", "name", "status", "as_of"}`: the tenant of the instance and its state
 *   (`active`, `suspended`, `deleting`); every session ends while it isn't active. `as_of` (optional, epoch
 *   milliseconds, the time of the status at the connector): a push older than the last one taken changes nothing.
 * - `PUT  /internal/m-hub/users/{id}` `{"name", "email", "active", "groups": [{"id", "name"}], "roles": ["PF_Admin", …],
 *   "as_of"}`: a user of the Hub created or updated, its groups and roles (the system groups) set; answers `{"username",
 *   "active", "deleted"}`. `as_of` (optional, epoch milliseconds, the Hub's clock): the time of the state pushed (a
 *   launch token's `iat`); one older than the last push taken with one changes nothing ([MHubMirrorService.syncUser]; of a user
 *   unknown 409 `stale`).
 * - `DELETE /internal/m-hub/users/{id}`: deleted (pseudonymized), its sessions ended.
 * - `PUT  /internal/m-hub/groups/{id}` `{"name"}`, `DELETE /internal/m-hub/groups/{id}`.
 * - `POST /internal/m-hub/sessions/end` `{"user"}` or `{"sid"}`: the sessions of a user or of a session of the Hub end,
 *   its tickets not yet redeemed are revoked.
 *   Ended at once ([MHubSessions.end]), as are those of a user deactivated or deleted and all while the tenant isn't
 *   active.
 * - `GET  /internal/m-hub/sessions`: the users of the Hub with an open session (`{"users": [id, …]}`), for the
 *   connector's refresh every 5 minutes (contract 14.8): it reads them from the directory and pushes a change at once,
 * - `POST /internal/m-hub/sessions/confirm` `{"users": [id, …]}`: then confirms them; a session whose user wasn't
 *   confirmed for 15 minutes ends (fail closed, [MHubSessionCheck]).
 * - `POST /internal/m-hub/tickets` `{"user", "sid", "target", "as_of"}`: a ticket of the login handover (`{"ticket"}`);
 *   `as_of` (optional, epoch milliseconds) the time of the launch: a logout of the user since then ([CLOCK_SKEW]
 *   earlier) refuses it (409
 *   `session_ended`, also at its redemption).
 */
@RestController
@RequestMapping(MHubInternalRest.PATH)
@AccessChecked("INTERNAL: the connector of the instance, by its secret (MHubInternalAuth); not routed by the ingress")
class MHubInternalRest {
    @Autowired
    private lateinit var auth: MHubInternalAuth

    @Autowired
    private lateinit var service: MHubService

    @Autowired
    private lateinit var store: MHubStore

    @Autowired
    private lateinit var mirror: MHubMirrorService

    @Autowired
    private lateinit var tickets: MHubTicketService

    @Autowired
    private lateinit var sessionCheck: MHubSessionCheck

    @Autowired
    private lateinit var sessions: MHubSessions

    @Autowired
    private lateinit var userDao: UserDao

    @Autowired
    private lateinit var tenantOrder: MHubTenantOrder

    @PutMapping("/tenant")
    fun putTenant(request: HttpServletRequest, response: HttpServletResponse) = handle(request, response) { body ->
        val id = body.id("id") ?: throw BadRequest("id")
        val name = body.text("name")
        val status = when (body.str("status")) {
            "active" -> TenantStatus.ACTIVE
            "suspended" -> TenantStatus.SUSPENDED
            "deleting" -> TenantStatus.DELETING
            else -> throw BadRequest("status")
        }
        val asOf = body.numericDate("as_of")?.let { Instant.ofEpochMilli(it) }
        // Serialized, and ordered by as_of: a push of an older status (one delayed) never undoes a newer one.
        synchronized(tenantOrder) {
            val current = store.currentTenant()
            if (current != null && current.externalId == id && asOf != null && tenantOrder.last?.isAfter(asOf) == true) {
                log.info { "Tenant ${Rules.short(id)}: a push older than the last one taken, nothing changed." }
                return@handle MHubHttp.json(response, 200, mapOf("id" to id, "status" to current.status!!.name.lowercase()))
            }
            val changed = current == null || current.name != name || current.status != status
            when {
                current == null -> store.insertTenant(MHubTenantDO().also {
                    it.issuer = ISSUER
                    it.externalId = id
                    it.name = name
                    it.status = status
                })

                current.externalId != id -> {
                    log.warn { "Tenant ${Rules.short(id)} refused: the instance serves ${Rules.short(current.externalId ?: "")}." }
                    return@handle MHubHttp.error(response, 409, "tenant_conflict")
                }

                // Unchanged (a launch pushes it every time): nothing written, the cache of the sessions kept.
                !changed -> {}

                else -> store.updateTenant(current.id!!) {
                    it.name = name
                    it.status = status
                }
            }
            if (asOf != null) tenantOrder.last = asOf
            if (changed) sessionCheck.invalidateCache()
            if (status != TenantStatus.ACTIVE) sessions.endAll()
            MHubHttp.json(response, 200, mapOf("id" to id, "status" to status.name.lowercase()))
        }
    }

    @PutMapping("/users/{externalId}")
    fun putUser(@PathVariable externalId: String, request: HttpServletRequest, response: HttpServletResponse) =
        handle(request, response, externalId) { body ->
            val roles = (body.array("roles") ?: emptyList()).map { value ->
                val key = (value as? JsonValue.Str)?.value ?: throw BadRequest("roles")
                ProjectForgeGroup.entries.firstOrNull { it.key == key } ?: throw BadRequest("role ${Rules.short(key)}")
            }.toSet()
            val asOf = body.numericDate("as_of")?.let { Instant.ofEpochMilli(it) }
            val before = userDao.getUserByIdpExternalId(externalId)
            val wasActive = before != null && !before.deleted && !before.deactivated
            val user = try {
                mirror.syncUser(
                    HubUser(
                        externalId = externalId,
                        name = body.text("name"),
                        email = body.text("email"),
                        active = (body.raw("active") as? JsonValue.Bool)?.value ?: throw BadRequest("active"),
                        groups = groupsOf(body),
                        roles = roles,
                    ),
                    asOf = asOf,
                )
            } catch (ex: StalePushException) {
                return@handle MHubHttp.error(response, 409, "stale")
            }
            if (wasActive && (user.deactivated || user.deleted)) {
                // Only at the change: a periodic sync of an inactive user writes no row each time.
                store.insertLogout(null, externalId)
                sessionCheck.invalidateCache()
            }
            if (user.deactivated || user.deleted) {
                tickets.revoke(userExternalId = externalId)
                sessions.end(user = externalId)
            }
            MHubHttp.json(
                response, 200,
                mapOf("username" to user.username, "active" to !user.deactivated, "deleted" to user.deleted),
            )
        }

    @DeleteMapping("/users/{externalId}")
    fun deleteUser(@PathVariable externalId: String, request: HttpServletRequest, response: HttpServletResponse) =
        handle(request, response, externalId, body = false) { _ ->
            if (!mirror.deleteUser(externalId)) return@handle MHubHttp.error(response, 404, "not_found")
            store.insertLogout(null, externalId)
            sessionCheck.invalidateCache()
            tickets.revoke(userExternalId = externalId)
            sessions.end(user = externalId)
            MHubHttp.json(response, 204, null)
        }

    @PutMapping("/groups/{externalId}")
    fun putGroup(@PathVariable externalId: String, request: HttpServletRequest, response: HttpServletResponse) =
        handle(request, response, externalId) { body ->
            val name = body.text("name").ifEmpty { throw BadRequest("name") }
            val group = mirror.ensureGroup(GroupRef(externalId, name))
            MHubHttp.json(response, 200, mapOf("name" to group.name))
        }

    @DeleteMapping("/groups/{externalId}")
    fun deleteGroup(@PathVariable externalId: String, request: HttpServletRequest, response: HttpServletResponse) =
        handle(request, response, externalId, body = false) { _ ->
            if (!mirror.deleteGroup(externalId)) return@handle MHubHttp.error(response, 404, "not_found")
            MHubHttp.json(response, 204, null)
        }

    @PostMapping("/sessions/end")
    fun endSessions(request: HttpServletRequest, response: HttpServletResponse) = handle(request, response) { body ->
        val user = body.id("user")
        val sid = body.text("sid").ifEmpty { null }
        if ((user == null) == (sid == null)) throw BadRequest("a user or a sid, exactly one")
        store.insertLogout(sid, user)
        sessionCheck.invalidateCache()
        tickets.revoke(userExternalId = user, sid = sid)
        sessions.end(user = user, sid = sid)
        MHubHttp.json(response, 204, null)
    }

    @GetMapping("/sessions")
    fun openSessions(request: HttpServletRequest, response: HttpServletResponse) =
        handle(request, response, body = false) { _ ->
            MHubHttp.json(response, 200, mapOf("users" to sessions.openUsers().toList()))
        }

    @PostMapping("/sessions/confirm")
    fun confirmSessions(request: HttpServletRequest, response: HttpServletResponse) = handle(request, response) { body ->
        val users = (body.array("users") ?: throw BadRequest("users")).map { value ->
            (value as? JsonValue.Str)?.value?.takeIf { Rules.validId(it) } ?: throw BadRequest("a user")
        }
        sessions.confirm(users)
        MHubHttp.json(response, 204, null)
    }

    @PostMapping("/tickets")
    fun ticket(request: HttpServletRequest, response: HttpServletResponse) = handle(request, response) { body ->
        // Before the checks: a logout from now on refuses the ticket at its redemption (a race with /sessions/end).
        val requested = Instant.now()
        val externalId = body.id("user") ?: throw BadRequest("user")
        // The login counts from the launch (as_of, the launch token's iat, as the Product Kit checks it): a logout of
        // the user since then refuses it, one between the kit's check and this request too. The iat is of the Hub's
        // clock, a logout of this one: CLOCK_SKEW earlier (fail closed); at most MAX_LAUNCH_AGE back.
        val since = body.numericDate("as_of")?.let { Instant.ofEpochMilli(it).minus(CLOCK_SKEW) }
            ?.coerceIn(requested.minus(MAX_LAUNCH_AGE), requested) ?: requested
        val sid = body.text("sid").ifEmpty { null }
        val target = body.str("target")?.take(LaunchRules.MAX_TARGET + 1)
        if (store.currentTenant()?.status != TenantStatus.ACTIVE) {
            return@handle MHubHttp.error(response, 409, "tenant_not_active")
        }
        val user = userDao.getUserByIdpExternalId(externalId)
        if (user == null || user.deleted || user.deactivated) return@handle MHubHttp.error(response, 404, "not_found")
        if (sid != null && store.isLoggedOut(sid, null, null)) return@handle MHubHttp.error(response, 409, "session_ended")
        if (store.isLoggedOut(null, externalId, since)) return@handle MHubHttp.error(response, 409, "session_ended")
        MHubHttp.json(response, 200, mapOf("ticket" to tickets.issue(externalId, sid, target, issued = since, now = requested)))
    }

    private class BadRequest(message: String) : Exception(message)

    /**
     * The checks of every call: the connector's secret (404 else: the interface isn't there for anybody else), an id of
     * the rules, a JSON body of at most 64 KB; then [block], a [BadRequest] or [ClaimException] answered 400.
     */
    private fun handle(
        request: HttpServletRequest,
        response: HttpServletResponse,
        externalId: String? = null,
        body: Boolean = true,
        block: (ClaimSet) -> Unit,
    ) {
        val requestId = MHubHttp.requestId(request, response)
        val internalPort = service.config.internalPort
        if (!auth.isConnector(request) || (internalPort > 0 && request.localPort != internalPort)) {
            // Debug only: anybody may knock, and the log isn't theirs to fill.
            log.debug { "Internal interface [$requestId] ${request.method} ${request.requestURI} refused: not the connector." }
            return MHubHttp.error(response, 404, "not_found")
        }
        if (externalId != null && !Rules.validId(externalId)) return MHubHttp.error(response, 400, "invalid_request")
        try {
            val claims = if (body) {
                val bytes = MHubHttp.body(request, MAX_BODY) ?: return MHubHttp.error(response, 413, "invalid_request")
                ClaimSet(StrictJson.parseObject(bytes, StrictJson.TOKEN_MAX_DEPTH).members)
            } else ClaimSet(emptyMap())
            block(claims)
        } catch (ex: BadRequest) {
            log.info { "Internal interface [$requestId] ${request.method} ${request.requestURI}: ${ex.message}" }
            MHubHttp.error(response, 400, "invalid_request")
        } catch (ex: ClaimException) {
            log.info { "Internal interface [$requestId] ${request.method} ${request.requestURI}: ${ex.message}" }
            MHubHttp.error(response, 400, "invalid_request")
        } catch (ex: JsonFormatException) {
            MHubHttp.error(response, 400, "invalid_request")
        } catch (ex: Exception) {
            log.error(ex) { "Internal interface [$requestId] ${request.method} ${request.requestURI} failed: ${ex.message}" }
            if (!response.isCommitted) MHubHttp.error(response, 503, "unavailable")
        }
    }

    private fun groupsOf(body: ClaimSet): List<GroupRef> {
        val groups = body.array("groups") ?: return emptyList()
        if (groups.size > MAX_GROUPS) throw BadRequest("${groups.size} groups")
        val result = ArrayList<GroupRef>(groups.size)
        for (value in groups) {
            val group = ClaimSet((value as? JsonValue.Obj)?.members ?: throw BadRequest("a group"))
            val id = group.id("id") ?: throw BadRequest("a group without id")
            if (result.any { it.id == id }) throw BadRequest("the group ${Rules.short(id)} twice")
            result.add(GroupRef(id, group.text("name")))
        }
        return result
    }

    companion object {
        const val PATH = "/internal/m-hub"

        /** The issuer of the tenant binding in the mode connector: the connector holds the binding to the Hub. */
        const val ISSUER = "connector"
        private const val MAX_BODY = 64 * 1024

        /** The clocks of the Hub and of ProjectForge may differ so much: a logout so long before a launch refuses it. */
        val CLOCK_SKEW: Duration = Duration.ofSeconds(5)

        /** A launch counts from at most so long before its ticket (the kit takes a launch token 60 s, plus skew). */
        val MAX_LAUNCH_AGE: Duration = Duration.ofSeconds(90)

        /** The groups of a user: those of the Hub's directory (contract 7.1 allows more than a token's 200). */
        private const val MAX_GROUPS = 10_000
    }
}
