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

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.projectforge.business.test.AbstractTestBase
import org.projectforge.business.user.UserDao
import org.projectforge.business.user.UserGroupCache
import org.projectforge.login.LoginService
import org.projectforge.m_hub.contract.EventType
import org.projectforge.m_hub.contract.KeySet
import org.projectforge.m_hub.contract.PlatformVerifier
import org.projectforge.m_hub.contract.Product
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import java.net.URLEncoder

/**
 * The proof of concept end to end, inside ProjectForge: the Hub provisions the tenant, launches users into it, and its
 * events end their sessions (dev-docs/m-hub.md).
 */
class MHubPocTest : AbstractTestBase() {
    @Autowired
    private lateinit var service: MHubService

    @Autowired
    private lateinit var provisioning: MHubProvisioningRest

    @Autowired
    private lateinit var launchRest: MHubLaunchRest

    @Autowired
    private lateinit var eventsRest: MHubEventsRest

    @Autowired
    private lateinit var sessionCheck: MHubSessionCheck

    @Autowired
    private lateinit var enterRest: MHubEnterRest

    @Autowired
    private lateinit var userDao: UserDao

    @Autowired
    private lateinit var userGroupCache: UserGroupCache

    private val hub = TestHub()

    @BeforeEach
    fun setUpHub() {
        persistenceService.runInTransaction { context ->
            listOf("MHubLogoutDO", "MHubJtiDO", "MHubTenantDO").forEach { context.executeUpdate("delete from $it") }
        }
        val verifier = PlatformVerifier(
            Product.PROJECTFORGE, hub.issuer, KeySet({ hub.jwks() }),
            { issuer, externalId -> service.tenantStatus(issuer, externalId) },
        )
        service.enableForTest({
            enabled = true
            mode = MHubConfig.Mode.DIRECT
            issuer = hub.issuer
            launchOrigins = listOf(hub.issuer)
            logoutUrl = "${hub.issuer}/logout"
        }, verifier)
    }

    @Test
    fun `provisioning refuses what isn't the Hub's provisioning`() {
        assertEquals(400, put("acme", """{"name":"Acme"}""", contract = null).status)
        assertEquals(401, put("acme", """{"name":"Acme"}""", token = null).status)
        assertEquals(401, put("acme", """{"name":"Acme"}""", token = hub.accessToken("u-1", "acme")).status)
        // Another scope (the outbox of a tenant) isn't the provisioning.
        assertEquals(401, put("acme", """{"name":"Acme"}""", token = hub.systemToken("projectforge.outbox", "acme")).status)
        // The token of another product.
        assertEquals(401, put("acme", """{"name":"Acme"}""", token = TestHub(product = Product("cvepilot")).systemToken("cvepilot.provision")).status)
        assertEquals(415, put("acme", """{"name":"Acme"}""", contentType = "text/plain").status)
        assertEquals(400, put("acme", """{"name":""}""").status)
        assertEquals(400, put("acme", """{"name":"A","name":"B"}""").status)
    }

    @Test
    fun `provisioning binds one tenant`() {
        val created = put("acme", """{"name":"Acme","adminGroup":{"id":"g-admin","name":"Acme Admins"}}""")
        assertEquals(201, created.status, created.contentAsString)
        assertEquals("1.0", created.getHeader("Platform-Contract"))
        assertNotNull(created.getHeader("X-Request-Id"))
        assertTrue(created.contentAsString.contains("\"status\":\"active\""))
        assertEquals(200, put("acme", """{"name":"Acme GmbH"}""").status)
        // One deployment per tenant.
        assertEquals(409, put("beta", """{"name":"Beta"}""").status)
        assertEquals(200, call("POST", "acme/suspend").status)
        assertTrue(call("GET", "acme").contentAsString.contains("\"status\":\"suspended\""))
        assertEquals(200, call("POST", "acme/resume").status)
        assertEquals(404, call("GET", "beta").status)
        assertEquals(202, call("DELETE", "acme").status)
        assertEquals(409, call("POST", "acme/suspend").status)
        assertEquals(200, call("POST", "acme/resume").status)
    }

