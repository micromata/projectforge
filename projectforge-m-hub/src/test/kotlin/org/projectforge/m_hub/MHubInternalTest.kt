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

import jakarta.servlet.http.Cookie
import org.junit.jupiter.api.AfterEach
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
import org.projectforge.framework.persistence.user.api.UserContext
import org.projectforge.login.LoginService
import org.projectforge.m_hub.contract.TenantStatus
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.mock.web.MockFilterChain
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.mock.web.MockHttpSession
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.time.Duration
import java.time.Instant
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
    private lateinit var tickets: MHubTicketService

    @Autowired
    private lateinit var sessions: MHubSessions

    @Autowired
    private lateinit var cookieFilter: MHubSessionCookieFilter

    @Autowired
    private lateinit var offRoutesFilter: MHubOffRoutesFilter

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
    private lateinit var store: org.projectforge.m_hub.persistence.MHubStore

    @Autowired
    private lateinit var userGroupCache: UserGroupCache

    @Autowired
    private lateinit var tenantOrder: MHubTenantOrder

    @Autowired
    private lateinit var setup: MHubSetupService

    @Autowired
    private lateinit var sendMail: org.projectforge.mail.SendMail

    @Autowired
    private lateinit var domainService: org.projectforge.business.configuration.DomainService

    @Autowired
    private lateinit var mailOutbox: MHubMailOutbox

    @Autowired
    private lateinit var my2FAService: org.projectforge.security.My2FAService

    private val secret = "s-" + UUID.randomUUID() + UUID.randomUUID()

    /** The test database is kept between runs: the ids of the users of this run are its own. */
    private val run = UUID.randomUUID().toString().take(8)

    @BeforeEach
    fun setUpConnector() {
        persistenceService.runInTransaction { context ->
            listOf("MHubLogoutDO", "MHubJtiDO", "MHubTenantDO", "MHubSetupDO", "MHubOutboxDO").forEach { context.executeUpdate("delete from $it") }
        }
        synchronized(tenantOrder) { tenantOrder.last = null } // a singleton: no order of another test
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
        sessions.clearForTest()
        sessionCheck.invalidateCache()
    }

    @Test
    fun `a mail goes to the outbox, to the users of the Hub only`() {
        fun push(id: String, email: String, active: Boolean = true) = assertEquals(200, call("PUT", "/users/$id-$run",
            """{"name":"$id","email":"$email","active":$active}""").status)
        push("u-olga", "olga-$run@acme.example")
        push("u-otto", "otto-$run@acme.example", active = false)
        push("u-paula", "Paula-$run@acme.example")
        push("u-sam1", "shared-$run@acme.example")
        push("u-sam2", "shared-$run@acme.example")
        assertTrue(sendMail.isConfigured, "the outbox takes the mails, no mail server needed")
        val mail = org.projectforge.mail.Mail().also {
            it.setTo(userDao.getUserByIdpExternalId("u-olga-$run")) // addressed as a user
            it.setCC(userDao.getUserByIdpExternalId("u-otto-$run")) // deactivated
            it.addCC("olga-$run@acme.example") // addressed as a user already: one row
            it.addCC(" paula-$run@acme.example ") // the one user of this address, in another case
            it.addCC("shared-$run@acme.example") // two users: neither
            it.addCC("customer-$run@other.example") // not a user of the Hub
            it.setProjectForgeSubject("Vacation\nof Olga")
            it.content = "<p>the body, dropped</p>"
            it.link = domainService.getDomain("next/vacation/edit/42")
        }
        assertTrue(sendMail.send(mail, "BEGIN:VCALENDAR", null, false))
        val entries = resolve(pendingIds())
        assertEquals(setOf("u-olga-$run", "u-paula-$run"), entries.map { it["user"] }.toSet())
        entries.forEach {
            assertEquals("Vacation of Olga", it["subject"])
            assertEquals("/next/vacation/edit/42", it["link"])
        }

        // No recipient of the Hub: nothing written, not sent either.
        val outside = org.projectforge.mail.Mail().also {
            it.setTo("customer-$run@other.example")
            it.subject = "Invoice"
        }
        assertFalse(sendMail.send(outside, null, null, false))
        assertEquals(2, pendingIds().size)

        // Within a transaction: written after its commit, never after a rollback.
        val olga = org.projectforge.mail.Mail().also {
            it.setTo(userDao.getUserByIdpExternalId("u-olga-$run"))
            it.subject = "Within"
        }
        runCatching {
            persistenceService.runInTransaction {
                assertTrue(sendMail.send(olga, null, null, false))
                throw IllegalStateException("rolled back")
            }
        }
        assertEquals(2, pendingIds().size, "none after the rollback")
        persistenceService.runInTransaction {
            assertTrue(sendMail.send(olga, null, null, false))
            assertEquals(2, pendingIds().size, "not before the commit")
        }
        assertEquals(3, pendingIds().size, "after the commit")

        // A user created in the same transaction: read after the commit, so a recipient.
        persistenceService.runInTransaction {
            push("u-nina", "nina-$run@acme.example")
            assertTrue(sendMail.send(org.projectforge.mail.Mail().also {
                it.setTo(userDao.getUserByIdpExternalId("u-nina-$run"))
                it.subject = "New"
            }, null, null, false))
        }
        assertEquals(listOf("u-nina-$run"), resolve(pendingIds()).filter { it["subject"] == "New" }.map { it["user"] })

        // A user of the Hub without an address: a recipient (the platform knows the user); a deleted one isn't.
        assertEquals(200, call("PUT", "/users/u-nomail-$run", """{"name":"No Mail","active":true}""").status)
        val nomail = userDao.getUserByIdpExternalId("u-nomail-$run")!!
        assertNull(nomail.email)
        assertTrue(sendMail.send(org.projectforge.mail.Mail().also {
            it.setTo(nomail)
            it.subject = "Without an address"
        }, null, null, false))
        assertEquals(listOf("u-nomail-$run"), resolve(pendingIds()).filter { it["subject"] == "Without an address" }.map { it["user"] })
        call("DELETE", "/users/u-nomail-$run", null)
        assertFalse(sendMail.send(org.projectforge.mail.Mail().also {
            it.setTo(nomail)
            it.subject = "Deleted"
        }, null, null, false))
        assertTrue(resolve(pendingIds()).none { it["subject"] == "Deleted" })
    }

    @Test
    fun `the outbox only in the mode connector, and no code of a second factor by mail there`() {
        assertEquals(200, call("PUT", "/users/u-mode-$run", """{"name":"Mo","email":"mode-$run@acme.example","active":true}""").status)
        val modeUser = userDao.getUserByIdpExternalId("u-mode-$run")
        assertTrue(mailOutbox.active)
        assertTrue(my2FAService.isMail2FADisabledForUser(), "the outbox delivers no body")
        service.enableForTest({ mode = MHubConfig.Mode.DIRECT }, null)
        assertFalse(mailOutbox.active, "nobody takes the rows over in the mode direct")
        // A user of the Hub mailed outside of the mode connector: nothing written.
        runCatching { // the mail server of the tests, if any
            sendMail.send(org.projectforge.mail.Mail().also {
                it.setTo(modeUser)
                it.subject = "Direct"
            }, null, null, false)
        }
        service.enableForTest({ mode = MHubConfig.Mode.CONNECTOR; enabled = false }, null)
        assertFalse(mailOutbox.active)
        assertFalse(my2FAService.isMail2FADisabledForUser())
        runCatching {
            sendMail.send(org.projectforge.mail.Mail().also {
                it.setTo(modeUser)
                it.subject = "Not in the Hub mode"
            }, null, null, false)
        }
        assertTrue(persistenceService.executeQuery("from MHubOutboxDO o", org.projectforge.m_hub.persistence.MHubOutboxDO::class.java).isEmpty())
    }

    @Test
    fun `the connector takes the ids over and resolves them when the platform fetches`() {
        assertEquals(200, call("PUT", "/users/u-paul-$run", """{"name":"Paul P","email":"paul-$run@acme.example","active":true}""").status)
        val paul = userDao.getUserByIdpExternalId("u-paul-$run")
        repeat(3) { n ->
            assertTrue(sendMail.send(org.projectforge.mail.Mail().also {
                it.setTo(paul)
                it.subject = "Mail $n"
                it.link = "https://elsewhere.example/next/" // another host: no link
            }, null, null, false))
        }
        val ids = pendingIds()
        assertEquals(3, ids.size)
        assertEquals(listOf("Mail 0", "Mail 1", "Mail 2"), resolve(ids).map { it["subject"] }, "in order")
        assertTrue(resolve(ids).none { it.containsKey("link") })
        assertEquals(listOf(ids[0]), pendingIds("?limit=1"))
        for (limit in listOf("0", "501", "x", "1&limit=2")) {
            assertEquals(400, call("GET", "/outbox?limit=$limit", null).status, "limit $limit")
        }
        assertEquals(404, call("GET", "/outbox", null, token = "wrong").status)
        assertEquals(404, call("POST", "/outbox/ack", ackBody(listOf(ids[0])), token = null).status)
        assertEquals(404, call("POST", "/outbox/resolve", """{"ids":["${ids[0]}"]}""", token = null).status)
        assertEquals(ids, pendingIds(), "nothing taken by another")

        // A key of another time (a restore since): not taken.
        assertEquals(204, call("POST", "/outbox/ack", ackBody(listOf(ids[0]), mapOf(ids[0] to "1"))).status)
        assertEquals(ids, pendingIds())
        val body = ackBody(listOf(ids[0], ids[1], "999999999"))
        assertEquals(204, call("POST", "/outbox/ack", body).status)
        assertEquals(listOf(ids[2]), pendingIds())
        assertEquals(204, call("POST", "/outbox/ack", body).status, "again: nothing changes")
        assertEquals(3, resolve(ids).size, "taken over, still resolved when fetched")
        val created = entriesOfRaw(call("GET", "/outbox", null)).associate { it["id"].toString() to it["created"] }
        assertEquals(created[ids[2]], resolveRaw(listOf(ids[2])).single()["created"], "the time of the row, as listed")
        for (bad in listOf("""[1]""", """["0"]""", """["-1"]""", """["1e3"]""", "\"1\"")) {
            assertEquals(400, call("POST", "/outbox/resolve", """{"ids":$bad}""").status, "resolve ids $bad")
        }
        val tooMany = (1..501).joinToString(",") { "\"$it\"" }
        assertEquals(400, call("POST", "/outbox/resolve", """{"ids":[$tooMany]}""").status)
        for (bad in listOf("""{"ids":["1"]}""", """{"rows":[{"id":"1"}]}""", """{"rows":[{"id":"0","created":1}]}""",
            """{"rows":[{"id":"1","created":0}]}""", """{"rows":[{"id":1,"created":1}]}""", """{"rows":["1"]}""",
            """{"rows":[${(1..501).joinToString(",") { """{"id":"$it","created":1}""" }}]}""")) {
            assertEquals(400, call("POST", "/outbox/ack", bad).status, "ack $bad")
        }
        assertEquals(listOf(ids[2]), pendingIds())

        // Entitled when fetched: Paul deactivated since, nothing answered; deleted neither.
        assertEquals(200, call("POST", "/users/u-paul-$run/deactivate", """{}""").status)
        assertTrue(resolve(ids).isEmpty())
        assertEquals(200, call("PUT", "/users/u-paul-$run", """{"name":"Paul P","email":"paul-$run@acme.example","active":true}""").status)
        assertEquals(3, resolve(ids).size)
        call("DELETE", "/users/u-paul-$run", null)
        assertTrue(resolve(ids).isEmpty())
    }

    @Test
    fun `the subject and the link of an entry are the platform's`() {
        assertEquals("Vacation", MHubMailOutbox.subject("[ProjectForge] Vacation"))
        assertEquals("a b", MHubMailOutbox.subject(" a\u2028b\u200b "))
        assertEquals("ProjectForge", MHubMailOutbox.subject("[ProjectForge] "))
        assertEquals("ProjectForge", MHubMailOutbox.subject(null))
        val long = MHubMailOutbox.subject("\uD83D\uDE00".repeat(300))
        assertEquals(MHubMailOutbox.MAX_SUBJECT, long.codePointCount(0, long.length))
        assertTrue(long.endsWith("…"))
        val exact = "x".repeat(MHubMailOutbox.MAX_SUBJECT)
        assertEquals(exact, MHubMailOutbox.subject(exact))
        assertEquals("ab", MHubMailOutbox.subject("a\uD800b\uFFFD"), "broken text dropped")

        val base = "https://acme.pf.example/"
        assertEquals("/next/x?y=1", MHubMailOutbox.path("https://acme.pf.example/next/x?y=1", base))
        assertEquals("/", MHubMailOutbox.path(base, base))
        assertNull(MHubMailOutbox.path("https://acme.pf.example.evil/next/", base))
        assertNull(MHubMailOutbox.path("https://other.example/next/", base))
        assertNull(MHubMailOutbox.path("/next/x", base), "a path alone isn't taken")
        assertNull(MHubMailOutbox.path("https://acme.pf.example/next/../admin", base))
        assertNull(MHubMailOutbox.path("https://acme.pf.example/next/x?r=/../a", base), "nor in the query")
        assertNull(MHubMailOutbox.path("https://acme.pf.example//evil.example/", base))
        assertNull(MHubMailOutbox.path("https://acme.pf.example/next/%2e%2e/", base))
        assertNull(MHubMailOutbox.path("https://acme.pf.example/next/ä", base))
        assertNull(MHubMailOutbox.path("https://acme.pf.example/" + "x".repeat(2048), base))
        assertNull(MHubMailOutbox.path(null, base))
        assertNull(MHubMailOutbox.path("https://acme.pf.example/next/", "https://acme.pf.example"), "a base without /")
    }

    /** The body of an acknowledgement of the rows [ids] as listed (their times), [times] instead where given. */
    private fun ackBody(ids: List<String>, times: Map<String, String> = emptyMap()): String {
        val listed = entriesOfRaw(call("GET", "/outbox?limit=500", null)).associate { it["id"]!! to it["created"]!! }
        return """{"rows":[${ids.joinToString(",") { """{"id":"$it","created":${times[it] ?: listed[it] ?: "1"}}""" }}]}"""
    }

    /** The ids of the rows of the outbox not taken over. */
    private fun pendingIds(query: String = ""): List<String> = entriesOf(call("GET", "/outbox$query", null)).map { it["id"]!! }

    /** The entries answered for [ids] when the platform fetches them. */
    private fun resolve(ids: List<String>): List<Map<String, String>> =
        entriesOf(call("POST", "/outbox/resolve", """{"ids":[${ids.joinToString(",") { "\"$it\"" }}]}"""))

    /** The entries answered for [ids], their values as text (numbers too). */
    private fun resolveRaw(ids: List<String>): List<Map<String, String>> =
        entriesOfRaw(call("POST", "/outbox/resolve", """{"ids":[${ids.joinToString(",") { "\"$it\"" }}]}"""))

    /** The entries of an answer of the outbox, their values as text (a string's value, a number's digits). */
    private fun entriesOfRaw(response: MockHttpServletResponse): List<Map<String, String>> {
        assertEquals(200, response.status)
        val page = org.projectforge.m_hub.contract.StrictJson.parseObject(response.contentAsByteArray, 4)
        return (page.members["entries"] as org.projectforge.m_hub.contract.JsonValue.Arr).elements.map { entry ->
            (entry as org.projectforge.m_hub.contract.JsonValue.Obj).members.mapNotNull { (k, v) ->
                when (v) {
                    is org.projectforge.m_hub.contract.JsonValue.Str -> k to v.value
                    is org.projectforge.m_hub.contract.JsonValue.Num -> k to v.text
                    else -> null
                }
            }.toMap()
        }
    }

    /** The entries of an answer of the outbox, as maps of their strings. */
    private fun entriesOf(response: MockHttpServletResponse): List<Map<String, String>> {
        assertEquals(200, response.status)
        val page = org.projectforge.m_hub.contract.StrictJson.parseObject(response.contentAsByteArray, 4)
        return (page.members["entries"] as org.projectforge.m_hub.contract.JsonValue.Arr).elements.map { entry ->
            (entry as org.projectforge.m_hub.contract.JsonValue.Obj).members
                .mapNotNull { (k, v) -> (v as? org.projectforge.m_hub.contract.JsonValue.Str)?.let { k to it.value } }.toMap()
        }
    }

    @AfterEach
    fun hubModeOff() {
        service.enableForTest({ enabled = false }, null) // the context is shared by the other tests of the module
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
    fun `a ticket in the cookie logs the user in once, cross-site`() {
        assertEquals(200, call("PUT", "/users/u-bob-$run", """{"name":"Bob Other","email":"bob-$run@acme.example","active":true}""").status)
        val ticket = ticket("u-bob-$run", "sid-$run", "/next/calendar")
        // Refused before the ticket is redeemed (it isn't used up): two cookies of it, a query, none.
        assertEquals(400, enter(ticket, ticket).response.status, "two cookies of the ticket")
        assertEquals(400, enter(ticket, query = "x=1").response.status, "a query")
        assertEquals(400, enter().response.status, "no cookie")
        // The ticket in the query is never taken, only the cookie.
        assertEquals(400, enter(query = "ticket=$ticket").response.status, "the ticket in the query")
        // The GET after the launch's 303 is cross-site: no check of the origin.
        val entered = enter(ticket, site = "cross-site")
        assertEquals(303, entered.response.status)
        assertEquals("/next/calendar", entered.response.getHeader("Location"))
        assertEquals(userDao.getUserByIdpExternalId("u-bob-$run")!!.id, LoginService.getUser(entered.request)?.id)
        assertEquals(400, enter(ticket).response.status, "a ticket twice")
        assertEquals(400, enter("forged").response.status)

        // The session of the Hub ends: the session of ProjectForge too, and no new ticket of it.
        val session = entered.request.getSession(false)!! as MockHttpSession
        val copy = copyOf(session)
        val userContext = LoginService.getUserContext(entered.request)!!
        assertTrue(sessionCheck.isValid(session, userContext))
        assertEquals(204, call("POST", "/sessions/end", """{"sid":"sid-$run"}""").status)
        assertTrue(session.isInvalid, "ended at once")
        assertFalse(sessionCheck.isValid(copy, userContext), "and refused by the check besides")
        assertEquals(409, call("POST", "/tickets", """{"user":"u-bob-$run","sid":"sid-$run"}""").status)
    }

    @Test
    fun `every answer of enter deletes the cookie and is neither cached nor referred`() {
        assertEquals(200, call("PUT", "/users/u-finn-$run", """{"name":"Finn F","email":"finn-$run@acme.example","active":true}""").status)
        for ((name, entered) in listOf(
            "a login" to enter(ticket("u-finn-$run", null, null)),
            "a refusal" to enter("forged"),
            "no cookie" to enter(),
        )) {
            val cookie = entered.response.getHeaders("Set-Cookie").single { it.startsWith("${MHubEnterRest.COOKIE}=") }
            assertEquals(
                setOf("${MHubEnterRest.COOKIE}=", "Path=/", "Max-Age=0", "Secure", "HttpOnly", "SameSite=Lax"),
                cookie.split(";").map { it.trim() }.filterNot { it.startsWith("Expires=") }.toSet(), name,
            )
            assertEquals("no-store", entered.response.getHeader("Cache-Control"), name)
            assertEquals("no-referrer", entered.response.getHeader("Referrer-Policy"), name)
        }
    }

    @Test
    fun `enter ends the session the browser has, of whatever user`() {
        assertEquals(200, call("PUT", "/users/u-gil-$run", """{"name":"Gil G","email":"gil-$run@acme.example","active":true}""").status)
        assertEquals(200, call("PUT", "/users/u-hal-$run", """{"name":"Hal H","email":"hal-$run@acme.example","active":true}""").status)
        val first = enter(ticket("u-hal-$run", null, null))
        val old = first.request.getSession(false) as MockHttpSession
        old.setNew(false)
        val entered = enter(ticket("u-gil-$run", null, null), session = old)
        assertEquals(303, entered.response.status)
        assertTrue(old.isInvalid, "the session of the other user ended")
        assertEquals(userDao.getUserByIdpExternalId("u-gil-$run")!!.id, LoginService.getUser(entered.request)?.id)
        assertTrue(entered.request.getSession(false)!!.id != old.id, "a new id")
        // A refusal leaves the session as it is.
        val kept = enter(ticket("u-gil-$run", null, null)).request.getSession(false) as MockHttpSession
        kept.setNew(false)
        assertEquals(400, enter("forged", session = kept).response.status)
        assertFalse(kept.isInvalid)
    }

    @Test
    fun `a ticket expires after its lifetime`() {
        val now = java.time.Instant.now()
        val ticket = tickets.issue("u-x-$run", "sid", null, now = now)
        assertTrue(MHubTicketService.LIFETIME <= java.time.Duration.ofSeconds(60), "at most 60 s (14.8)")
        assertEquals(null, tickets.redeem(ticket, now.plus(MHubTicketService.LIFETIME)))
        val other = tickets.issue("u-x-$run", "sid", "/t", now)
        assertEquals("u-x-$run", tickets.redeem(other, now.plus(MHubTicketService.LIFETIME).minusSeconds(1))?.userExternalId)
    }

    @Test
    fun `a deactivated user and a suspended tenant get no login`() {
        assertEquals(200, call("PUT", "/users/u-cara-$run", """{"name":"Cara C","email":"cara-$run@acme.example","active":true}""").status)
        val entered = enter(ticket("u-cara-$run", "sid-cara", null))
        assertEquals(303, entered.response.status)
        assertEquals("/", entered.response.getHeader("Location"))
        // Copies of the session: the connector ends the session itself at once, the check refuses it besides.
        val session = copyOf(entered.request.getSession(false)!!)
        val userContext = LoginService.getUserContext(entered.request)!!

        assertEquals(200, call("PUT", "/tenant", """{"id":"t-acme","name":"Acme","status":"suspended"}""").status)
        assertFalse(sessionCheck.isValid(session, userContext))
        assertEquals(409, call("POST", "/tickets", """{"user":"u-cara-$run"}""").status)
        assertEquals(200, call("PUT", "/tenant", """{"id":"t-acme","name":"Acme","status":"active"}""").status)

        assertEquals(200, call("PUT", "/users/u-cara-$run", """{"name":"Cara C","email":"cara-$run@acme.example","active":false}""").status)
        assertTrue(userDao.getUserByIdpExternalId("u-cara-$run")!!.deactivated)
        sessionCheck.invalidateCache()
        assertFalse(sessionCheck.isValid(copyOf(session), userContext))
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
    fun `enter checks the user at the redemption and the target`() {
        assertEquals(200, call("PUT", "/users/u-eve-$run", """{"name":"Eve E","email":"eve-$run@acme.example","active":true}""").status)
        // Neither Sec-Fetch-Site nor an Origin needed.
        assertEquals(303, enter(ticket("u-eve-$run", null, null), site = null).response.status)
        // No open redirect by the target of a ticket.
        assertEquals("/", enter(ticket("u-eve-$run", null, "//evil.example/")).response.getHeader("Location"))
        assertEquals("/", enter(ticket("u-eve-$run", null, "/\\\\evil.example")).response.getHeader("Location"))
        // Between the ticket and its redemption: the tenant suspended, the sid or the user logged out, the user
        // deactivated, deleted.
        val suspended = ticket("u-eve-$run", null, null)
        assertEquals(200, call("PUT", "/tenant", """{"id":"t-acme","name":"Acme","status":"suspended"}""").status)
        assertEquals(400, enter(suspended).response.status, "the tenant suspended")
        assertEquals(200, call("PUT", "/tenant", """{"id":"t-acme","name":"Acme","status":"active"}""").status)
        val loggedOut = ticket("u-eve-$run", "sid-eve-$run", null)
        assertEquals(204, call("POST", "/sessions/end", """{"sid":"sid-eve-$run"}""").status)
        assertEquals(400, enter(loggedOut).response.status, "the sid logged out")
        assertEquals(303, enter(ticket("u-eve-$run", "sid-eve2-$run", null)).response.status, "another sid")
        // The user logged out at the Hub (everywhere): its tickets in flight revoked, of every sid; a later one taken.
        val userOut = ticket("u-eve-$run", "sid-eve3-$run", null)
        val userOutNoSid = ticket("u-eve-$run", null, null)
        assertEquals(204, call("POST", "/sessions/end", """{"user":"u-eve-$run"}""").status)
        assertEquals(400, enter(userOut).response.status, "the user logged out")
        assertEquals(400, enter(userOutNoSid).response.status, "the user logged out, a ticket without a sid")
        assertEquals(303, enter(ticket("u-eve-$run", "sid-eve4-$run", null)).response.status, "after the logout")
        // A logout racing the ticket (written after its request, its revocation missed): refused at the redemption all
        // the same, by the time of its request; one before the request not.
        val raced = ticket("u-eve-$run", null, null)
        store.insertLogout(null, "u-eve-$run")
        assertEquals(400, enter(raced).response.status, "a logout after the ticket's request")
        Thread.sleep(5) // Another millisecond: a logout in the same one counts as after (fail closed).
        val later = enter(ticket("u-eve-$run", null, null))
        assertEquals(303, later.response.status, "a logout before the ticket's request")
        // The session counts from the ticket's request: a logout after it (one racing the redemption) ends it.
        val session = later.request.getSession(false)!!
        assertTrue(sessionCheck.isValid(session, LoginService.getUserContext(later.request)!!))
        Thread.sleep(5)
        store.insertLogout(null, "u-eve-$run")
        sessionCheck.invalidateCache()
        assertFalse(sessionCheck.isValid(session, LoginService.getUserContext(later.request)!!))
        // ... as its login time is that of the ticket's request, not of the redemption.
        assertEquals(200, call("PUT", "/users/u-gus-$run", """{"name":"Gus G","email":"gus-$run@acme.example","active":true}""").status)
        val issued = java.time.Instant.now().minusSeconds(5)
        val early = enter(tickets.issue("u-gus-$run", null, null, issued))
        assertEquals(303, early.response.status)
        assertEquals(issued.toEpochMilli(), early.request.getSession(false)!!.getAttribute(MHubSessionCheck.LOGIN_AT))
        val deactivated = ticket("u-eve-$run", null, null)
        assertEquals(200, call("PUT", "/users/u-eve-$run", """{"name":"Eve E","email":"eve-$run@acme.example","active":false}""").status)
        assertEquals(400, enter(deactivated).response.status, "the user deactivated")
        assertEquals(200, call("PUT", "/users/u-eve-$run", """{"name":"Eve E","email":"eve-$run@acme.example","active":true}""").status)
        val deleted = ticket("u-eve-$run", null, null)
        assertEquals(204, call("DELETE", "/users/u-eve-$run", null).status)
        assertEquals(400, enter(deleted).response.status, "the user deleted")
        assertEquals(400, enter(tickets.issue("u-unknown-$run", null, null)).response.status, "the user unknown")
    }

    @Test
    fun `a logout, a deactivation and a deletion revoke the tickets in flight at once, only those of the user or sid`() {
        assertEquals(200, push("u-ivy-$run", true).first)
        assertEquals(200, push("u-jon-$run", true).first)
        val jon = ticket("u-jon-$run", "sid-jon-$run", null)
        val byUser = ticket("u-ivy-$run", "sid-ivy-$run", null)
        assertEquals(204, call("POST", "/sessions/end", """{"user":"u-ivy-$run"}""").status)
        assertNull(tickets.redeem(byUser), "the user logged out")
        Thread.sleep(5) // A ticket in the millisecond of the logout counts as before it.
        val bySid = ticket("u-ivy-$run", "sid-ivy2-$run", null)
        val otherSid = ticket("u-ivy-$run", "sid-ivy3-$run", null)
        assertEquals(204, call("POST", "/sessions/end", """{"sid":"sid-ivy2-$run"}""").status)
        assertNull(tickets.redeem(bySid), "the sid logged out")
        val deactivated = ticket("u-ivy-$run", null, null)
        assertEquals(true to false, push("u-ivy-$run", false).let { (it.first == 200) to it.second })
        assertNull(tickets.redeem(deactivated), "the user deactivated")
        assertEquals(200, push("u-ivy-$run", true).first)
        val deleted = ticket("u-ivy-$run", null, null)
        assertEquals(204, call("DELETE", "/users/u-ivy-$run", null).status)
        assertNull(tickets.redeem(deleted), "the user deleted")
        // Of another sid of the user (until the user's deactivation), of another user: not revoked.
        assertNotNull(tickets.redeem(jon), "another user's ticket")
        val jon2 = ticket("u-jon-$run", "sid-jon2-$run", null)
        assertEquals(204, call("POST", "/sessions/end", """{"sid":"sid-other-$run"}""").status)
        assertNotNull(tickets.redeem(jon2), "a ticket of another sid")
        assertNull(tickets.redeem(otherSid), "revoked by the deactivation of its user")
    }

    @Test
    fun `a ticket counts from the launch, as_of, a logout of the user since then refuses it`() {
        val skew = MHubInternalRest.CLOCK_SKEW
        fun loginAt(e: Entered) = e.request.getSession(false)!!.getAttribute(MHubSessionCheck.LOGIN_AT) as Long
        assertEquals(200, push("u-kim-$run", true).first)
        val launch = Instant.now().minusSeconds(10)
        // A logout between the kit's check of the launch and the ticket's request.
        store.insertLogout(null, "u-kim-$run")
        Thread.sleep(5)
        assertEquals(409, ticketCall("u-kim-$run", null, null, launch).status, "a logout since the launch")
        assertEquals(200, ticketCall("u-kim-$run", null, null, null).status, "without as_of: since its request")
        // Within the skew of the clocks after the logout: refused (fail closed).
        assertEquals(409, ticketCall("u-kim-$run", null, null, Instant.now()).status, "within the clock skew")
        // A launch more than the skew after a logout: taken, the login counting from the launch less the skew.
        assertEquals(200, push("u-max-$run", true).first)
        store.insertLogout(null, "u-max-$run", Instant.now().minusSeconds(60))
        val after = Instant.now().minusSeconds(10)
        val entered = enter(ticket("u-max-$run", null, null, after))
        assertEquals(303, entered.response.status)
        assertEquals(after.minus(skew).toEpochMilli(), loginAt(entered))
        // A launch 40 s old (the kit takes a token until 60 s after its iat): the ticket lives its 30 s from its request.
        val old = Instant.now().minusSeconds(40)
        val late = ticket("u-max-$run", null, null, old)
        assertEquals(old.minus(skew).toEpochMilli(), loginAt(enter(late).also { assertEquals(303, it.response.status) }))
        // At most MAX_LAUNCH_AGE back; an as_of ahead of the clock counts as the request.
        assertEquals(200, push("u-ned-$run", true).first) // no logout
        val before = System.currentTimeMillis()
        val ancient = enter(ticket("u-ned-$run", null, null, Instant.now().minusSeconds(3600)))
        assertEquals(303, ancient.response.status)
        assertTrue(loginAt(ancient) >= before - MHubInternalRest.MAX_LAUNCH_AGE.toMillis())
        val ahead = enter(ticket("u-max-$run", null, null, Instant.now().plusSeconds(3600)))
        assertEquals(303, ahead.response.status)
        assertTrue(loginAt(ahead) <= System.currentTimeMillis())
    }

    @Test
    fun `a push of a user older than the last one taken changes nothing`() {
        val now = Instant.now()
        val lea = "u-lea-$run"
        assertEquals(200 to true, push(lea, true, "\"PF_Finance\"", now.minusSeconds(5)))
        assertEquals(200 to true, push(lea, true, "", now.minusSeconds(1)))
        // A launch token issued before the role was taken away: the role not given back.
        assertEquals(200 to true, push(lea, true, "\"PF_Admin\",\"PF_Finance\"", now.minusSeconds(3)))
        val user = userDao.getUserByIdpExternalId(lea)!!
        userGroupCache.forceReload()
        assertFalse(userGroupCache.isUserMemberOfAdminGroup(user.id))
        assertFalse(userGroupCache.isUserMemberOfFinanceGroup(user.id))
        // Deactivated (an event of the Hub); a launch token of before doesn't activate it again, one of after does.
        assertEquals(200 to false, push(lea, false, asOf = now))
        assertEquals(200 to false, push(lea, true, asOf = now.minusMillis(500)))
        assertEquals(200 to true, push(lea, true, asOf = now.plusMillis(1)))
        // Without as_of: taken, the order left as it is (only times of the Hub are compared).
        assertEquals(200 to false, push(lea, false))
        assertEquals(200 to false, push(lea, true, asOf = now))
        assertEquals(200 to true, push(lea, true, asOf = now.plusMillis(2)))
        // An as_of ahead of the clock counts as the receipt plus the skew: it doesn't refuse the pushes after that.
        assertEquals(200 to false, push(lea, false, asOf = Instant.now().plusSeconds(3600)))
        assertEquals(200 to true, push(lea, true, asOf = Instant.now().plus(MHubInternalRest.CLOCK_SKEW).plusSeconds(1)))
        // Older than the order is kept: nothing changed, of a user unknown refused.
        val old = Instant.now().minus(MHubMirrorService.ORDER_WINDOW).minusSeconds(1)
        assertEquals(200 to true, push(lea, false, asOf = old))
        assertEquals(409, push("u-new-$run", true, asOf = old).first)
        assertNull(userDao.getUserByIdpExternalId("u-new-$run"))
    }

    @Test
    fun `a logout as of the Hub's time ends the sessions and tickets of a login before it only`() {
        val oli = "u-oli-$run"
        assertEquals(200, push(oli, true).first)
        val now = Instant.now()
        val early = enter(ticket(oli, "sid-oli1-$run", null, now.minusSeconds(60)))
        val late = enter(ticket(oli, "sid-oli2-$run", null, now.minusSeconds(10)))
        assertEquals(303, early.response.status)
        assertEquals(303, late.response.status)
        val earlySession = early.request.getSession(false) as MockHttpSession
        val lateSession = late.request.getSession(false) as MockHttpSession
        val earlyTicket = ticket(oli, null, null, now.minusSeconds(60))
        val lateTicket = ticket(oli, null, null, now.minusSeconds(10))
        // Logged out at the Hub 30 s ago, the event received now: the login of 10 s ago was after it.
        val logout = now.minusSeconds(30).toEpochMilli()
        assertEquals(204, call("POST", "/sessions/end", """{"user":"$oli","as_of":$logout}""").status)
        assertTrue(earlySession.isInvalid, "logged in before the logout")
        assertFalse(lateSession.isInvalid, "logged in after the logout")
        assertTrue(sessionCheck.isValid(lateSession, LoginService.getUserContext(late.request)!!))
        assertNull(tickets.redeem(earlyTicket), "issued before the logout")
        assertNotNull(tickets.redeem(lateTicket), "issued after the logout")
        assertEquals(409, ticketCall(oli, null, null, now.minusSeconds(40)).status, "a launch before the logout")
        assertEquals(200, ticketCall(oli, null, null, now.minusSeconds(10)).status, "a launch after the logout")
        // as_of ahead of the clock: the receipt; every login before it ends.
        val ahead = Instant.now().plusSeconds(3600).toEpochMilli()
        assertEquals(204, call("POST", "/sessions/end", """{"user":"$oli","as_of":$ahead}""").status)
        assertTrue(lateSession.isInvalid, "as_of ahead: the receipt")
        Thread.sleep(5) // A ticket in the millisecond of the logout counts as before it.
        assertEquals(200, ticketCall(oli, null, null, Instant.now().plusSeconds(60)).status, "the logout not in the future")
        // A sid logged out: all of it ends, whatever as_of says.
        val bySid = enter(ticket(oli, "sid-oli3-$run", null, Instant.now().plusSeconds(10)))
        assertEquals(303, bySid.response.status)
        val sidSession = bySid.request.getSession(false) as MockHttpSession
        val old = Instant.now().minusSeconds(3600).toEpochMilli()
        assertEquals(204, call("POST", "/sessions/end", """{"sid":"sid-oli3-$run","as_of":$old}""").status)
        assertTrue(sidSession.isInvalid, "the sid logged out")
        // At most MAX_LOGOUT_AGE back: a logout as of a day ago counts as of an hour ago.
        val oto = "u-oto-$run"
        val dayAgo = Instant.now().minus(Duration.ofDays(1)).toEpochMilli()
        assertEquals(204, call("POST", "/sessions/end", """{"user":"$oto","as_of":$dayAgo}""").status)
        val bound = Instant.now().minus(MHubInternalRest.MAX_LOGOUT_AGE)
        assertTrue(store.isLoggedOut(null, oto, bound.minusSeconds(5)))
        assertFalse(store.isLoggedOut(null, oto, bound.plusSeconds(5)))
    }

    @Test
    fun `a deactivation of an event ends the sessions at once, ordered with the pushes by its as_of`() {
        val pia = "u-pia-$run"
        val now = Instant.now()
        fun deactivate(asOf: Instant?): Pair<Int, Boolean?> {
            val response = call("POST", "/users/$pia/deactivate", asOf?.let { """{"as_of":${it.toEpochMilli()}}""" } ?: "{}")
            return response.status to Regex("\"active\":(true|false)").find(response.contentAsString)?.groupValues?.get(1)?.toBoolean()
        }
        assertEquals(404, call("POST", "/users/u-pia0-$run/deactivate", "{}").status, "a user unknown")
        val knownOnly = """{"name":"N","email":"$pia@acme.example","active":true,"known_only":true}"""
        assertEquals(404, call("PUT", "/users/$pia", knownOnly).status, "known_only: none made")
        assertNull(userDao.getUserByIdpExternalId(pia))
        assertEquals(200 to true, push(pia, true, asOf = now.minusSeconds(5)))
        val session = enter(ticket(pia, null, null)).request.getSession(false) as MockHttpSession
        val inFlight = ticket(pia, null, null)
        // Older than the last push: the user was active again since; what logged in before the deactivation ends.
        val before = enter(ticket(pia, null, null, now.minusSeconds(60))).request.getSession(false) as MockHttpSession
        val ticketBefore = ticket(pia, null, null, now.minusSeconds(60))
        assertEquals(200 to true, deactivate(now.minusSeconds(10)))
        assertFalse(session.isInvalid, "logged in after the deactivation")
        assertTrue(before.isInvalid, "logged in before the deactivation")
        assertNull(tickets.redeem(ticketBefore), "issued before the deactivation")
        assertEquals(200 to false, deactivate(now))
        assertTrue(session.isInvalid, "its sessions ended")
        assertNull(tickets.redeem(inFlight), "its tickets revoked")
        assertTrue(store.isLoggedOut(null, pia, now.minusSeconds(1)))
        // A launch token of before doesn't activate it again, one of after does.
        assertEquals(200 to false, push(pia, true, asOf = now.minusSeconds(1)))
        assertEquals(200 to true, push(pia, true, asOf = now.plusMillis(1)))
        // Without as_of: taken.
        assertEquals(200 to false, deactivate(null))
        assertEquals(200, call("PUT", "/users/$pia", knownOnly).status, "known_only: a user known pushed")
        // An as_of ahead of the clock counts as the receipt plus the skew: a push after that is taken.
        assertEquals(200 to false, deactivate(Instant.now().plusSeconds(3600)))
        assertEquals(200 to false, push(pia, true, asOf = Instant.now()), "within the skew after the receipt")
        assertEquals(200 to true, push(pia, true, asOf = Instant.now().plus(MHubInternalRest.CLOCK_SKEW).plusSeconds(1)))
    }

    @Test
    fun `a group deleted answers its members of the Hub, a group renamed known_only is never made`() {
        val group = "g-del-$run"
        fun member(id: String) = call(
            "PUT", "/users/$id",
            """{"name":"N","email":"$id@acme.example","active":true,"groups":[{"id":"$group","name":"Del $run"}]}""",
        ).status
        assertEquals(200, member("u-quin-$run"))
        assertEquals(200, member("u-rae-$run"))
        assertEquals(404, call("PUT", "/groups/g-none-$run", """{"name":"None","known_only":true}""").status)
        assertNull(store.findGroupByExternalId("g-none-$run"), "none made")
        assertEquals(200, call("PUT", "/groups/$group", """{"name":"Del2 $run","known_only":true}""").status)
        val deleted = call("DELETE", "/groups/$group", null)
        assertEquals(200, deleted.status)
        val users = Regex("\"users\":\\[([^\\]]*)\\]").find(deleted.contentAsString)!!.groupValues[1]
            .split(',').map { it.trim('"') }.toSet()
        assertEquals(setOf("u-quin-$run", "u-rae-$run"), users)
        // A repeat (the answer lost): its members again.
        val again = call("DELETE", "/groups/$group", null)
        assertEquals(200, again.status)
        assertTrue(again.contentAsString.contains("u-quin-$run") && again.contentAsString.contains("u-rae-$run"), again.contentAsString)
        // Deleted stays deleted: neither renamed nor given members by a push naming it.
        assertEquals(404, call("PUT", "/groups/$group", """{"name":"Back $run"}""").status)
        assertEquals(200, member("u-quin-$run"))
        val quin = userDao.getUserByIdpExternalId("u-quin-$run")!!
        val deletedId = store.findGroupByExternalId(group)!!.groupId
        val assigned = persistenceService.executeQuery(
            "select u.id from GroupDO g join g.assignedUsers u where g.id = :g", Long::class.javaObjectType, Pair("g", deletedId),
        )
        assertFalse(quin.id in assigned, "assigned to a deleted group")
        val name = persistenceService.executeQuery(
            "select g.name from GroupDO g where g.id = :g", String::class.java, Pair("g", deletedId),
        ).single()
        assertEquals("Del2 $run", name, "a deleted group renamed by a push")
        // A group deleted before ProjectForge mirrored it: kept as deleted, a launch token naming it never makes it.
        val early = "g-early-$run"
        val none = call("DELETE", "/groups/$early", null)
        assertEquals(200, none.status)
        assertTrue(none.contentAsString.contains("\"users\":[]"), none.contentAsString)
        assertEquals(200, call(
            "PUT", "/users/u-quin-$run",
            """{"name":"N","email":"u-quin-$run@acme.example","active":true,"groups":[{"id":"$early","name":"Early"}]}""",
        ).status)
        val earlyId = store.findGroupByExternalId(early)!!.groupId
        assertTrue(persistenceService.executeQuery(
            "select u.id from GroupDO g join g.assignedUsers u where g.id = :g", Long::class.javaObjectType, Pair("g", earlyId),
        ).isEmpty(), "a member of a group deleted before it was mirrored")
    }

    @Test
    fun `a deletion or deactivation of a user unknown yet refuses the ticket of a launch racing it`() {
        for (how in listOf("DELETE", "deactivate")) {
            val vic = "u-vic-$how-$run"
            val launch = Instant.now().minusSeconds(10) // the launch token, checked by the kit before the event
            val status = if (how == "DELETE") call("DELETE", "/users/$vic", null).status
            else call("POST", "/users/$vic/deactivate", "{}").status
            assertEquals(404, status)
            assertNull(userDao.getUserByIdpExternalId(vic), "none made")
            // The handover's push of the launch, just after: not made, no ticket.
            assertEquals(409, push(vic, true, asOf = launch).first, "$how: the account of the launch")
            assertNull(userDao.getUserByIdpExternalId(vic), "$how: none made, so no ticket")
        }
        // A deactivation as of a minute ago (active again since): a launch after it is made and gets its ticket.
        val wes = "u-wes-$run"
        val ago = Instant.now().minusSeconds(60).toEpochMilli()
        assertEquals(404, call("POST", "/users/$wes/deactivate", """{"as_of":$ago}""").status)
        val launch = Instant.now().minusSeconds(10)
        assertEquals(200 to true, push(wes, true, asOf = launch))
        assertEquals(200, ticketCall(wes, null, null, launch).status)
    }

    @Test
    fun `a push of a user unknown with known_only orders the pushes after it`() {
        val xia = "u-xia-$run"
        val now = Instant.now()
        val known = """{"name":"N","email":"$xia@acme.example","active":true,"roles":[],"known_only":true,"as_of":${now.toEpochMilli()}}"""
        assertEquals(404, call("PUT", "/users/$xia", known).status)
        // A launch token issued before that state (its role taken away since): refused, none made.
        assertEquals(409, push(xia, true, "\"PF_Admin\"", now.minusSeconds(5)).first)
        assertNull(userDao.getUserByIdpExternalId(xia))
        assertEquals(200 to true, push(xia, true, asOf = now.plusMillis(1)), "a launch after it")
    }

    @Test
    fun `a deletion told again writes no logout row again`() {
        val una = "u-una-$run"
        assertEquals(200, push(una, true).first)
        fun rows() = persistenceService.executeQuery(
            "select count(l) from MHubLogoutDO l where l.userExternalId = :u", Long::class.javaObjectType, Pair("u", una),
        ).single()
        assertEquals(204, call("DELETE", "/users/$una", null).status)
        assertEquals(1L, rows())
        assertEquals(204, call("DELETE", "/users/$una", null).status)
        assertEquals(1L, rows(), "a repeat")
        // A deactivation of a user unknown told again (an event retried): one row; a newer one another row.
        val yan = "u-yan-$run"
        fun unknownRows() = persistenceService.executeQuery(
            "select count(l) from MHubLogoutDO l where l.userExternalId = :u", Long::class.javaObjectType, Pair("u", yan),
        ).single()
        val at = Instant.now().minusSeconds(30).toEpochMilli()
        repeat(3) { assertEquals(404, call("POST", "/users/$yan/deactivate", """{"as_of":$at}""").status) }
        assertEquals(1L, unknownRows())
        assertEquals(404, call("POST", "/users/$yan/deactivate", """{"as_of":${at + 10_000}}""").status)
        assertEquals(2L, unknownRows(), "a newer deactivation")
        assertEquals(404, call("POST", "/users/$yan/deactivate", """{"as_of":${at + 5_000}}""").status)
        assertEquals(2L, unknownRows(), "an older one after it")
        // The connector's sweeps (known_only): no row.
        assertEquals(404, call("POST", "/users/$yan/deactivate", """{"as_of":${at + 20_000},"known_only":true}""").status)
        assertEquals(2L, unknownRows(), "a sweep")
        // A deletion of a user unknown with a logout of before (another one, then active again): a row of its own, so a
        // first launch racing the deletion is not made.
        val zoe = "u-zoe-$run"
        val before = Instant.now().minusSeconds(60).toEpochMilli()
        assertEquals(204, call("POST", "/sessions/end", """{"user":"$zoe","as_of":$before}""").status)
        assertEquals(404, call("DELETE", "/users/$zoe", null).status)
        assertEquals(409, push(zoe, true, asOf = Instant.now().minusSeconds(10)).first, "the launch racing the deletion")
        assertNull(userDao.getUserByIdpExternalId(zoe))
        // The connector's sweeps of a user deleted (known_only): 404, no row.
        val ada = "u-ada-$run"
        val rowsOf = {
            persistenceService.executeQuery(
                "select count(l) from MHubLogoutDO l where l.userExternalId = :u", Long::class.javaObjectType, Pair("u", ada),
            ).single()
        }
        repeat(2) { assertEquals(404, call("DELETE", "/users/$ada?known_only=true", null).status) }
        assertEquals(0L, rowsOf(), "a sweep: no row")
        assertEquals(404, call("DELETE", "/users/$ada", null).status)
        assertEquals(1L, rowsOf(), "the event's deletion: a row")
    }

    @Test
    fun `a session of a token login counts from its creation less the skew`() {
        val user = userDao.getUserByIdpExternalId("u-sal-$run")
            ?: run { assertEquals(200, push("u-sal-$run", true).first); userDao.getUserByIdpExternalId("u-sal-$run")!! }
        val request = MockHttpServletRequest("GET", "/next/")
        LoginService.internalLogin(request, org.projectforge.framework.persistence.user.api.UserContext(user))
        val session = request.getSession(false) as MockHttpSession
        sessions.register(session)
        // ProjectForge's clock ahead within the skew: a logout of the Hub's clock a moment before the creation ends it.
        val logout = session.creationTime - MHubInternalRest.CLOCK_SKEW.toMillis() / 2
        assertEquals(204, call("POST", "/sessions/end", """{"user":"u-sal-$run","as_of":$logout}""").status)
        assertTrue(session.isInvalid)
    }

    @Test
    fun `a push of the tenant older than the last one taken changes nothing`() {
        val now = Instant.now().toEpochMilli()
        fun tenant(status: String, asOf: Long?) = call(
            "PUT", "/tenant",
            """{"id":"t-acme","name":"Acme","status":"$status"""" + (asOf?.let { ""","as_of":$it""" } ?: "") + "}",
        ).contentAsString
        assertTrue(tenant("suspended", now).contains("\"suspended\""))
        // The push of a launch read before the suspension, delivered after it.
        assertTrue(tenant("active", now - 1).contains("\"suspended\""), "an older push")
        assertEquals(TenantStatus.SUSPENDED, store.currentTenant()!!.status)
        assertTrue(tenant("active", now).contains("\"active\""), "a push of the same time")
        assertTrue(tenant("suspended", now + 1).contains("\"suspended\""))
        assertTrue(tenant("active", null).contains("\"active\""), "without as_of: taken")
        assertTrue(tenant("suspended", now).contains("\"active\""), "the order kept")
        assertTrue(tenant("active", now + 2).contains("\"active\""))
    }

    @Test
    fun `enter redeems by GET only, and deletes the cookie at every method`() {
        assertEquals(200, call("PUT", "/users/u-ivy-$run", """{"name":"Ivy I","email":"ivy-$run@acme.example","active":true}""").status)
        val ticket = ticket("u-ivy-$run", null, null)
        for (method in listOf("HEAD", "POST")) {
            val entered = enter(ticket, method = method)
            assertEquals(405, entered.response.status, method)
            assertTrue(entered.response.getHeaders("Set-Cookie").any { it.startsWith("${MHubEnterRest.COOKIE}=;") }, method)
            assertEquals(null, LoginService.getUser(entered.request), method)
        }
        assertEquals(303, enter(ticket).response.status, "not used up by them")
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

    // The sessions (contract 6.3, 14.8)

    @Test
    fun `the session cookie of the mode connector is __Host-pf_session, secure, of the path slash`() {
        val cookie = org.springframework.boot.web.server.Cookie()
        assertEquals(2, MHubService.sessionCookieErrors(cookie).size, "the default JSESSIONID, not secure")
        cookie.name = MHubService.SESSION_COOKIE
        cookie.secure = true
        assertEquals(emptyList<String>(), MHubService.sessionCookieErrors(cookie))
        cookie.path = "/"
        assertEquals(emptyList<String>(), MHubService.sessionCookieErrors(cookie))
        cookie.path = "/next"
        assertEquals(1, MHubService.sessionCookieErrors(cookie).size, "another path")
        cookie.path = null
        cookie.domain = "acme.example"
        assertEquals(1, MHubService.sessionCookieErrors(cookie).size, "a domain")
    }

    @Test
    fun `a session ends after 10 hours and, without the connector's confirmation, after 15 minutes`() {
        val minute = 60_000L
        assertEquals(200, call("PUT", "/users/u-jo-$run", """{"name":"Jo J","email":"jo-$run@acme.example","active":true}""").status)
        fun login(): Triple<MockHttpSession, UserContext, Long> {
            val entered = enter(ticket("u-jo-$run", null, null))
            val session = entered.request.getSession(false) as MockHttpSession
            return Triple(session, LoginService.getUserContext(entered.request)!!, session.getAttribute(MHubSessionCheck.LOGIN_AT) as Long)
        }
        fun MockHttpSession.validAt(at: Long, user: UserContext): Boolean {
            sessions.clock = { at }
            sessionCheck.invalidateCache()
            return sessionCheck.isValid(this, user)
        }
        val (session, user, login) = login()
        assertTrue(session.validAt(login + 14 * minute, user), "the login counts as a confirmation")
        assertFalse(session.validAt(login + 15 * minute, user), "not confirmed for 15 minutes: fail closed")
        sessions.confirm(listOf("u-jo-$run"), login + 10 * minute)
        assertTrue(session.validAt(login + 24 * minute, user))
        assertFalse(session.validAt(login + 25 * minute, user))
        // A confirmation after the grace doesn't bring it back: the session ends.
        sessions.confirm(listOf("u-jo-$run"), login + 26 * minute)
        assertTrue(session.isInvalid, "a late confirmation ends it")

        // Another user's confirmation confirms nothing.
        val (other, otherUser, otherLogin) = login()
        sessions.confirm(listOf("u-other-$run"), otherLogin + 10 * minute)
        assertFalse(other.validAt(otherLogin + 16 * minute, otherUser))

        // Confirmed all along, a session still ends after 10 hours.
        val (long, longUser, longLogin) = login()
        long.setAttribute(MHubSessions.CONFIRMED_AT, longLogin + 599 * minute)
        assertTrue(long.validAt(longLogin + 599 * minute, longUser))
        assertFalse(long.validAt(longLogin + 600 * minute, longUser), "the absolute timeout")

        // The sweep ends the sessions that are over without a request.
        val (idle, _, idleLogin) = login()
        val (fresh, _, _) = login()
        fresh.setAttribute(MHubSessions.CONFIRMED_AT, idleLogin + 15 * minute)
        // A session without a user of the Hub (the external access of the data transfer): the timeouts only.
        val anonymous = MockHttpSession().also { sessions.register(it) }
        sessions.clock = { idleLogin + 16 * minute }
        sessions.sweep()
        assertTrue(idle.isInvalid, "not confirmed: ended by the sweep")
        assertFalse(fresh.isInvalid, "confirmed: kept")
        assertFalse(anonymous.isInvalid, "no user of the Hub: no confirmation needed")
        sessions.clock = { anonymous.creationTime + 600 * minute }
        sessions.sweep()
        assertTrue(anonymous.isInvalid, "the absolute timeout")

        // The mode direct has no connector to confirm, and nothing to sweep.
        val (direct, directUser, directLogin) = login()
        service.enableForTest({ mode = MHubConfig.Mode.DIRECT }, null)
        try {
            assertTrue(direct.validAt(directLogin + 60 * minute, directUser))
            sessions.sweep()
            assertFalse(direct.isInvalid)
            assertFalse(direct.validAt(directLogin + 600 * minute, directUser), "the absolute timeout in both modes")
        } finally {
            service.enableForTest({ mode = MHubConfig.Mode.CONNECTOR }, null)
        }
    }

    @Test
    fun `in the mode connector only users of the Hub have a session`() {
        val local = UserContext(userDao.getInternalByName(AbstractTestBase.TEST_USER)!!)
        assertFalse(sessionCheck.isValid(MockHttpSession(), local), "a local user in the mode connector")
        service.enableForTest({ mode = MHubConfig.Mode.DIRECT }, null)
        try {
            assertTrue(sessionCheck.isValid(MockHttpSession(), local), "a local user in the mode direct (the proof of concept)")
        } finally {
            service.enableForTest({ mode = MHubConfig.Mode.CONNECTOR }, null)
        }
    }

    @Test
    fun `a new id of a session keeps it in the registry`() {
        assertEquals(200, call("PUT", "/users/u-quinn-$run", """{"name":"Quinn Q","email":"quinn-$run@acme.example","active":true}""").status)
        val entered = enter(ticket("u-quinn-$run", null, null))
        val session = entered.request.getSession(false) as MockHttpSession
        val oldId = session.id
        val newId = entered.request.changeSessionId()
        sessions.sessionIdChanged(jakarta.servlet.http.HttpSessionEvent(session), oldId)
        assertEquals(null, sessions.get(oldId))
        assertTrue(sessions.get(newId) === session)
        sessions.endSession(newId)
        assertTrue(session.isInvalid)
        assertEquals(emptyList<String>(), openUsers())
    }

    @Test
    fun `the connector lists and confirms the users with an open session`() {
        assertEquals(200, call("PUT", "/users/u-kim-$run", """{"name":"Kim K","email":"kim-$run@acme.example","active":true}""").status)
        assertEquals(emptyList<String>(), openUsers())
        val entered = enter(ticket("u-kim-$run", null, null))
        assertEquals(listOf("u-kim-$run"), openUsers())
        assertEquals(204, call("POST", "/sessions/confirm", """{"users":["u-kim-$run"]}""").status)
        val kim = entered.request.getSession(false)!!
        assertTrue(kim.getAttribute(MHubSessions.CONFIRMED_AT) != null)
        // The sessions of the Hub of each user (a logout the connector lost, sent again).
        val sid = enter(ticket("u-kim-$run", "sid-kim-$run", null)).request.getSession(false)!!
        assertTrue(call("GET", "/sessions", null).contentAsString.contains(""""sids":{"u-kim-$run":["sid-kim-$run"]}"""),
            call("GET", "/sessions", null).contentAsString)
        sessions.sessionDestroyed(jakarta.servlet.http.HttpSessionEvent(sid))
        sid.invalidate()
        // At most MAX_SIDS of a user (the answer bounded).
        val many = (0..MHubSessions.MAX_SIDS).map { i ->
            MockHttpSession().also {
                it.setAttribute(MHubSessionCheck.USER, "u-many-$run")
                it.setAttribute(MHubSessionCheck.SID, "sid-$i")
                sessions.register(it)
            }
        }
        assertEquals(MHubSessions.MAX_SIDS, sessions.openSids()["u-many-$run"]!!.size)
        many.forEach { sessions.sessionDestroyed(jakarta.servlet.http.HttpSessionEvent(it)) }
        // as_of: the confirmation counts from the connector's read, never later than its receipt, a later one kept.
        val now = System.currentTimeMillis()
        assertEquals(204, call("POST", "/sessions/confirm", """{"users":["u-kim-$run"],"as_of":${now + 3_600_000}}""").status)
        val capped = kim.getAttribute(MHubSessions.CONFIRMED_AT) as Long
        assertTrue(capped <= System.currentTimeMillis(), "an as_of ahead counts as the receipt")
        assertEquals(204, call("POST", "/sessions/confirm", """{"users":["u-kim-$run"],"as_of":${now - 120_000}}""").status)
        assertEquals(capped, kim.getAttribute(MHubSessions.CONFIRMED_AT), "an older confirmation delivered late: the later kept")
        kim.setAttribute(MHubSessions.CONFIRMED_AT, now - 600_000)
        assertEquals(204, call("POST", "/sessions/confirm", """{"users":["u-kim-$run"],"as_of":${now - 120_000}}""").status)
        assertEquals(now - 120_000, kim.getAttribute(MHubSessions.CONFIRMED_AT), "as of the read, not of the receipt")
        assertEquals(400, call("POST", "/sessions/confirm", """{"users":["u-kim-$run"],"as_of":"soon"}""").status)
        assertEquals(400, call("POST", "/sessions/confirm", """{"users":["bad id"]}""").status)
        assertEquals(400, call("POST", "/sessions/confirm", """{}""").status)
        assertEquals(404, call("GET", "/sessions", null, token = "wrong").status)
        assertEquals(404, call("POST", "/sessions/confirm", """{"users":["u-kim-$run"]}""", token = "wrong").status)
        // A session that ends (its timeout) isn't listed any more.
        val session = kim
        sessions.sessionDestroyed(jakarta.servlet.http.HttpSessionEvent(session))
        session.invalidate()
        assertEquals(emptyList<String>(), openUsers())
    }

    @Test
    fun `the connector ends sessions at once`() {
        for (u in listOf("lea", "max", "ned")) {
            assertEquals(200, call("PUT", "/users/u-$u-$run", """{"name":"$u X","email":"$u-$run@acme.example","active":true}""").status)
        }
        val lea = enter(ticket("u-lea-$run", "sid-lea-$run", null)).request.getSession(false) as MockHttpSession
        val max = enter(ticket("u-max-$run", null, null)).request.getSession(false) as MockHttpSession
        val ned = enter(ticket("u-ned-$run", null, null)).request.getSession(false) as MockHttpSession
        assertEquals(204, call("POST", "/sessions/end", """{"sid":"sid-lea-$run"}""").status)
        assertTrue(lea.isInvalid, "by the sid")
        assertFalse(max.isInvalid)
        assertEquals(200, call("PUT", "/users/u-max-$run", """{"name":"max X","email":"max-$run@acme.example","active":false}""").status)
        assertTrue(max.isInvalid, "deactivated")
        assertFalse(ned.isInvalid)
        assertEquals(200, call("PUT", "/tenant", """{"id":"t-acme","name":"Acme","status":"suspended"}""").status)
        assertTrue(ned.isInvalid, "the tenant suspended")
        assertEquals(emptyList<String>(), openUsers())
    }

    @Test
    fun `a session's idle timeout is at most 30 minutes`() {
        val long = MockHttpSession().also { it.maxInactiveInterval = 14400 }
        sessions.sessionCreated(jakarta.servlet.http.HttpSessionEvent(long))
        assertEquals(1800, long.maxInactiveInterval)
        val short = MockHttpSession().also { it.maxInactiveInterval = 600 }
        sessions.sessionCreated(jakarta.servlet.http.HttpSessionEvent(short))
        assertEquals(600, short.maxInactiveInterval)
        val unlimited = MockHttpSession().also { it.maxInactiveInterval = 0 }
        sessions.sessionCreated(jakarta.servlet.http.HttpSessionEvent(unlimited))
        assertEquals(1800, unlimited.maxInactiveInterval)
        assertTrue(sessions.get(long.id) === long, "registered")
        // The mode direct keeps neither the registry nor the cap.
        service.enableForTest({ mode = MHubConfig.Mode.DIRECT }, null)
        try {
            val direct = MockHttpSession().also { it.maxInactiveInterval = 14400 }
            sessions.sessionCreated(jakarta.servlet.http.HttpSessionEvent(direct))
            assertEquals(14400, direct.maxInactiveInterval)
            assertEquals(null, sessions.get(direct.id))
        } finally {
            service.enableForTest({ mode = MHubConfig.Mode.CONNECTOR }, null)
        }
    }

    @Test
    fun `two session cookies are refused, but the login ends the sessions of all of them`() {
        val name = service.sessionCookieName
        fun filtered(path: String, vararg values: String): Int {
            val request = MockHttpServletRequest("GET", path)
            request.setCookies(*values.map { Cookie(name, it) }.toTypedArray())
            val response = MockHttpServletResponse()
            cookieFilter.doFilter(request, response, MockFilterChain())
            return response.status
        }
        assertEquals(400, filtered("/next/", "a", "b"))
        assertEquals(200, filtered("/next/", "a"))
        assertEquals(200, filtered(MHubEnterRest.PATH, "a", "b"))
        // The handover's raw path only: another spelling of it gets no exemption (fails closed).
        assertEquals(400, filtered(MHubEnterRest.PATH + ";x", "a", "b"))
        assertEquals(400, filtered("/auth/m-hub/%65nter", "a", "b"))
        service.enableForTest({ enabled = false }, null)
        try {
            assertEquals(200, filtered("/next/", "a", "b"), "the Hub mode off")
        } finally {
            service.enableForTest({ enabled = true }, null)
        }
        assertEquals(200, call("PUT", "/users/u-ola-$run", """{"name":"Ola O","email":"ola-$run@acme.example","active":true}""").status)
        assertEquals(200, call("PUT", "/users/u-pat-$run", """{"name":"Pat P","email":"pat-$run@acme.example","active":true}""").status)
        val first = enter(ticket("u-pat-$run", null, null)).request.getSession(false) as MockHttpSession
        val second = enter(ticket("u-pat-$run", null, null)).request.getSession(false) as MockHttpSession
        val request = MockHttpServletRequest("GET", MHubEnterRest.PATH)
        request.setCookies(Cookie(MHubEnterRest.COOKIE, ticket("u-ola-$run", null, null)), Cookie(name, first.id), Cookie(name, second.id))
        val response = MockHttpServletResponse()
        enterRest.enter(request, response)
        assertEquals(303, response.status)
        assertTrue(first.isInvalid && second.isInvalid, "both sessions ended")
    }

    /** A copy of the attributes of the Hub of [session], in a session of another id. */
    private fun copyOf(session: jakarta.servlet.http.HttpSession): MockHttpSession = MockHttpSession().also { copy ->
        listOf(MHubSessionCheck.USER, MHubSessionCheck.SID, MHubSessionCheck.LOGIN_AT)
            .forEach { copy.setAttribute(it, session.getAttribute(it)) }
    }

    @Test
    fun `the routes off in the Hub mode answer 404, the others pass`() {
        fun filtered(method: String, path: String): Int {
            val request = MockHttpServletRequest(method, path)
            request.servletPath = path
            val response = MockHttpServletResponse()
            offRoutesFilter.doFilter(request, response, MockFilterChain())
            return response.status
        }
        assertEquals(404, filtered("POST", "/rsPublic/nextLogin"))
        assertEquals(404, filtered("POST", "/rsPublic/setup"))
        assertEquals(404, filtered("GET", "/rsPublic/nextPasswordReset/status"))
        assertEquals(200, filtered("GET", "/rsPublic/nextLogin/status"))
        assertEquals(200, filtered("GET", "/rsPublic/heartbeat"))
        service.enableForTest({ enabled = false }, null)
        try {
            assertEquals(200, filtered("POST", "/rsPublic/nextLogin"), "the Hub mode off")
        } finally {
            service.enableForTest({ enabled = true }, null)
        }
    }

    private fun openUsers(): List<String> {
        val response = call("GET", "/sessions", null)
        assertEquals(200, response.status)
        return Regex("\"users\":\\[([^\\]]*)\\]").find(response.contentAsString)!!.groupValues[1]
            .split(',').map { it.trim('"') }.filter { it.isNotEmpty() }
    }

    @Test
    fun `the connector sets up an empty database, and nothing else is taken before`() {
        val runner = setup.runner
        val empty = setup.empty
        setup.clearForTest()
        try {
            val body = """{"target":"test_data","time_zone":"Europe/Berlin","domain":"acme.hub.example"}"""
            // The test database has entries, set up by nobody: never set up again.
            assertTrue(call("GET", "/setup", null).contentAsString.contains("\"state\":\"unknown\""))
            assertEquals("not_empty", errorOf(call("POST", "/setup", body)))
            // Only the connector.
            assertEquals(404, call("GET", "/setup", null, token = null).status)
            assertEquals(404, call("POST", "/setup", body, token = "wrong").status)

            // An empty database: the setup is due, nothing else is taken (refused after the check of the secret).
            val dbEmpty = java.util.concurrent.atomic.AtomicBoolean(true) // set by the setup's thread
            setup.empty = { dbEmpty.get() }
            setup.clearForTest() // the database known with entries before
            assertTrue(call("GET", "/setup", null).contentAsString.contains("\"state\":\"required\""))
            assertEquals("setup_required", errorOf(call("PUT", "/users/u-early-$run", """{"name":"Early","active":true}""")))
            assertEquals("setup_required", errorOf(call("PUT", "/tenant", """{"id":"t-acme","name":"Acme","status":"active"}""")))
            assertEquals("setup_required", errorOf(call("GET", "/sessions", null)))
            assertEquals(404, call("PUT", "/users/u-early-$run", """{"name":"Early","active":true}""", token = null).status)
            assertEquals(null, userDao.getUserByIdpExternalId("u-early-$run"))
            // Malformed: refused.
            assertEquals(400, call("POST", "/setup", body.replace("test_data", "TEST_DATA")).status, "a target")
            assertEquals(400, call("POST", "/setup", body.replace("Europe/Berlin", "Mars/Olympus")).status, "a time zone")
            assertEquals(400, call("POST", "/setup", body.replace("acme.hub.example", "acme hub")).status, "a domain")
            assertEquals(400, call("POST", "/setup", """{"target":"empty","domain":"acme.hub.example"}""").status, "no time zone")
            listOf("EST", "PST", "SystemV/AST4", "GMT", "europe/berlin", "Europe/Atlantis").forEach {
                assertEquals(400, call("POST", "/setup", body.replace("Europe/Berlin", it)).status, it)
            }
            listOf("Europe/Berlin", "Etc/UTC", "America/Argentina/Buenos_Aires", "Etc/GMT+1").forEach {
                assertTrue(MHubInternalRest.ianaZone(it), it)
            }

            // Started: runs in the background, once.
            val release = java.util.concurrent.CountDownLatch(1)
            val taken = java.util.concurrent.atomic.AtomicReference<Triple<org.projectforge.business.admin.SetupTarget, java.util.TimeZone, String>>()
            val thread = java.util.concurrent.atomic.AtomicReference<String>()
            setup.runner = { target, zone, domain ->
                taken.set(Triple(target, zone, domain))
                thread.set(Thread.currentThread().name) // a thread of its own: never a pooled one with the admin left
                release.await(10, java.util.concurrent.TimeUnit.SECONDS)
                dbEmpty.set(false)
            }
            assertEquals(202, call("POST", "/setup", body).status)
            assertTrue(call("GET", "/setup", null).contentAsString.contains("\"state\":\"running\""))
            assertEquals("setup_running", errorOf(call("POST", "/setup", body)))
            assertEquals("setup_required", errorOf(call("PUT", "/users/u-early-$run", """{"name":"Early","active":true}""")))
            release.countDown()
            val done = waitForState("done")
            assertTrue(done.contains("\"target\":\"test_data\""), done)
            assertEquals(org.projectforge.business.admin.SetupTarget.TEST_DATA, taken.get().first)
            assertEquals("Europe/Berlin", taken.get().second.id)
            assertEquals("acme.hub.example", taken.get().third)
            assertEquals("m-hub-setup", thread.get())
            // Done: never again, and the rest is taken.
            assertEquals("not_empty", errorOf(call("POST", "/setup", body)))
            assertEquals(200, call("PUT", "/tenant", """{"id":"t-acme","name":"Acme","status":"active"}""").status)

            // A setup failing: failed, and still nothing else taken.
            persistenceService.runInTransaction { it.executeUpdate("delete from MHubSetupDO") }
            dbEmpty.set(true)
            setup.clearForTest()
            setup.runner = { _, _, _ ->
                dbEmpty.set(false) // the rows written before the failure
                throw IllegalStateException("broken")
            }
            assertEquals(202, call("POST", "/setup", body.replace("test_data", "empty")).status)
            waitForState("failed")
            assertEquals("setup_failed", errorOf(call("POST", "/setup", body)))
            assertEquals("setup_failed", errorOf(call("PUT", "/users/u-early-$run", """{"name":"Early","active":true}""")))
            assertEquals(null, userDao.getUserByIdpExternalId("u-early-$run"))
            // After a restart (the cache forgotten): still failed, by the record of its start.
            setup.clearForTest()
            waitForState("failed")
            assertEquals("setup_failed", errorOf(call("PUT", "/users/u-early-$run", """{"name":"Early","active":true}""")))
            assertEquals("setup_failed", errorOf(call("POST", "/setup", body)))
            // Without a record (a database the connector didn't set up): unknown, the rest taken.
            persistenceService.runInTransaction { it.executeUpdate("delete from MHubSetupDO") }
            setup.clearForTest()
            waitForState("unknown")
            assertEquals(200, call("PUT", "/tenant", """{"id":"t-acme","name":"Acme","status":"active"}""").status)

            // An error of the database reading whether it is empty: 503, never taken for an empty one.
            setup.empty = { throw IllegalStateException("database down") }
            setup.clearForTest()
            assertEquals(503, call("PUT", "/tenant", """{"id":"t-acme","name":"Acme","status":"active"}""").status)
            assertEquals(503, call("GET", "/setup", null).status)
            assertEquals(503, call("POST", "/setup", body).status)
        } finally {
            setup.runner = runner
            setup.empty = empty
            setup.clearForTest()
        }
    }

    private fun waitForState(state: String): String {
        val until = System.currentTimeMillis() + 10_000
        while (true) {
            val answer = call("GET", "/setup", null).contentAsString
            if (answer.contains("\"state\":\"$state\"") || System.currentTimeMillis() > until) {
                assertTrue(answer.contains("\"state\":\"$state\""), answer)
                return answer
            }
            Thread.sleep(20)
        }
    }

    private fun errorOf(response: MockHttpServletResponse): String? {
        assertEquals(409, response.status, response.contentAsString)
        return Regex("\"error\":\"([^\"]+)\"").find(response.contentAsString)?.groupValues?.get(1)
    }

    private fun call(method: String, url: String, body: String?, token: String? = secret, localPort: Int = 80): MockHttpServletResponse {
        val path = url.substringBefore('?')
        val request = MockHttpServletRequest(method, MHubInternalRest.PATH + path)
        url.substringAfter('?', "").takeIf { it.isNotEmpty() }?.let { query ->
            request.queryString = query
            query.split('&').forEach { request.addParameter(it.substringBefore('='), it.substringAfter('=')) }
        }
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
            path.startsWith("/users/") && path.endsWith("/deactivate") -> internal.deactivateUser(id, request, response)
            path.startsWith("/users/") && method == "PUT" -> internal.putUser(id, request, response)
            path.startsWith("/users/") && method == "DELETE" -> internal.deleteUser(id, request, response)
            path.startsWith("/groups/") && method == "PUT" -> internal.putGroup(id, request, response)
            path.startsWith("/groups/") && method == "DELETE" -> internal.deleteGroup(id, request, response)
            path == "/sessions/end" -> internal.endSessions(request, response)
            path == "/sessions" -> internal.openSessions(request, response)
            path == "/sessions/confirm" -> internal.confirmSessions(request, response)
            path == "/tickets" -> internal.ticket(request, response)
            path == "/setup" && method == "GET" -> internal.setupStatus(request, response)
            path == "/setup" && method == "POST" -> internal.startSetup(request, response)
            path == "/outbox" -> internal.outbox(request, response)
            path == "/outbox/ack" -> internal.ackOutbox(request, response)
            path == "/outbox/resolve" -> internal.resolveOutbox(request, response)
        }
        return response
    }

    private fun ticket(user: String, sid: String?, target: String?, asOf: Instant? = null): String {
        val response = ticketCall(user, sid, target, asOf)
        assertEquals(200, response.status, response.contentAsString)
        return Regex("\"ticket\":\"([^\"]+)\"").find(response.contentAsString)!!.groupValues[1]
    }

    private fun ticketCall(user: String, sid: String?, target: String?, asOf: Instant?): MockHttpServletResponse {
        val body = buildString {
            append("""{"user":"$user"""")
            sid?.let { append(""","sid":"$it"""") }
            target?.let { append(""","target":"$it"""") }
            asOf?.let { append(""","as_of":${it.toEpochMilli()}""") }
            append("}")
        }
        return call("POST", "/tickets", body)
    }

    /** PUT /users/[id] active or not, of [roles], at [asOf]; its answer's active. */
    private fun push(id: String, active: Boolean, roles: String = "", asOf: Instant? = null): Pair<Int, Boolean?> {
        val response = call(
            "PUT", "/users/$id", """{"name":"N $id","email":"$id@acme.example","active":$active,"roles":[$roles]""" +
                    (asOf?.let { ""","as_of":${it.toEpochMilli()}""" } ?: "") + "}"
        )
        val answer = Regex("\"active\":(true|false)").find(response.contentAsString)?.groupValues?.get(1)?.toBoolean()
        return response.status to answer
    }

    private class Entered(val request: MockHttpServletRequest, val response: MockHttpServletResponse)

    private fun enter(
        vararg cookies: String,
        site: String? = "cross-site",
        query: String? = null,
        session: MockHttpSession? = null,
        method: String = "GET",
    ): Entered {
        val request = MockHttpServletRequest(method, MHubEnterRest.PATH)
        site?.let { request.addHeader("Sec-Fetch-Site", it) }
        query?.let { request.queryString = it }
        if (cookies.isNotEmpty()) request.setCookies(*cookies.map { Cookie(MHubEnterRest.COOKIE, it) }.toTypedArray())
        session?.let { request.setSession(it) }
        val response = MockHttpServletResponse()
        enterRest.enter(request, response)
        request.getSession(false)?.let { sessions.register(it) } // as the listener of the container does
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
