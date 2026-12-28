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

import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Duration
import java.time.Instant
import java.util.Base64
import java.util.HexFormat
import java.util.concurrent.ConcurrentHashMap
import org.springframework.stereotype.Service

/**
 * The tickets of the login handover (mode connector, contract 14.8): the connector, having checked the Hub's launch,
 * asks for a ticket of the user and gives it to the browser in a cookie with its 303 to `GET /auth/m-hub/enter`
 * ([MHubEnterRest]), which redeems it once within [LIFETIME] (at most 60 s by the contract). Kept by their hash, in memory (one instance of ProjectForge; a restart only fails the logins in
 * flight).
 */
@Service
class MHubTicketService {
    /** A ticket: [issued] the start of its login (the launch, [MHubInternalRest.ticket]), [expires] its end. */
    data class Ticket(
        val userExternalId: String,
        val sid: String?,
        val target: String?,
        val issued: Instant,
        val expires: Instant,
    )

    private val tickets = ConcurrentHashMap<String, Ticket>()
    private val random = SecureRandom()

    /**
     * A new ticket of the user [userExternalId], the session [sid] of the Hub, the [target] of the launch, its login
     * counting from [issued] (a logout from then on refuses it), living [LIFETIME] from [now] (its request).
     */
    fun issue(
        userExternalId: String,
        sid: String?,
        target: String?,
        issued: Instant = Instant.now(),
        now: Instant = Instant.now(),
    ): String {
        tickets.entries.removeIf { !it.value.expires.isAfter(now) }
        if (tickets.size >= MAX_TICKETS) throw IllegalStateException("too many tickets in flight")
        val bytes = ByteArray(32).also { random.nextBytes(it) }
        val ticket = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        tickets[hash(ticket)] = Ticket(userExternalId, sid, target, issued, now.plus(LIFETIME))
        return ticket
    }

    /** The ticket [ticket], removed: null if unknown, used or expired. */
    fun redeem(ticket: String, now: Instant = Instant.now()): Ticket? {
        if (ticket.length > 100) return null
        val found = tickets.remove(hash(ticket)) ?: return null
        return found.takeIf { it.expires.isAfter(now) }
    }

    /**
     * Revokes the tickets not yet redeemed of the user [userExternalId] and of the session [sid] of the Hub (either
     * null: none of it; of the user only those issued at [issuedBefore] or earlier, a logout of the Hub at that time,
     * null: all): a logout, a deactivation or a deletion in the ticket's window ends it at once. A ticket issued
     * concurrently is refused at its redemption all the same ([MHubEnterRest]: a logout since [Ticket.issued]).
     */
    fun revoke(userExternalId: String? = null, sid: String? = null, issuedBefore: Instant? = null) {
        tickets.entries.removeIf { (_, t) ->
            (userExternalId != null && t.userExternalId == userExternalId && (issuedBefore == null || !t.issued.isAfter(issuedBefore))) ||
                (sid != null && t.sid == sid)
        }
    }

    private fun hash(ticket: String): String =
        HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(ticket.toByteArray(Charsets.UTF_8)))

    companion object {
        val LIFETIME: Duration = Duration.ofSeconds(30)
        private const val MAX_TICKETS = 10_000
    }
}
