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
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.projectforge.business.test.AbstractTestBase
import org.projectforge.business.user.UserDao
import org.projectforge.business.user.UserGroupCache
import org.projectforge.login.LoginService
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.mock.web.MockFilterChain
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.util.UUID

/**
 * The internal interface of the mode connector (dev-docs/m-hub.md, C1): only the connector of the instance reaches
 * it, by its secret; it brings users, groups and roles of the Hub to ProjectForge, hands a login over by a ticket and
 * ends sessions.
 */
class MHubInternalTest : AbstractTestBase() {
    @Autowired
    private lateinit var service: MHubService

    @Autowired
    private lateinit var internal: MHubInternalRest

    @Autowired
    private lateinit var enterRest: MHubEnterRest

    @Autowired
    private lateinit var sessionCheck: MHubSessionCheck

    @Autowired
    private lateinit var portFilter: MHubInternalPortFilter

    @Autowired
    private lateinit var launchRest: MHubLaunchRest

    @Autowired
    private lateinit var eventsRest: MHubEventsRest

    @Autowired
    private lateinit var provisioning: MHubProvisioningRest

    @Autowired
    private lateinit var userDao: UserDao

    @Autowired
    private lateinit var userGroupCache: UserGroupCache

    private val secret = "s-" + UUID.randomUUID() + UUID.randomUUID()

    /** The test database is kept between runs: the ids of the users of this run are its own. */
    private val run = UUID.randomUUID().toString().take(8)

    @BeforeEach
    fun setUpConnector() {
        persistenceService.runInTransaction { context ->
            listOf("MHubLogoutDO", "MHubJtiDO", "MHubTenantDO").forEach { context.executeUpdate("delete from $it") }
        }
        val file = Files.createTempFile("m-hub", ".secret")
        Files.writeString(file, secret + "\n")
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"))
        service.enableForTest({
            enabled = true
            mode = MHubConfig.Mode.CONNECTOR
            internalSecretFile = file.toString()
            internalPort = 0
        }, null)
        assertEquals(200, call("PUT", "/tenant", """{"id":"t-acme","name":"Acme","status":"active"}""").status)
    }

    @Test
    fun `only the connector reaches the interface`() {
        assertEquals(404, call("PUT", "/tenant", """{"id":"t-acme","name":"Acme","status":"active"}""", token = null).status)
        assertEquals(404, call("PUT", "/tenant", """{"id":"t-acme","name":"Acme","status":"active"}""", token = "wrong").status)
        assertEquals(404, call("PUT", "/users/u-x", """{"active":true}""", token = secret.dropLast(1)).status)
        // Another tenant than the instance's.
        assertEquals(409, call("PUT", "/tenant", """{"id":"t-beta","name":"Beta","status":"active"}""").status)
        // A secret open to others is refused.
        val open = Files.createTempFile("m-hub", ".secret")
        Files.writeString(open, secret)
        Files.setPosixFilePermissions(open, PosixFilePermissions.fromString("rw-r--r--"))
        service.enableForTest({ internalSecretFile = open.toString() }, null)
        assertEquals(404, call("PUT", "/tenant", """{"id":"t-acme","name":"Acme","status":"active"}""").status)
    }

