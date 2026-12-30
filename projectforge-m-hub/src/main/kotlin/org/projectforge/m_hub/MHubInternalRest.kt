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
import java.util.TimeZone
import org.projectforge.ProjectForgeVersion
import org.projectforge.business.admin.SetupTarget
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
import org.projectforge.framework.configuration.Configuration
import org.projectforge.rest.core.AccessChecked
import org.projectforge.security.SecurityLogging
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
 *   unknown 409 `stale`). `"known_only": true` (the connector's events and refresh): 404 for a user unknown, none made (its
 *   `as_of` kept for the order). A user unknown logged out since `as_of` (less [CLOCK_SKEW]) isn't made either (409
 *   `session_ended`: a first launch racing its deletion or deactivation).
 * - `POST /internal/m-hub/users/{id}/deactivate` `{"as_of", "known_only"}` (`known_only`: the connector's sweeps, a
 *   user unknown gets no logout row): deactivated, its sessions ended and its tickets revoked,
 *   without the rest of its state (the connector's event user.deactivated, without asking the directory); answers as
 *   the `PUT`. `as_of` (optional, the Hub's time of the deactivation) orders it with the pushes: older than the last
 *   one taken, nothing changes; 404 for a user unknown.
 * - `DELETE /internal/m-hub/users/{id}`: deleted (pseudonymized), its sessions ended; a user unknown gets a logout row
 *   (a first launch racing the deletion), not with `?known_only=true` (the connector's sweeps): `404` only.
 * - `PUT  /internal/m-hub/groups/{id}` `{"name", "known_only"}` (`known_only`: 404 for a group not mirrored, none made),
 *   `DELETE /internal/m-hub/groups/{id}`: answers `{"users": [id, …]}`, its members of the Hub before (the connector
 *   pushes them again).
 * - `POST /internal/m-hub/sessions/end` `{"user"}` or `{"sid"}`, `"as_of"`: the sessions of a user or of a session of
 *   the Hub end, its tickets not yet redeemed are revoked. `as_of` (optional, epoch milliseconds, the Hub's time of
 *   the logout; at most [MAX_LOGOUT_AGE] back, never after the receipt; none: the receipt) is the time of the logout:
 *   of a user only the sessions and tickets of a login at it or before end, a launch after it is taken.
 *   Ended at once ([MHubSessions.end]), as are those of a user deactivated or deleted and all while the tenant isn't
 *   active.
 * - `GET  /internal/m-hub/sessions`: the users of the Hub with an open session (`{"users": [id, …], "sids": {id: [sid,
 *   …]}}`, the sessions of the Hub of each, so the connector ends one the platform logged out again), for the
 *   connector's refresh every 5 minutes (contract 14.8): it reads them from the directory and pushes a change at once,
 * - `POST /internal/m-hub/sessions/confirm` `{"users": [id, …], "as_of"}`: then confirms them; a session whose user
 *   wasn't confirmed for 15 minutes ends (fail closed, [MHubSessionCheck]). `as_of` (optional, epoch milliseconds, the
 *   connector's time of its read; at most the receipt; none: the receipt): the confirmation counts from it, so one
 *   delivered late extends a session no further than its read.
 * - `POST /internal/m-hub/tickets` `{"user", "sid", "target", "as_of"}`: a ticket of the login handover (`{"ticket"}`);
 *   `as_of` (optional, epoch milliseconds) the time of the launch: a logout of the user since then ([CLOCK_SKEW]
 *   earlier) refuses it (409
 *   `session_ended`, also at its redemption).
 * - `GET  /internal/m-hub/setup`: the setup of the instance (C4, [MHubSetupService]), `{"state", "target", "percent",
 *   "version"}`: `required` (the database empty), `running`, `done` (set up by the connector; `target` `empty` or
 *   `test_data`), `failed` (a setup started and never finished: failed or interrupted) or `unknown` (a database with entries the connector
 *   didn't set up, or a setup interrupted); `version` ProjectForge's.
 * - `POST /internal/m-hub/setup` `{"target", "time_zone", "domain"}`: starts the setup of an empty database (`202`):
 *   `target` `empty` or `test_data`, `time_zone` the default time zone (an IANA id), `domain` the calendar domain (the
 *   host of the instance). `409` `setup_running` while one runs, `not_empty` for a database with entries or set up,
 *   `setup_failed` after a setup failed or was interrupted (a new database needed).
 * - `GET  /internal/m-hub/outbox?limit=<n>`: the oldest rows of the outbox of the mails not taken over yet
 *   ([MHubMailOutbox], C5), at most `n` (1 to [MAX_OUTBOX_PAGE], default [DEFAULT_OUTBOX_PAGE]), by key: `{"entries":
 *   [{"id", "created"}]}` (`id` the key as a string, `created` epoch milliseconds), ids only: the connector keeps no
 *   text of a user. Only read.
 * - `POST /internal/m-hub/outbox/ack` `{"rows": [{"id", "created"}, …]}` (at most [MAX_OUTBOX_PAGE], as listed by
 *   `GET`): the rows taken over (their keys into the platform's outbox of the tenant), not answered by `GET` again; a
 *   row unknown, or a key of another time (a restore since), changes nothing.
 * - `POST /internal/m-hub/outbox/resolve` `{"ids": [id, …]}` (at most [MAX_OUTBOX_PAGE]; a POST for the size of the
 *   list, it only reads): when the platform fetches the entries, `{"entries": [{"id", "user", "subject", "link"}]}`
 *   (`user` the external id of the recipient, `link` a path, absent for none) of the rows whose recipient is an
 *   active user of the Hub now (contract 9: those entitled when it is fetched); a row gone, too old or of a user no
 *   longer active isn't answered.
 *
 * While the setup is due or runs, every other call is refused (`409` `setup_required`): a user mirrored before would
 * make the database one with entries, which can't be set up any more; after a setup failed or was interrupted too
 * (`409` `setup_failed`, kept by the record of its start).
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

    @Autowired
    private lateinit var setup: MHubSetupService

    @GetMapping("/setup")
    fun setupStatus(request: HttpServletRequest, response: HttpServletResponse) =
        handle(request, response, body = false, whileSetup = true) { _ ->
            val status = setup.status()
            MHubHttp.json(
                response, 200,
                listOfNotNull(
                    "state" to status.state.json,
                    status.target?.let { "target" to targetJson(it) },
                    status.percent?.let { "percent" to it },
                    "version" to ProjectForgeVersion.VERSION_STRING,
                ).toMap(),
            )
        }

    @PostMapping("/setup")
    fun startSetup(request: HttpServletRequest, response: HttpServletResponse) =
        handle(request, response, whileSetup = true) { body ->
            val target = SetupTarget.entries.firstOrNull { targetJson(it) == body.str("target") }
                ?: throw BadRequest("target")
            val zone = body.str("time_zone")?.takeIf { ianaZone(it) } ?: throw BadRequest("time_zone")
            val domain = body.str("domain")?.takeIf { it.length <= MAX_DOMAIN && Configuration.isDomainValid(it) }
                ?: throw BadRequest("domain")
            when (setup.start(target, TimeZone.getTimeZone(zone), domain)) {
                MHubSetupService.Start.STARTED -> MHubHttp.json(response, 202, mapOf("state" to "running"))
                MHubSetupService.Start.RUNNING -> MHubHttp.error(response, 409, "setup_running")
                MHubSetupService.Start.NOT_EMPTY -> MHubHttp.error(response, 409, "not_empty")
                MHubSetupService.Start.FAILED -> MHubHttp.error(response, 409, "setup_failed")
            }
        }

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
        handle(request, response, externalId, maxBody = MAX_USER_BODY) { body ->
            val roles = (body.array("roles") ?: emptyList()).map { value ->
                val key = (value as? JsonValue.Str)?.value ?: throw BadRequest("roles")
                ProjectForgeGroup.entries.firstOrNull { it.key == key } ?: throw BadRequest("role ${Rules.short(key)}")
            }.toSet()
            // At most CLOCK_SKEW after the receipt (as /deactivate): an as_of ahead would refuse every push until then.
            val asOf = body.numericDate("as_of")?.let { Instant.ofEpochMilli(it) }
                ?.coerceAtMost(Instant.now().plus(CLOCK_SKEW))
            val before = userDao.getUserByIdpExternalId(externalId)
            val knownOnly = (body.raw("known_only") as? JsonValue.Bool)?.value == true
            // A user unknown, decided under the lock of the mirror: known_only (the connector's events and refresh) makes
            // none (it never launched), its time kept all the same, so a launch token issued before it gives no role it
            // took away; one logged out (deleted, deactivated) since the state pushed (a first launch racing the event)
            // isn't made either (409 session_ended).
            val unknown = {
                if (knownOnly) {
                    asOf?.let { mirror.order(externalId, it) }
                    throw UnknownUserException()
                }
                if (store.isLoggedOut(null, externalId, (asOf ?: Instant.now()).minus(CLOCK_SKEW))) {
                    throw LoggedOutException()
                }
            }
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
                    unknown = unknown,
                )
            } catch (ex: StalePushException) {
                return@handle MHubHttp.error(response, 409, "stale")
            } catch (ex: UnknownUserException) {
                return@handle MHubHttp.error(response, 404, "not_found")
            } catch (ex: LoggedOutException) {
                return@handle MHubHttp.error(response, 409, "session_ended")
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
            val wasDeleted = userDao.getUserByIdpExternalId(externalId)?.deleted == true
            // Unknown yet (a first launch racing the deletion): logged out all the same (under the lock of the
            // mirror), so it is never made.
            // A row at every deletion of a user unknown: a row of before (another logout, a deactivation) doesn't cover a
            // launch racing this one. Not so with ?known_only=true (the connector's sweeps of a user the platform deleted
            // before, whose event made its row): 404 only.
            val knownOnly = request.getParameter("known_only") == "true"
            if (!mirror.deleteUser(externalId) {
                    if (!knownOnly) Instant.now().let { endUnknown(externalId, it, since = it) }
                }
            ) {
                return@handle MHubHttp.error(response, 404, "not_found")
            }
            if (!wasDeleted) store.insertLogout(null, externalId) // a repeat writes no row each time
            sessionCheck.invalidateCache()
            tickets.revoke(userExternalId = externalId)
            sessions.end(user = externalId)
            MHubHttp.json(response, 204, null)
        }

    @PutMapping("/groups/{externalId}")
    fun putGroup(@PathVariable externalId: String, request: HttpServletRequest, response: HttpServletResponse) =
        handle(request, response, externalId) { body ->
            val name = body.text("name").ifEmpty { throw BadRequest("name") }
            // known_only (the connector's group.renamed): a group not mirrored is not made.
            if ((body.raw("known_only") as? JsonValue.Bool)?.value == true && store.findGroupByExternalId(externalId) == null) {
                return@handle MHubHttp.error(response, 404, "not_found")
            }
            // A group deleted stays deleted (a deletion at the Hub is final): not renamed, not made again.
            if (mirror.isDeletedGroup(externalId)) return@handle MHubHttp.error(response, 404, "not_found")
            val group = mirror.ensureGroup(GroupRef(externalId, name))
            MHubHttp.json(response, 200, mapOf("name" to group.name))
        }

    @DeleteMapping("/groups/{externalId}")
    fun deleteGroup(@PathVariable externalId: String, request: HttpServletRequest, response: HttpServletResponse) =
        handle(request, response, externalId, body = false) { _ ->
            // Its members before (read with the deletion, under the lock of the mirror; a repeat answers them again
            // for an hour): the connector pushes them again (the roles of the group, an order after stale launch tokens).
            // A group not mirrored yet is kept as deleted (a tombstone): a launch token naming it never makes it.
            val members = mirror.deleteGroupOf(externalId)
            MHubHttp.json(response, 200, mapOf("users" to members))
        }

    @PostMapping("/sessions/end")
    fun endSessions(request: HttpServletRequest, response: HttpServletResponse) = handle(request, response) { body ->
        val user = body.id("user")
        val sid = body.text("sid").ifEmpty { null }
        if ((user == null) == (sid == null)) throw BadRequest("a user or a sid, exactly one")
        // The time of the logout at the Hub (as_of, the event's), so a login after it survives an event delivered late;
        // at most MAX_LOGOUT_AGE back (an event lives 5 minutes at the kit), never after its receipt. None: its receipt.
        val now = Instant.now()
        val at = body.numericDate("as_of")?.let { Instant.ofEpochMilli(it) }?.coerceIn(now.minus(MAX_LOGOUT_AGE), now)
            ?: now
        store.insertLogout(sid, user, at)
        sessionCheck.invalidateCache()
        // A sid is never logged in again: all of it ends; a user only as far as it logged in before.
        tickets.revoke(userExternalId = user, sid = sid, issuedBefore = at)
        sessions.end(user = user, sid = sid, loggedInBefore = at)
        MHubHttp.json(response, 204, null)
    }

    @PostMapping("/users/{externalId}/deactivate")
    fun deactivateUser(@PathVariable externalId: String, request: HttpServletRequest, response: HttpServletResponse) =
        handle(request, response, externalId) { body ->
            // At most CLOCK_SKEW after the receipt, as the pushes it is ordered with (PUT /users): an as_of ahead would
            // refuse every push of the user until then; capped at the receipt alone a deactivation of a Hub clock
            // ahead of ProjectForge's would lose to the push just before it.
            val asOf = body.numericDate("as_of")?.let { Instant.ofEpochMilli(it) }
                ?.coerceAtMost(Instant.now().plus(CLOCK_SKEW))
            // known_only (the connector's sweeps, not an event): a user unknown gets no row (no launch races it).
            val knownOnly = (body.raw("known_only") as? JsonValue.Bool)?.value == true
            val result = mirror.deactivateUser(externalId, asOf) {
                val at = asOf?.coerceAtMost(Instant.now()) ?: Instant.now()
                if (!knownOnly) endUnknown(externalId, at, since = at) // as by DELETE, at its time
            } ?: return@handle MHubHttp.error(response, 404, "not_found")
            val user = userDao.getUserByIdpExternalId(externalId)!!
            if (result.changed) {
                store.insertLogout(null, externalId)
                sessionCheck.invalidateCache()
            }
            if (user.deactivated || user.deleted) {
                tickets.revoke(userExternalId = externalId)
                sessions.end(user = externalId)
            } else if (asOf != null) {
                // Older than a push taken since (active again): what logged in before the deactivation ends all the
                // same, as by a logout at its time.
                store.insertLogout(null, externalId, asOf.coerceAtMost(Instant.now()))
                sessionCheck.invalidateCache()
                tickets.revoke(userExternalId = externalId, issuedBefore = asOf)
                sessions.end(user = externalId, loggedInBefore = asOf)
            }
            MHubHttp.json(
                response, 200,
                mapOf("username" to user.username, "active" to !user.deactivated, "deleted" to user.deleted),
            )
        }

    @GetMapping("/sessions")
    fun openSessions(request: HttpServletRequest, response: HttpServletResponse) =
        handle(request, response, body = false) { _ ->
            MHubHttp.json(
                response, 200,
                mapOf("users" to sessions.openUsers().toList(), "sids" to sessions.openSids().mapValues { it.value.toList() }),
            )
        }

    @PostMapping("/sessions/confirm")
    fun confirmSessions(request: HttpServletRequest, response: HttpServletResponse) = handle(request, response) { body ->
        val users = (body.array("users") ?: throw BadRequest("users")).map { value ->
            (value as? JsonValue.Str)?.value?.takeIf { Rules.validId(it) } ?: throw BadRequest("a user")
        }
        sessions.confirm(users, at = body.numericDate("as_of") ?: Long.MAX_VALUE) // at most now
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

    @GetMapping("/outbox")
    fun outbox(request: HttpServletRequest, response: HttpServletResponse) =
        handle(request, response, body = false) { _ ->
            val limits = request.getParameterValues("limit").orEmpty()
            if (limits.size > 1) throw BadRequest("limit twice")
            val limit = limits.firstOrNull()?.let { value ->
                value.takeIf { OUTBOX_LIMIT.matches(it) }?.toInt()?.takeIf { it in 1..MAX_OUTBOX_PAGE }
                    ?: throw BadRequest("limit")
            } ?: DEFAULT_OUTBOX_PAGE
            val entries = store.outboxPending(limit).map { row ->
                mapOf("id" to row.id.toString(), "created" to row.created!!.time)
            }
            MHubHttp.json(response, 200, mapOf("entries" to entries))
        }

    @PostMapping("/outbox/ack")
    fun ackOutbox(request: HttpServletRequest, response: HttpServletResponse) = handle(request, response) { body ->
        val rows = body.array("rows") ?: throw BadRequest("rows")
        if (rows.size > MAX_OUTBOX_PAGE) throw BadRequest("${rows.size} rows")
        val taken = rows.associate { value ->
            val row = ClaimSet((value as? JsonValue.Obj)?.members ?: throw BadRequest("a row"))
            val id = row.str("id")?.takeIf { OUTBOX_ID.matches(it) }?.toLong() ?: throw BadRequest("an id")
            val created = row.numericDate("created")?.takeIf { it > 0 } ?: throw BadRequest("a time")
            id to java.util.Date(created)
        }
        store.takeOutbox(taken)
        MHubHttp.json(response, 204, null)
    }

    @PostMapping("/outbox/resolve")
    fun resolveOutbox(request: HttpServletRequest, response: HttpServletResponse) = handle(request, response) { body ->
        val rows = store.outboxRows(outboxIds(body))
        val active = rows.mapNotNull { it.userExternalId }.toSet().filter { id ->
            userDao.getUserByIdpExternalId(id)?.let { !it.deleted && !it.deactivated && !it.localUser } == true
        }.toSet()
        val entries = rows.filter { it.userExternalId in active }.map { row ->
            listOfNotNull(
                "id" to row.id.toString(),
                "created" to row.created!!.time,
                "user" to row.userExternalId,
                "subject" to row.subject,
                row.link?.let { "link" to it },
            ).toMap()
        }
        MHubHttp.json(response, 200, mapOf("entries" to entries))
    }

    /** The ids of rows of the outbox in [body] (`ids`, at most [MAX_OUTBOX_PAGE] keys as strings). */
    private fun outboxIds(body: ClaimSet): Set<Long> {
        val ids = body.array("ids") ?: throw BadRequest("ids")
        if (ids.size > MAX_OUTBOX_PAGE) throw BadRequest("${ids.size} ids")
        return ids.map { value ->
            (value as? JsonValue.Str)?.value?.takeIf { OUTBOX_ID.matches(it) }?.toLong() ?: throw BadRequest("an id")
        }.toSet()
    }

    /**
     * A user unknown deleted or deactivated at the Hub (404) at [at]: a logout row, so a first launch racing it is
     * neither made ([putUser]) nor gets a ticket. None if one since [since] is there (a deactivation told again: one at
     * its time or later covers every launch it races; the rows have no kind, so nothing earlier does).
     */
    private fun endUnknown(externalId: String, at: Instant, since: Instant) {
        if (store.isLoggedOut(null, externalId, since)) return
        store.insertLogout(null, externalId, at)
        sessionCheck.invalidateCache()
        tickets.revoke(userExternalId = externalId)
    }

    private class BadRequest(message: String) : Exception(message)

    /** [putUser]: a user unknown not made (known_only). */
    private class UnknownUserException : Exception()

    /** [putUser]: a user unknown logged out since the state pushed, not made. */
    private class LoggedOutException : Exception()

    /**
     * The checks of every call: the connector's secret (404 else: the interface isn't there for anybody else), an id of
     * the rules, a JSON body of at most 64 KB; then [block], a [BadRequest] or [ClaimException] answered 400.
     */
    private fun handle(
        request: HttpServletRequest,
        response: HttpServletResponse,
        externalId: String? = null,
        body: Boolean = true,
        maxBody: Int = MAX_BODY,
        whileSetup: Boolean = false,
        block: (ClaimSet) -> Unit,
    ) {
        val requestId = MHubHttp.requestId(request, response)
        val internalPort = service.config.internalPort
        if (!auth.isConnector(request) || (internalPort > 0 && request.localPort != internalPort)) {
            if (internalPort > 0 && request.localPort == internalPort) {
                // On the internal port, where only the connector calls (LoggingFilter takes its calls as known): a
                // wrong secret there is somebody inside the cluster trying (or the connector with a secret of
                // before a rotation: a rule banning on this title needs the connector's address in its ignoreip).
                SecurityLogging.logWarn(request, this::class.java, "M-HUB INTERNAL INTERFACE: NOT THE CONNECTOR",
                    logAccess = true)
            } else {
                // Debug only: anybody may knock on the application's port, and the log isn't theirs to fill.
                log.debug { "Internal interface [$requestId] ${request.method} ${request.requestURI} refused: not the connector." }
            }
            return MHubHttp.error(response, 404, "not_found")
        }
        if (externalId != null && !Rules.validId(externalId)) return MHubHttp.error(response, 400, "invalid_request")
        try {
            // An error of the database reading it: 503 below, never taken for an empty one.
            if (!whileSetup) setup.refusal()?.let { return MHubHttp.error(response, 409, it) }
            val claims = if (body) {
                val bytes = MHubHttp.body(request, maxBody) ?: return MHubHttp.error(response, 413, "invalid_request")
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

        /** A target of the setup as JSON: `empty`, `test_data`. */
        private fun targetJson(target: SetupTarget) = when (target) {
            SetupTarget.EMPTY_DATABASE -> "empty"
            SetupTarget.TEST_DATA -> "test_data"
        }

        /** The longest time zone id taken (the IANA ids are shorter). */
        private const val MAX_ZONE = 64

        /**
         * An IANA time zone of a region (`Area/Location`, e.g. `Europe/Berlin`, `Etc/UTC`): no legacy id (`EST`,
         * `SystemV/AST4`), none [TimeZone.getTimeZone] would take for GMT.
         */
        internal fun ianaZone(id: String): Boolean = id.length <= MAX_ZONE && IANA_ZONE.matches(id) &&
            !id.startsWith("SystemV/") && id in java.time.ZoneId.getAvailableZoneIds() && id in TimeZone.getAvailableIDs()

        private val IANA_ZONE = Regex("^[A-Z][A-Za-z_]+(/[A-Za-z0-9_+-]+)+$")

        /** The longest calendar domain taken (a host name). */
        private const val MAX_DOMAIN = 253

        /** The issuer of the tenant binding in the mode connector: the connector holds the binding to the Hub. */
        const val ISSUER = "connector"
        private const val MAX_BODY = 64 * 1024

        /**
         * A user pushed with up to [MAX_GROUPS] groups: ids of up to 128 bytes, names of up to 320 characters (as JSON
         * of the connector, `<`, `>` and `&` escaped as six bytes each), about 5 MB at most.
         */
        private const val MAX_USER_BODY = 8 * 1024 * 1024

        /** The clocks of the Hub and of ProjectForge may differ so much: a logout so long before a launch refuses it. */
        val CLOCK_SKEW: Duration = Duration.ofSeconds(5)

        /** A launch counts from at most so long before its ticket (the kit takes a launch token 60 s, plus skew). */
        val MAX_LAUNCH_AGE: Duration = Duration.ofSeconds(90)

        /**
         * A logout counts from at most so long before its receipt (`as_of` of `/sessions/end`): the kit takes an event
         * 5 minutes after its issue, the connector tries a call again for about 35 minutes.
         */
        val MAX_LOGOUT_AGE: Duration = Duration.ofHours(1)

        /** The most rows of the outbox in a page and in an acknowledgement. */
        const val MAX_OUTBOX_PAGE = 500

        const val DEFAULT_OUTBOX_PAGE = 100

        private val OUTBOX_LIMIT = Regex("^[1-9][0-9]{0,3}$")

        /** The key of a row of the outbox: a positive long, as a string. */
        private val OUTBOX_ID = Regex("^[1-9][0-9]{0,17}$")

        /** The groups of a user: those of the Hub's directory (contract 7.1 allows more than a token's 200). */
        private const val MAX_GROUPS = 10_000
    }
}
