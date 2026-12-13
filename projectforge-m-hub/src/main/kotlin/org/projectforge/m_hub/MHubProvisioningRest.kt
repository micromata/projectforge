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
import org.projectforge.m_hub.contract.ClaimException
import org.projectforge.m_hub.contract.ClaimSet
import org.projectforge.m_hub.contract.ContractVersion
import org.projectforge.m_hub.contract.GroupRef
import org.projectforge.m_hub.contract.Identity
import org.projectforge.m_hub.contract.JsonFormatException
import org.projectforge.m_hub.contract.Profile
import org.projectforge.m_hub.contract.Rules
import org.projectforge.m_hub.contract.Scope
import org.projectforge.m_hub.contract.StrictJson
import org.projectforge.m_hub.contract.TenantStatus
import org.projectforge.m_hub.contract.TokenRefusedException
import org.projectforge.m_hub.contract.TokenUncheckedException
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
import java.time.format.DateTimeFormatter

private val log = KotlinLogging.logger {}

/**
 * The provisioning of the tenant by the Hub (contract 4.1, 4.4; `cvepilot-platform-api.openapi.yaml`, the paths of
 * every product): a system token of the Hub with the scope `projectforge.provision`, the header `Platform-Contract`.
 * ProjectForge is deployed per tenant: it binds the first tenant created and refuses another one (409).
 */
@RestController
@RequestMapping("/api/v1/platform/tenants")
@AccessChecked("PUBLIC: system token of the Hub with the scope projectforge.provision (MHubProvisioningRest.authorize)")
class MHubProvisioningRest {
    @Autowired
    private lateinit var service: MHubService

    @Autowired
    private lateinit var store: MHubStore

    @Autowired
    private lateinit var mirror: MHubMirrorService

    @PutMapping("/{externalId}")
    fun put(@PathVariable externalId: String, request: HttpServletRequest, response: HttpServletResponse) {
        handle(request, response, externalId) { issuer ->
            val body = jsonBody(request, response) ?: return@handle
            val name = try {
                body.text("name")
            } catch (ex: ClaimException) {
                null
            }
            if (name.isNullOrEmpty()) return@handle MHubHttp.error(response, 400, "invalid_request")
            val existing = store.findTenant(issuer, externalId)
            if (existing != null) {
                if (existing.status == TenantStatus.PURGED) return@handle MHubHttp.error(response, 409, "tenant_purged")
                // adminGroup counts only when the tenant is created (contract 4.1).
                val tenant = if (existing.name != name) store.updateTenant(existing.id!!) { it.name = name } else existing
                return@handle MHubHttp.json(response, 200, tenantJson(tenant))
            }
            val adminGroup = try {
                body.obj("adminGroup")?.let { groupOf(it) ?: return@handle MHubHttp.error(response, 400, "invalid_request") }
            } catch (ex: ClaimException) {
                return@handle MHubHttp.error(response, 400, "invalid_request")
            }
            if (store.currentTenant() != null) {
                // One deployment per tenant (change request B of dev-docs/m-hub.md).
                log.warn { "Provisioning of a second tenant ${Rules.short(externalId)} refused: ProjectForge serves one tenant." }
                return@handle MHubHttp.error(response, 409, "transition_not_allowed")
            }
            adminGroup?.let { mirror.ensureGroup(it) }
            val tenant = store.insertTenant(MHubTenantDO().also {
                it.issuer = issuer
                it.externalId = externalId
                it.name = name
                it.status = TenantStatus.ACTIVE
                it.adminGroupExternalId = adminGroup?.id
            })
            log.info { "Hub tenant ${Rules.short(externalId)} '$name' provisioned." }
            MHubHttp.json(response, 201, tenantJson(tenant))
        }
    }

    @GetMapping("/{externalId}")
    fun get(@PathVariable externalId: String, request: HttpServletRequest, response: HttpServletResponse) {
        handle(request, response, externalId) { issuer ->
            val tenant = store.findTenant(issuer, externalId) ?: return@handle MHubHttp.error(response, 404, "not_found")
            MHubHttp.json(response, 200, tenantJson(tenant))
        }
    }

    @DeleteMapping("/{externalId}")
    fun delete(@PathVariable externalId: String, request: HttpServletRequest, response: HttpServletResponse) {
        handle(request, response, externalId) { issuer ->
            val tenant = store.findTenant(issuer, externalId) ?: return@handle MHubHttp.error(response, 404, "not_found")
            val result = if (tenant.status == TenantStatus.ACTIVE || tenant.status == TenantStatus.SUSPENDED) {
                // No purge by ProjectForge itself: the operator deletes the deployment (change request B).
                log.warn { "Hub tenant ${Rules.short(externalId)} deleted at the Hub: every login refused; the deployment is the operator's to delete." }
                store.updateTenant(tenant.id!!) { it.status = TenantStatus.DELETING }
            } else tenant
            MHubHttp.json(response, 202, tenantJson(result))
        }
    }

    @PostMapping("/{externalId}/suspend")
    fun suspend(@PathVariable externalId: String, request: HttpServletRequest, response: HttpServletResponse) {
        transition(request, response, externalId, TenantStatus.SUSPENDED, setOf(TenantStatus.ACTIVE, TenantStatus.SUSPENDED))
    }

    @PostMapping("/{externalId}/resume")
    fun resume(@PathVariable externalId: String, request: HttpServletRequest, response: HttpServletResponse) {
        transition(
            request, response, externalId, TenantStatus.ACTIVE,
            setOf(TenantStatus.ACTIVE, TenantStatus.SUSPENDED, TenantStatus.DELETING),
        )
    }

