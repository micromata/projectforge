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
import org.projectforge.m_hub.contract.Event
import org.projectforge.m_hub.contract.EventType
import org.projectforge.m_hub.contract.TenantStatus
import org.projectforge.m_hub.contract.TokenRefusedException
import org.projectforge.m_hub.contract.TokenUncheckedException
import org.projectforge.m_hub.persistence.MHubStore
import org.projectforge.rest.core.AccessChecked
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RestController
import java.time.Instant

private val log = KotlinLogging.logger {}

/**
 * The events of the Hub (contract 8, RFC 8935 push delivery): a Security Event Token per POST, processed once per jti.
 * What takes something away acts at once (deactivation, deletion, logout); what could give something back is only a
 * hint, applied at the next launch of the user (the proof of concept has no directory client yet).
 */
@RestController
@AccessChecked("PUBLIC: event token of the Hub (MHubEventsRest.events)")
class MHubEventsRest {
    @Autowired
    private lateinit var service: MHubService

    @Autowired
    private lateinit var store: MHubStore

    @Autowired
    private lateinit var mirror: MHubMirrorService

    @Autowired
    private lateinit var sessionCheck: MHubSessionCheck

    @PostMapping("/platform/v1/events")
    fun events(request: HttpServletRequest, response: HttpServletResponse) {
        val requestId = MHubHttp.requestId(request, response)
        if (!service.enabled) return MHubHttp.error(response, 404, "not_found")
        val type = request.contentType?.substringBefore(';')?.trim()
        if (!type.equals("application/secevent+jwt", ignoreCase = true)) return err(response, 400, "invalid_request")
        val bytes = MHubHttp.body(request, MAX_BODY) ?: return err(response, 400, "invalid_request")
        val event = try {
            service.verifier.verifyEvent(String(bytes, Charsets.US_ASCII).trim())
        } catch (ex: TokenRefusedException) {
            log.info { "Event [$requestId] refused: ${ex.message}" }
            return err(response, 400, ex.refusal.eventError)
        } catch (ex: TokenUncheckedException) {
            log.warn { "Event [$requestId] not checked: ${ex.message}" }
            return MHubHttp.error(response, 503, "unavailable")
        }
        if (!store.useTokenId(event.issuer, event.tokenId, Instant.now().plus(EVENT_JTI_KEPT))) {
            log.debug { "Event [$requestId] ${event.type} ${event.tokenId} processed before." }
            return MHubHttp.json(response, 202, null)
        }
        try {
            process(event)
        } catch (ex: Exception) {
            // Not processed fully: the jti forgotten, the Hub delivers it again (contract 8.1).
            store.forgetTokenId(event.issuer, event.tokenId)
            log.error(ex) { "Event [$requestId] ${event.type} not processed: ${ex.message}" }
            return MHubHttp.error(response, 503, "unavailable")
        }
        log.info { "Event [$requestId] ${event.type} processed." }
        MHubHttp.json(response, 202, null)
    }

    private fun process(event: Event) {
        if (!event.known) return // A type of a later minor version: accepted and ignored.
        when (event.type) {
            EventType.USER_DEACTIVATED -> mirror.deactivateUser(event.user)
            EventType.USER_DELETED -> {
                mirror.deleteUser(event.user)
                store.insertLogout(null, event.user)
            }

            EventType.SESSION_LOGOUT -> store.insertLogout(event.sessionId.ifEmpty { null }, event.user.ifEmpty { null })
            EventType.GROUP_DELETED -> mirror.deleteGroup(event.group)
            EventType.TENANT_DELETED -> store.findTenant(event.issuer, event.tenant.id)?.let { tenant ->
                if (tenant.status != TenantStatus.PURGED) store.updateTenant(tenant.id!!) { it.status = TenantStatus.DELETING }
            }

            // Hints (contract 8.1): the state is taken at the next launch of the user; no directory client yet.
            else -> log.info { "Event ${event.type} (a hint) taken at the next launch." }
        }
        sessionCheck.invalidateCache()
    }

    /** An answer of RFC 8935, section 2.3: `{"err": code}`. */
    private fun err(response: HttpServletResponse, status: Int, code: String) {
        MHubHttp.json(response, status, mapOf("err" to code))
    }

    companion object {
        private const val MAX_BODY = 16 * 1024
        private val EVENT_JTI_KEPT = java.time.Duration.ofDays(7)
    }
}
