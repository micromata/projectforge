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

import jakarta.servlet.http.HttpSession
import org.projectforge.framework.persistence.user.api.UserContext
import org.projectforge.login.SessionValidityCheck
import org.projectforge.m_hub.contract.TenantStatus
import org.projectforge.m_hub.persistence.MHubStore
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.stereotype.Service
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

/**
 * Ends a session of a user of the Hub (launched, its attributes [SID], [USER], [LOGIN_AT]; or a Hub user logged in
 * otherwise, the app) once the Hub logged it out (event `session.logout` of its sid, or of its user after the launch),
 * the tenant isn't active any more or it is over ([MHubSessions.expired]: the absolute timeout, in the mode connector
 * not confirmed by the connector in time). In the mode connector a session of a local user ends as well. A deactivated
 * user ends by the check of LoginService itself. The answer is cached for
 * [CACHE_MILLIS] per session; the connector ends sessions at once besides ([MHubSessions.end]).
 */
@Service
class MHubSessionCheck : SessionValidityCheck {
    @Autowired
    private lateinit var service: MHubService

    @Autowired
    private lateinit var store: MHubStore

    @Autowired
    private lateinit var sessions: MHubSessions

    private class Checked(val valid: Boolean, val at: Long)

    private val cache = ConcurrentHashMap<String, Checked>()

    override fun isValid(session: HttpSession, userContext: UserContext): Boolean {
        val launched = session.getAttribute(USER) as? String
        if (!service.enabled) return launched == null
        // A user of the Hub by any login (a launch, the app): its sessions end with the Hub's logout as well. In the
        // mode connector nobody else has a session (no local account logs in, contract 14.8).
        val pfUser = userContext.user
        val user = launched ?: pfUser?.idpExternalId?.takeIf { pfUser.localUser.not() } ?: return !service.connector
        val now = sessions.clock()
        cache[session.id]?.let { if (now - it.at < CACHE_MILLIS) return it.valid }
        val sid = session.getAttribute(SID) as? String
        val loginAt = loginAt(session)
        val valid = !sessions.expired(session, now) &&
                store.currentTenant()?.status == TenantStatus.ACTIVE &&
                !store.isLoggedOut(sid, null, null) &&
                !store.isLoggedOut(null, user, Instant.ofEpochMilli(loginAt))
        if (cache.size > MAX_CACHED) cache.entries.removeIf { now - it.value.at >= CACHE_MILLIS }
        cache[session.id] = Checked(valid, now)
        return valid
    }

    /** Forgets every cached answer: an event acts at once. */
    fun invalidateCache() = cache.clear()

    companion object {
        const val SID = "MHub.sid"
        const val USER = "MHub.user"
        const val LOGIN_AT = "MHub.loginAt"

        /**
         * The time of the login of [session], to compare with a logout of the Hub: [LOGIN_AT] (a handover of the mode
         * connector: the Hub's clock less the skew; a launch of the mode direct: ProjectForge's clock, its logouts at
         * their receipt), else its creation (a token login, the app or DAV: ProjectForge's clock) less
         * [MHubInternalRest.CLOCK_SKEW], so a logout of the Hub's clock ends it all the same (fail closed).
         */
        fun loginAt(session: HttpSession): Long =
            session.getAttribute(LOGIN_AT) as? Long ?: (session.creationTime - MHubInternalRest.CLOCK_SKEW.toMillis())
        private const val CACHE_MILLIS = 10_000L
        private const val MAX_CACHED = 10_000
    }
}