    @Test
    fun `launch mirrors the user and makes the members of the admin group admins`() {
        assertEquals(201, put("acme", """{"name":"Acme","adminGroup":{"id":"g-admin","name":"Acme Admins"}}""").status)
        val adminLaunch = launch(hub.launchToken("u-ann", "acme", listOf("g-admin" to "Acme Admins", "g-team" to "Team")), "/next/calendar")
        assertEquals(303, adminLaunch.response.status, adminLaunch.response.contentAsString)
        assertEquals("/next/calendar", adminLaunch.response.getHeader("Location"))
        val ann = userDao.getUserByIdpExternalId("u-ann")!!
        assertEquals("Ann", ann.firstname)
        assertEquals("Example", ann.lastname)
        assertEquals(ann.id, LoginService.getUser(adminLaunch.request)?.id)
        userGroupCache.forceReload()
        assertTrue(userGroupCache.isUserMemberOfAdminGroup(ann.id))

        // An ordinary user of the Hub is no admin.
        val bob = launch(hub.launchToken("u-bob", "acme", listOf("g-team" to "Team"), sid = "sid-2", name = "Bob Other", email = "bob@acme.example"))
        assertEquals(303, bob.response.status)
        val bobUser = userDao.getUserByIdpExternalId("u-bob")!!
        userGroupCache.forceReload()
        assertFalse(userGroupCache.isUserMemberOfAdminGroup(bobUser.id))

        // Ann loses the admin group at the Hub: no admin after her next launch.
        assertEquals(303, launch(hub.launchToken("u-ann", "acme", listOf("g-team" to "Team"), sid = "sid-3")).response.status)
        userGroupCache.forceReload()
        assertFalse(userGroupCache.isUserMemberOfAdminGroup(ann.id))
    }

    @Test
    fun `launch refuses a replay, another origin, a token in the url and a suspended tenant`() {
        assertEquals(201, put("acme", """{"name":"Acme"}""").status)
        val token = hub.launchToken("u-ann", "acme")
        assertEquals(400, launch(token, origin = "https://evil.example").response.status)
        // Refused before its check: the token isn't used up.
        assertEquals(303, launch(token).response.status)
        assertEquals(400, launch(token).response.status, "a replay")
        assertEquals(400, launch(hub.launchToken("u-ann", "acme"), tokenInUrl = true).response.status)
        assertEquals(400, launch(hub.accessToken("u-ann", "acme")).response.status, "an access token")
        // An open redirect becomes the start page.
        assertEquals("/", launch(hub.launchToken("u-ann", "acme"), "https://evil.example/").response.getHeader("Location"))
        assertEquals(200, call("POST", "acme/suspend").status)
        assertEquals(400, launch(hub.launchToken("u-ann", "acme")).response.status, "the tenant suspended")
    }