    @Test
    fun `users get their groups and roles from the connector`() {
        val ann = """{"name":"Ann Example","email":"ann-$run@acme.example","active":true,"groups":[{"id":"g-team","name":"Team C1"}],"roles":["PF_Admin","PF_Finance"]}"""
        assertEquals(200, call("PUT", "/users/u-ann-$run", ann).status)
        val user = userDao.getUserByIdpExternalId("u-ann-$run")!!
        userGroupCache.forceReload()
        assertTrue(userGroupCache.isUserMemberOfAdminGroup(user.id))
        assertTrue(userGroupCache.isUserMemberOfFinanceGroup(user.id))
        // The role taken away by the role mapping of the Hub.
        assertEquals(200, call("PUT", "/users/u-ann-$run", ann.replace(""""PF_Admin","PF_Finance"""", """"PF_Finance"""")).status)
        userGroupCache.forceReload()
        assertFalse(userGroupCache.isUserMemberOfAdminGroup(user.id))
        assertTrue(userGroupCache.isUserMemberOfFinanceGroup(user.id))
        assertEquals(400, call("PUT", "/users/u-ann-$run", ann.replace("PF_Finance", "ROOT")).status, "an unknown role")
        assertEquals(400, call("PUT", "/users/u-ann-$run", """{"name":"Ann"}""").status, "active missing")
    }

    @Test
    fun `a ticket logs the user in once, from the same origin`() {
        assertEquals(200, call("PUT", "/users/u-bob-$run", """{"name":"Bob Other","email":"bob-$run@acme.example","active":true}""").status)
        val ticket = ticket("u-bob-$run", "sid-$run", "/next/calendar")
        assertEquals(400, enter(ticket, site = "cross-site").response.status)
        // Refused before the ticket is redeemed: it isn't used up.
        val entered = enter(ticket)
        assertEquals(303, entered.response.status)
        assertEquals("/next/calendar", entered.response.getHeader("Location"))
        assertEquals(userDao.getUserByIdpExternalId("u-bob-$run")!!.id, LoginService.getUser(entered.request)?.id)
        assertEquals(400, enter(ticket).response.status, "a ticket twice")
        assertEquals(400, enter("forged").response.status)

        // The session of the Hub ends: the session of ProjectForge too, and no new ticket of it.
        val session = entered.request.getSession(false)!!
        assertTrue(sessionCheck.isValid(session, LoginService.getUserContext(entered.request)!!))
        assertEquals(204, call("POST", "/sessions/end", """{"sid":"sid-$run"}""").status)
        assertFalse(sessionCheck.isValid(session, LoginService.getUserContext(entered.request)!!))
        assertEquals(409, call("POST", "/tickets", """{"user":"u-bob-$run","sid":"sid-$run"}""").status)
    }

    @Test
    fun `a deactivated user and a suspended tenant get no login`() {
        assertEquals(200, call("PUT", "/users/u-cara-$run", """{"name":"Cara C","email":"cara-$run@acme.example","active":true}""").status)
        val entered = enter(ticket("u-cara-$run", "sid-cara", null))
        assertEquals(303, entered.response.status)
        assertEquals("/", entered.response.getHeader("Location"))
        val session = entered.request.getSession(false)!!

        assertEquals(200, call("PUT", "/tenant", """{"id":"t-acme","name":"Acme","status":"suspended"}""").status)
        assertFalse(sessionCheck.isValid(session, LoginService.getUserContext(entered.request)!!))
        assertEquals(409, call("POST", "/tickets", """{"user":"u-cara-$run"}""").status)
        assertEquals(200, call("PUT", "/tenant", """{"id":"t-acme","name":"Acme","status":"active"}""").status)

        assertEquals(200, call("PUT", "/users/u-cara-$run", """{"name":"Cara C","email":"cara-$run@acme.example","active":false}""").status)
        assertTrue(userDao.getUserByIdpExternalId("u-cara-$run")!!.deactivated)
        assertFalse(sessionCheck.isValid(session, LoginService.getUserContext(entered.request)!!))
        assertEquals(404, call("POST", "/tickets", """{"user":"u-cara-$run"}""").status)

        assertEquals(204, call("DELETE", "/users/u-cara-$run", null).status)
        assertEquals("Deleted", userDao.getUserByIdpExternalId("u-cara-$run")!!.firstname)
    }

    @Test
    fun `the internal port answers the interface only`() {
        service.enableForTest({ internalPort = 18099 }, null)
        try {
            assertEquals(404, filter("/internal/m-hub/tenant", localPort = 8080), "the interface on the public port")
            assertEquals(404, filter("/next/", localPort = 18099), "another path on the internal port")
            assertEquals(200, filter("/internal/m-hub/tenant", localPort = 18099))
            assertEquals(200, filter("/next/", localPort = 8080))
            // The interface checks the port itself as well (a forward past the filter).
            assertEquals(404, call("PUT", "/tenant", """{"id":"t-acme","name":"Acme","status":"active"}""", localPort = 8080).status)
            assertEquals(200, call("PUT", "/tenant", """{"id":"t-acme","name":"Acme","status":"active"}""", localPort = 18099).status)
        } finally {
            service.enableForTest({ internalPort = 0 }, null)
        }
    }

    @Test
    fun `a deleted user stays deleted`() {
        val dora = """{"name":"Dora D","email":"dora-$run@acme.example","active":true,"roles":["PF_Admin"]}"""
        assertEquals(200, call("PUT", "/users/u-dora-$run", dora).status)
        val id = userDao.getUserByIdpExternalId("u-dora-$run")!!.id
        assertEquals(204, call("DELETE", "/users/u-dora-$run", null).status)
        // A stale or replayed PUT of the connector gives nothing back.
        val again = call("PUT", "/users/u-dora-$run", dora)
        assertEquals(200, again.status)
        assertTrue(again.contentAsString.contains("\"deleted\":true"), again.contentAsString)
        val user = userDao.find(id, checkAccess = false)!!
        assertTrue(user.deleted)
        assertTrue(user.deactivated)
        assertEquals("Deleted", user.firstname)
        userGroupCache.forceReload()
        assertFalse(userGroupCache.isUserMemberOfAdminGroup(id))
        assertEquals(404, call("POST", "/tickets", """{"user":"u-dora-$run"}""").status)
    }

    @Test
    fun `enter checks the origin, the user at the redemption and the target`() {
        assertEquals(200, call("PUT", "/users/u-eve-$run", """{"name":"Eve E","email":"eve-$run@acme.example","active":true}""").status)
        // Without Sec-Fetch-Site: the Origin of the request's host only.
        assertEquals(400, enter(ticket("u-eve-$run", null, null), site = null).response.status, "no headers")
        assertEquals(400, enter(ticket("u-eve-$run", null, null), site = null, origin = "https://evil.example", host = "pf.acme.example").response.status)
        assertEquals(400, enter(ticket("u-eve-$run", null, null), site = null, origin = "null", host = "pf.acme.example").response.status)
        assertEquals(303, enter(ticket("u-eve-$run", null, null), site = null, origin = "https://pf.acme.example", host = "pf.acme.example").response.status)
        // No open redirect by the target of a ticket.
        assertEquals("/", enter(ticket("u-eve-$run", null, "//evil.example/")).response.getHeader("Location"))
        assertEquals("/", enter(ticket("u-eve-$run", null, "/\\\\evil.example")).response.getHeader("Location"))
        // Deactivated between the ticket and its redemption.
        val ticket = ticket("u-eve-$run", null, null)
        assertEquals(200, call("PUT", "/users/u-eve-$run", """{"name":"Eve E","email":"eve-$run@acme.example","active":false}""").status)
        assertEquals(400, enter(ticket).response.status)
    }

    @Test
    fun `the endpoints of the mode direct are off in the mode connector`() {
        val launch = MockHttpServletRequest("POST", "/auth/launch")
        val launchResponse = MockHttpServletResponse()
        launchRest.launch(launch, launchResponse)
        assertEquals(404, launchResponse.status)
        val event = MockHttpServletResponse()
        eventsRest.events(MockHttpServletRequest("POST", "/platform/v1/events"), event)
        assertEquals(404, event.status)
        val tenant = MockHttpServletResponse()
        provisioning.get("t-acme", MockHttpServletRequest("GET", "/api/v1/platform/tenants/t-acme"), tenant)
        assertEquals(404, tenant.status)
    }

    @Test
    fun `the logout of the Hub ends every session of its user, also one not made by a ticket`() {
        assertEquals(200, call("PUT", "/users/u-finn-$run", """{"name":"Finn F","email":"finn-$run@acme.example","active":true}""").status)
        val user = userDao.getUserByIdpExternalId("u-finn-$run")!!
        // A session of another login of the same user (the app, a cookie): without the attributes of a ticket.
        val request = MockHttpServletRequest("GET", "/next/")
        LoginService.internalLogin(request, org.projectforge.framework.persistence.user.api.UserContext(user))
        val session = request.getSession(false)!!
        assertTrue(sessionCheck.isValid(session, LoginService.getUserContext(request)!!))
        assertEquals(204, call("POST", "/sessions/end", """{"user":"u-finn-$run"}""").status)
        assertFalse(sessionCheck.isValid(session, LoginService.getUserContext(request)!!))
    }

    @Test
    fun `a periodic sync of an inactive user writes one logout only`() {
        val gina = """{"name":"Gina G","email":"gina-$run@acme.example","active":%s}"""
        assertEquals(200, call("PUT", "/users/u-gina-$run", gina.format("true")).status)
        repeat(3) { assertEquals(200, call("PUT", "/users/u-gina-$run", gina.format("false")).status) }
        val rows = persistenceService.executeQuery(
            "select count(l) from MHubLogoutDO l where l.userExternalId = :user", java.lang.Long::class.java,
            Pair("user", "u-gina-$run"),
        ).single().toLong()
        assertEquals(1L, rows)
    }

    // Calls

    private fun call(method: String, path: String, body: String?, token: String? = secret, localPort: Int = 80): MockHttpServletResponse {
        val request = MockHttpServletRequest(method, MHubInternalRest.PATH + path)
        request.localPort = localPort
        token?.let { request.addHeader("Authorization", "Bearer $it") }
        body?.let {
            request.contentType = "application/json"
            request.setContent(it.toByteArray())
        }
        val response = MockHttpServletResponse()
        val id = path.split('/').getOrNull(2) ?: ""
        when {
            path == "/tenant" -> internal.putTenant(request, response)
            path.startsWith("/users/") && method == "PUT" -> internal.putUser(id, request, response)
            path.startsWith("/users/") && method == "DELETE" -> internal.deleteUser(id, request, response)
            path.startsWith("/groups/") && method == "PUT" -> internal.putGroup(id, request, response)
            path.startsWith("/groups/") && method == "DELETE" -> internal.deleteGroup(id, request, response)
            path == "/sessions/end" -> internal.endSessions(request, response)
            path == "/tickets" -> internal.ticket(request, response)
        }
        return response
    }

    private fun ticket(user: String, sid: String?, target: String?): String {
        val body = buildString {
            append("""{"user":"$user"""")
            sid?.let { append(""","sid":"$it"""") }
            target?.let { append(""","target":"$it"""") }
            append("}")
        }
        val response = call("POST", "/tickets", body)
        assertEquals(200, response.status, response.contentAsString)
        return Regex("\"ticket\":\"([^\"]+)\"").find(response.contentAsString)!!.groupValues[1]
    }

    private class Entered(val request: MockHttpServletRequest, val response: MockHttpServletResponse)

    private fun enter(ticket: String, site: String? = "same-origin", origin: String? = null, host: String? = null): Entered {
        val request = MockHttpServletRequest("POST", MHubEnterRest.PATH)
        site?.let { request.addHeader("Sec-Fetch-Site", it) }
        origin?.let { request.addHeader("Origin", it) }
        host?.let { request.addHeader("Host", it) }
        request.contentType = "application/x-www-form-urlencoded"
        request.setContent("ticket=${java.net.URLEncoder.encode(ticket, Charsets.UTF_8)}".toByteArray())
        val response = MockHttpServletResponse()
        enterRest.enter(request, response)
        return Entered(request, response)
    }

    private fun filter(path: String, localPort: Int): Int {
        val request = MockHttpServletRequest("GET", path)
        request.servletPath = path
        request.localPort = localPort
        val response = MockHttpServletResponse()
        portFilter.doFilter(request, response, MockFilterChain())
        return response.status
    }
}