    @PutMapping("/{externalId}/admin-group")
    fun adminGroup(@PathVariable externalId: String, request: HttpServletRequest, response: HttpServletResponse) {
        handle(request, response, externalId) { issuer ->
            val body = jsonBody(request, response) ?: return@handle
            val group = try {
                groupOf(body)
            } catch (ex: ClaimException) {
                null
            } ?: return@handle MHubHttp.error(response, 400, "invalid_request")
            val tenant = store.findTenant(issuer, externalId) ?: return@handle MHubHttp.error(response, 404, "not_found")
            if (tenant.status != TenantStatus.ACTIVE && tenant.status != TenantStatus.SUSPENDED) {
                return@handle MHubHttp.error(response, 409, "tenant_not_active")
            }
            mirror.ensureGroup(group)
            store.updateTenant(tenant.id!!) { it.adminGroupExternalId = group.id }
            log.info { "Hub tenant ${Rules.short(externalId)}: admin group ${Rules.short(group.id)}." }
            MHubHttp.json(response, 204, null)
        }
    }

    private fun transition(
        request: HttpServletRequest,
        response: HttpServletResponse,
        externalId: String,
        to: TenantStatus,
        from: Set<TenantStatus>,
    ) {
        handle(request, response, externalId) { issuer ->
            val tenant = store.findTenant(issuer, externalId) ?: return@handle MHubHttp.error(response, 404, "not_found")
            when {
                tenant.status == TenantStatus.PURGED -> MHubHttp.error(response, 409, "tenant_purged")
                tenant.status !in from -> MHubHttp.error(response, 409, "transition_not_allowed")
                else -> {
                    val result = if (tenant.status != to) store.updateTenant(tenant.id!!) { it.status = to } else tenant
                    if (tenant.status != to) log.info { "Hub tenant ${Rules.short(externalId)}: ${tenant.status} -> $to." }
                    MHubHttp.json(response, 200, tenantJson(result))
                }
            }
        }
    }

    /**
     * The checks of every call (contract 12, 3.3): the Hub mode on (else 404), the header `Platform-Contract` (400
     * before the token), a system token of the provisioning (401), an id of the rules (400); then [block] with the
     * issuer.
     */
    private fun handle(
        request: HttpServletRequest,
        response: HttpServletResponse,
        externalId: String,
        block: (issuer: String) -> Unit,
    ) {
        val requestId = MHubHttp.requestId(request, response)
        if (!service.enabled) return MHubHttp.error(response, 404, "not_found")
        if (!ContractVersion.acceptsHeader(MHubHttp.contractHeader(request))) {
            return MHubHttp.error(response, 400, "contract_version")
        }
        val identity = try {
            authorize(request)
        } catch (ex: TokenRefusedException) {
            log.info { "Provisioning [$requestId] refused: ${ex.message}" }
            return MHubHttp.error(response, 401, "unauthorized")
        } catch (ex: TokenUncheckedException) {
            log.warn { "Provisioning [$requestId] not checked: ${ex.message}" }
            return MHubHttp.error(response, 503, "unavailable")
        } ?: return MHubHttp.error(response, 401, "unauthorized")
        if (!Rules.validId(externalId)) return MHubHttp.error(response, 400, "invalid_request")
        try {
            block(identity.issuer)
        } catch (ex: Exception) {
            log.error(ex) { "Provisioning [$requestId] failed: ${ex.message}" }
            if (!response.isCommitted) MHubHttp.error(response, 503, "unavailable")
        }
    }

    /** The identity of a system token with the scope of the provisioning; null without a token or the scope. */
    private fun authorize(request: HttpServletRequest): Identity? {
        val token = MHubHttp.bearer(request) ?: return null
        val identity = service.verifier.verifyAs(token, Profile.SYSTEM)
        return identity.takeIf { it.hasScope(Scope.PROVISION) }
    }

    /** The JSON object of the body: 415 if not JSON, 413 if longer than 64 KB, 400 if malformed (null then). */
    private fun jsonBody(request: HttpServletRequest, response: HttpServletResponse): ClaimSet? {
        val type = request.contentType?.substringBefore(';')?.trim()
        if (!type.equals("application/json", ignoreCase = true)) {
            MHubHttp.error(response, 415, "invalid_request")
            return null
        }
        val bytes = MHubHttp.body(request, MAX_BODY) ?: run {
            MHubHttp.error(response, 413, "invalid_request")
            return null
        }
        return try {
            ClaimSet(StrictJson.parseObject(bytes, StrictJson.TOKEN_MAX_DEPTH).members)
        } catch (ex: JsonFormatException) {
            MHubHttp.error(response, 400, "invalid_request")
            null
        }
    }

    /** A group `{"id", "name"}` by the rules of 3.1; null if it isn't one. */
    private fun groupOf(body: ClaimSet): GroupRef? {
        val id = body.id("id") ?: return null
        val name = body.text("name")
        return if (name.isEmpty()) null else GroupRef(id, name)
    }

    private fun tenantJson(tenant: MHubTenantDO): Map<String, Any?> = linkedMapOf(
        "externalId" to tenant.externalId,
        "name" to tenant.name,
        "status" to tenant.status!!.name.lowercase(),
        "statusChanged" to tenant.lastUpdate?.toInstant()?.let { DateTimeFormatter.ISO_INSTANT.format(it) },
    )

    companion object {
        private const val MAX_BODY = 64 * 1024
    }
}