    @Test
    fun `events end sessions`() {
        assertEquals(201, put("acme", """{"name":"Acme"}""").status)
        val ann = launch(hub.launchToken("u-ann", "acme", sid = "sid-a"))
        val bob = launch(hub.launchToken("u-bob", "acme", sid = "sid-b", name = "Bob Other", email = "bob@acme.example"))
        val annSession = ann.request.getSession(false)!!
        val bobSession = bob.request.getSession(false)!!
        assertTrue(sessionCheck.isValid(annSession, LoginService.getUserContext(ann.request)!!))

        // The logout of Ann's session at the Hub.
        assertEquals(202, event(hub.event("acme", EventType.SESSION_LOGOUT, mapOf("sid" to "sid-a"))).status)
        assertFalse(sessionCheck.isValid(annSession, LoginService.getUserContext(ann.request)!!))
        assertTrue(sessionCheck.isValid(bobSession, LoginService.getUserContext(bob.request)!!))
        // A launch of the ended session of the Hub (open point 47).
        assertEquals(400, launch(hub.launchToken("u-ann", "acme", sid = "sid-a")).response.status)

        // Bob deactivated at the Hub.
        assertEquals(202, event(hub.event("acme", EventType.USER_DEACTIVATED, mapOf("user" to "u-bob"))).status)
        assertTrue(userDao.getUserByIdpExternalId("u-bob")!!.deactivated)
        assertEquals(400, launch(hub.launchToken("u-bob", "acme", sid = "sid-b2")).response.status)

        // An event once only; a refused one with the err of RFC 8935; an unknown type accepted.
        val again = hub.event("acme", EventType.SESSION_LOGOUT, mapOf("user" to "u-carl"), jti = "e-1")
        assertEquals(202, event(again).status)
        assertEquals(202, event(again).status)
        val refused = event(TestHub().event("acme", EventType.USER_DELETED, mapOf("user" to "u-x")))
        assertEquals(400, refused.status)
        assertTrue(refused.contentAsString.contains("\"err\""))
        assertEquals(202, event(hub.event("acme", "user.promoted", mapOf("user" to "u-x"))).status)
    }

    @Test
    fun `the login handover of the connector is off in the mode direct`() {
        val response = MockHttpServletResponse()
        enterRest.enter(MockHttpServletRequest("GET", MHubEnterRest.PATH), response)
        assertEquals(404, response.status)
        assertTrue(response.getHeaders("Set-Cookie").any { it.startsWith("${MHubEnterRest.COOKIE}=;") }, "the cookie deleted")
    }

    // Calls

    private fun put(
        tenant: String,
        body: String,
        token: String? = hub.systemToken(),
        contract: String? = "1.0",
        contentType: String = "application/json",
    ): MockHttpServletResponse {
        val request = MockHttpServletRequest("PUT", "/api/v1/platform/tenants/$tenant")
        token?.let { request.addHeader("Authorization", "Bearer $it") }
        contract?.let { request.addHeader("Platform-Contract", it) }
        request.contentType = contentType
        request.setContent(body.toByteArray())
        val response = MockHttpServletResponse()
        provisioning.put(tenant, request, response)
        return response
    }

    private fun call(method: String, path: String): MockHttpServletResponse {
        val request = MockHttpServletRequest(method, "/api/v1/platform/tenants/$path")
        request.addHeader("Authorization", "Bearer ${hub.systemToken()}")
        request.addHeader("Platform-Contract", "1.0")
        val response = MockHttpServletResponse()
        val tenant = path.substringBefore('/')
        when {
            path.endsWith("/suspend") -> provisioning.suspend(tenant, request, response)
            path.endsWith("/resume") -> provisioning.resume(tenant, request, response)
            method == "GET" -> provisioning.get(tenant, request, response)
            method == "DELETE" -> provisioning.delete(tenant, request, response)
        }
        return response
    }

    private class Launched(val request: MockHttpServletRequest, val response: MockHttpServletResponse)

    private fun launch(
        token: String,
        target: String? = null,
        origin: String = hub.issuer,
        tokenInUrl: Boolean = false,
    ): Launched {
        val request = MockHttpServletRequest("POST", "/auth/launch")
        request.addHeader("Origin", origin)
        request.contentType = "application/x-www-form-urlencoded"
        if (tokenInUrl) request.queryString = "token=$token"
        val body = "token=${enc(token)}" + (target?.let { "&target=${enc(it)}" } ?: "")
        request.setContent(body.toByteArray())
        val response = MockHttpServletResponse()
        launchRest.launch(request, response)
        return Launched(request, response)
    }

    private fun event(token: String): MockHttpServletResponse {
        val request = MockHttpServletRequest("POST", "/platform/v1/events")
        request.contentType = "application/secevent+jwt"
        request.setContent(token.toByteArray())
        val response = MockHttpServletResponse()
        eventsRest.events(request, response)
        return response
    }

    private fun enc(s: String) = URLEncoder.encode(s, Charsets.UTF_8)
}
