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
import jakarta.servlet.http.HttpSession
import jakarta.servlet.http.HttpSessionEvent
import jakarta.servlet.http.HttpSessionIdListener
import jakarta.servlet.http.HttpSessionListener
import org.projectforge.login.LoginService
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Service
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

private val log = KotlinLogging.logger {}

/**
 * The sessions of the instance in the mode connector (contract 14.8: in the memory of its one replica, revocable at
 * once): every session by its id, while it lives. The connector ends them at once (an event, a deactivation, a
 * deletion: [end]), lists the users of the Hub with an open session ([openUsers]) for its refresh every 5 minutes
 * and confirms their sessions ([confirm]). A session ends ([expired]: by [MHubSessionCheck] at its next request, by
 * [sweep] every minute) after [ABSOLUTE], and once not confirmed for [CONFIRMATION_GRACE] (fail closed, a dead
 * connector leaves no session running; a later confirmation doesn't bring it back). Each session's idle timeout is at
 * most [IDLE].
 */
@Service
class MHubSessions : HttpSessionListener, HttpSessionIdListener {
    @Autowired
    private lateinit var service: MHubService

    private val sessions = ConcurrentHashMap<String, HttpSession>()

    /** The clock in millis (the tests set their own). */
    internal var clock: () -> Long = System::currentTimeMillis

    override fun sessionCreated(event: HttpSessionEvent) {
        if (!service.connector) return
        val session = event.session
        if (session.maxInactiveInterval <= 0 || session.maxInactiveInterval > IDLE.seconds) {
            session.maxInactiveInterval = IDLE.seconds.toInt()
        }
        sessions[session.id] = session
    }

    override fun sessionDestroyed(event: HttpSessionEvent) {
        sessions.remove(event.session.id)
    }

    /** A new id of a session (the second factor, Spring's protection against session fixation): its key moves. */
    override fun sessionIdChanged(event: HttpSessionEvent, oldSessionId: String) {
        val session = sessions.remove(oldSessionId) ?: return
        sessions[event.session.id] = session
    }

    /** The session of the id [id], if it lives. */
    fun get(id: String): HttpSession? = sessions[id]

    /** The users of the Hub with an open session. */
    fun openUsers(): Set<String> = sessions.values.mapNotNullTo(sortedSetOf()) { hubUser(it) }

    /**
     * The sessions of the Hub (its sid) of the users of the Hub with an open session, by user, at most [MAX_SIDS] each
     * (the answer bounded), others at each call (shuffled: each is listed sooner or later): the connector ends those the
     * platform logged out again (a logout it lost).
     */
    fun openSids(): Map<String, Set<String>> {
        val result = sortedMapOf<String, MutableSet<String>>()
        sessions.values.shuffled().forEach { session ->
            val user = hubUser(session) ?: return@forEach
            val sid = attribute(session, MHubSessionCheck.SID)?.takeIf { it.isNotEmpty() } ?: return@forEach
            val sids = result.getOrPut(user) { sortedSetOf() }
            if (sids.size < MAX_SIDS) sids.add(sid)
        }
        return result
    }

    /**
     * The sessions of the users [users] confirmed by the connector as of [at] (when it read them from the directory, at
     * most [now]; a later confirmation of the session kept) and passed on a change. A session expired already at [now]
     * ends instead: a confirmation never brings one back.
     */
    fun confirm(users: Collection<String>, now: Long = clock(), at: Long = now) {
        val confirmedAt = minOf(at, now)
        val given = users.toSet()
        sessions.values.forEach { session ->
            if (hubUser(session) !in given) return@forEach
            if (expired(session, now)) {
                invalidate(session)
            } else {
                try {
                    // Per session: two confirmations at once (two replicas of the connector) never lower it.
                    synchronized(session) {
                        if (confirmedAt > (session.getAttribute(CONFIRMED_AT) as? Long ?: 0L)) {
                            session.setAttribute(CONFIRMED_AT, confirmedAt)
                        }
                    }
                } catch (ex: IllegalStateException) {
                    // invalidated meanwhile
                }
            }
        }
    }

    /**
     * Whether [session] is over at [now]: older than [ABSOLUTE], or, in the mode connector, a session of a user of the
     * Hub whose last confirmation (the login counts as one) is older than [CONFIRMATION_GRACE]; a session without one
     * (the external access of the data transfer) has the timeouts only. An invalidated session is over.
     */
    fun expired(session: HttpSession, now: Long = clock()): Boolean = try {
        val loginAt = session.getAttribute(MHubSessionCheck.LOGIN_AT) as? Long ?: session.creationTime
        val confirmedAt = maxOf(loginAt, session.getAttribute(CONFIRMED_AT) as? Long ?: 0L)
        now - loginAt >= ABSOLUTE.toMillis() ||
                service.connector && hubUser(session) != null && now - confirmedAt >= CONFIRMATION_GRACE.toMillis()
    } catch (ex: IllegalStateException) {
        true // invalidated meanwhile
    }

    /** Ends every session that is over ([expired]), every minute: those without a request too. */
    @Scheduled(fixedDelay = 60_000L, initialDelay = 60_000L)
    fun sweep() {
        if (!service.connector) return
        val now = clock()
        var ended = 0
        sessions.values.forEach { session ->
            if (expired(session, now)) {
                invalidate(session)
                ended++
            }
        }
        if (ended > 0) log.info { "$ended session(s) over (not confirmed by the connector, or the absolute timeout)." }
    }

    /**
     * Ends at once every session of the user [user] (those logged in at [loggedInBefore] or earlier: a logout of the
     * Hub at that time; null: all) or of the session [sid] of the Hub.
     */
    fun end(user: String? = null, sid: String? = null, loggedInBefore: Instant? = null) {
        var ended = 0
        sessions.values.forEach { session ->
            if (user != null && hubUser(session) == user && loggedInBy(session, loggedInBefore) ||
                sid != null && attribute(session, MHubSessionCheck.SID) == sid
            ) {
                invalidate(session)
                ended++
            }
        }
        if (ended > 0) log.info { "$ended session(s) ended by the connector." }
    }

    /** Whether [session] logged in at [before] or earlier (null: any); an invalidated one did. */
    private fun loggedInBy(session: HttpSession, before: Instant?): Boolean = before == null || try {
        MHubSessionCheck.loginAt(session) <= before.toEpochMilli()
    } catch (ex: IllegalStateException) {
        true // invalidated meanwhile
    }

    /** Ends the session of the id [id], if it lives. */
    fun endSession(id: String) {
        sessions[id]?.let { invalidate(it) }
    }

    /** Ends every session. */
    fun endAll() = sessions.values.forEach { invalidate(it) }

    private fun invalidate(session: HttpSession) {
        sessions.remove(session.id)
        try {
            session.invalidate()
        } catch (ex: IllegalStateException) {
            // invalidated meanwhile
        }
    }

    /** For the tests: a session registered (the listener isn't called for mock sessions). */
    internal fun register(session: HttpSession) {
        sessions[session.id] = session
    }

    /** For the tests: every session forgotten, the clock the system's. */
    internal fun clearForTest() {
        sessions.clear()
        clock = System::currentTimeMillis
    }

    companion object {
        /** The attribute of a session with its last confirmation by the connector, in millis. */
        const val CONFIRMED_AT = "MHub.confirmedAt"

        /** The most sids of a user [openSids] lists. */
        const val MAX_SIDS = 20

        /** The idle timeout of a session (contract 6.3). */
        val IDLE: Duration = Duration.ofMinutes(30)

        /** The absolute timeout of a session (contract 6.3). */
        val ABSOLUTE: Duration = Duration.ofHours(10)

        /** A session whose user the connector hasn't confirmed for this long ends (contract 14.8, 6.3). */
        val CONFIRMATION_GRACE: Duration = Duration.ofMinutes(15)

        /**
         * The user of the Hub of [session]: the one of its ticket, or a user of the Hub logged in otherwise (the app);
         * null for none (not logged in, a local user).
         */
        fun hubUser(session: HttpSession): String? {
            attribute(session, MHubSessionCheck.USER)?.let { return it }
            val user = LoginService.getUserContext(session)?.user ?: return null
            return user.idpExternalId?.takeIf { !user.localUser }
        }

        private fun attribute(session: HttpSession, name: String): String? =
            try {
                session.getAttribute(name) as? String
            } catch (ex: IllegalStateException) {
                null // invalidated meanwhile
            }
    }
}
