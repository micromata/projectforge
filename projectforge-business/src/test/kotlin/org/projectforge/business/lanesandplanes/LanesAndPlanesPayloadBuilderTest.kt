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

package org.projectforge.business.lanesandplanes

import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test
import org.projectforge.business.fibu.EmployeeDO
import org.projectforge.business.fibu.EmployeeDao
import org.projectforge.business.fibu.KontoDO
import org.projectforge.business.fibu.KontoDao
import org.projectforge.business.fibu.kost.Kost1DO
import org.projectforge.business.fibu.kost.Kost1Dao
import org.projectforge.business.fibu.kost.Kost2ArtDO
import org.projectforge.business.fibu.kost.Kost2DO
import org.projectforge.business.fibu.kost.Kost2Dao
import org.projectforge.business.fibu.kost.KostentraegerStatus
import org.projectforge.business.task.TaskDao
import org.projectforge.business.test.AbstractTestBase
import org.projectforge.common.task.TaskStatus
import org.projectforge.common.task.TimesheetBookingStatus
import org.projectforge.framework.access.AccessType
import org.projectforge.framework.json.JsonUtils
import org.projectforge.framework.persistence.user.entities.PFUserDO
import org.springframework.beans.factory.annotation.Autowired
import java.util.zip.GZIPInputStream

class LanesAndPlanesPayloadBuilderTest : AbstractTestBase() {
    @Autowired
    private lateinit var payloadBuilder: LanesAndPlanesPayloadBuilder

    @Autowired
    private lateinit var employeeDao: EmployeeDao

    @Autowired
    private lateinit var kontoDao: KontoDao

    @Autowired
    private lateinit var kost1Dao: Kost1Dao

    @Autowired
    private lateinit var kost2Dao: Kost2Dao

    @Autowired
    private lateinit var taskDao: TaskDao

    @Test
    fun bookableKost2() {
        persistenceService.runInTransaction { _ ->
            logon(TEST_FINANCE_USER)
            val kost2a = addKost2(1)
            val kost2b = addKost2(2)
            val kost2c = addKost2(3)
            val kost2Nonactive = addKost2(4, KostentraegerStatus.NONACTIVE)
            val open = initTestDB.addTask("lpOpen", "root")
            open.kost2BlackWhiteList = "${kost2a.formattedNumber}, ${kost2b.formattedNumber}, ${kost2Nonactive.formattedNumber}"
            taskDao.update(open)
            val closed = initTestDB.addTask("lpClosed", "root")
            closed.kost2BlackWhiteList = kost2c.formattedNumber
            closed.status = TaskStatus.C
            taskDao.update(closed)
            val noBooking = initTestDB.addTask("lpNoBooking", "root")
            noBooking.kost2BlackWhiteList = kost2c.formattedNumber
            noBooking.timesheetBookingStatus = TimesheetBookingStatus.NO_BOOKING
            taskDao.update(noBooking)
            val withAccess = initTestDB.addUser("lpUser1")
            val withoutAccess = initTestDB.addUser("lpUser2")
            val group = initTestDB.addGroup("lpGroup", "lpUser1")
            listOf(open, closed, noBooking).forEach {
                initTestDB.createGroupTaskAccess(group, it, AccessType.OWN_TIMESHEETS, true, true, true, true)
            }

            val result = payloadBuilder.getBookableKost2(listOf(withAccess, withoutAccess), emptyList())
            Assertions.assertEquals(
                listOf(kost2a.formattedNumber, kost2b.formattedNumber),
                result[withAccess.id]?.map { it.formattedNumber }?.sorted(),
                "Only the active Kost2 of the open task.",
            )
            Assertions.assertNull(result[withoutAccess.id], "No task access, no Kost2.")
            Assertions.assertEquals(
                listOf(kost2b.formattedNumber),
                payloadBuilder.getBookableKost2(listOf(withAccess), listOf(listOf(LanesAndPlanesSettings.globToRegex("3.*.02"))))[withAccess.id]
                    ?.map { it.formattedNumber },
                "Filtered by pattern.",
            )
            Assertions.assertNull(
                payloadBuilder.getBookableKost2(listOf(withAccess), listOf(listOf(LanesAndPlanesSettings.globToRegex("3.*.03"))))[withAccess.id],
                "Kost2 3 matches, but isn't bookable.",
            )
            val otherProject = addKost2(2, teilbereich = 6)
            val alternatives = initTestDB.addTask("lpAlternatives", "root")
            alternatives.kost2BlackWhiteList = otherProject.formattedNumber
            taskDao.update(alternatives)
            initTestDB.createGroupTaskAccess(group, alternatives, AccessType.OWN_TIMESHEETS, true, true, true, true)
            val groups = listOf(listOf("3.*.01", "3.*.02").map { LanesAndPlanesSettings.globToRegex(it) })
            Assertions.assertEquals(
                listOf(kost2a.formattedNumber, otherProject.formattedNumber),
                payloadBuilder.getBookableKost2(listOf(withAccess), groups)[withAccess.id]?.map { it.formattedNumber }?.sorted(),
                "Per project only the Kost2 of the first matching alternative.",
            )
            Assertions.assertEquals(
                listOf(kost2c.formattedNumber),
                payloadBuilder.getGeneralKost2(listOf(kost2c.formattedNumber, kost2Nonactive.formattedNumber, "9.999.99.99"))
                    .map { it.formattedNumber },
                "General Kost2: inactive and unknown ones are skipped.",
            )

            val employee = EmployeeDO().also { it.staffNumber = " 4711 " }
            withAccess.firstname = "Kai"
            withAccess.lastname = "Tester"
            val settings = LanesAndPlanesSettings(accountingInvoiceProfileIds = listOf(123L, null))
            val kost1List = listOf(kost1(1, 5, 2, "Travel costs"), kost1(1, 5, 1, null))
            val user = payloadBuilder.createUser(employee, withAccess, "k.tester@example.org", kost1List, listOf(kost2b, kost2a), settings)
            Assertions.assertEquals("4711", user.personnelNumber)
            Assertions.assertNull(user.creditorAccount)
            Assertions.assertEquals(
                listOf(LanesAndPlanesCostObject("10050100", "10050100"), LanesAndPlanesCostObject("10050200", "10050200 Travel costs")),
                user.costCenters,
                "General Kost1 as cost centers, sorted, without dots.",
            )
            Assertions.assertEquals(listOf(kost2a.rawNumberString, kost2b.rawNumberString), user.costUnits?.map { it.ident })
            user.costUnits!!.forEach {
                Assertions.assertFalse(it.ident.contains('.'), "No dots for the DATEV export of L&P: ${it.ident}")
                // Without project and description (as here) the name is the number only.
                Assertions.assertTrue(it.name == it.ident || it.name.startsWith("${it.ident} "), it.name)
                Assertions.assertFalse(it.name.contains(':'), it.name)
            }
            Assertions.assertEquals(listOf(123L), user.accountingInvoiceProfileIds)
            employee.konto = KontoDO().also { it.nummer = 70123 }
            withAccess.nickname = " kt "
            val user2 = payloadBuilder.createUser(employee, withAccess, "k.tester@example.org", emptyList(), emptyList(), settings)
            Assertions.assertEquals("70123", user2.creditorAccount)
            JsonUtils.toJson(user2, ignoreNullableProps = true).let { json ->
                listOf("middle_name", "abbreviation", "reference_cost_center").forEach {
                    Assertions.assertFalse(json.contains(it), "$it isn't sent (kept in L&P): $json")
                }
            }
            Assertions.assertNull(user2.costCenters, "Without general Kost1 the cost centers of L&P are kept.")
            Assertions.assertEquals(emptyList<LanesAndPlanesCostObject>(), user2.costUnits)
            val existing = "${kost2a.rawNumberString} Entered by hand"
            val user3 = payloadBuilder.createUser(
                employee, withAccess, "k.tester@example.org", listOf(kost1(1, 5, 2, "Travel costs")), listOf(kost2a, kost2b),
                LanesAndPlanesSettings(existingCostObjects = listOf(existing, "10050200 Reisekosten")),
            )
            Assertions.assertEquals(
                listOf(LanesAndPlanesCostObject(existing, existing), payloadBuilder.createCostObject(kost2b)),
                user3.costUnits,
                "An existing L&P name is sent as ident and name, the others as generated.",
            )
            Assertions.assertEquals(listOf(LanesAndPlanesCostObject("10050200 Reisekosten", "10050200 Reisekosten")), user3.costCenters)
            val additional = payloadBuilder.createAdditionalUser(
                LanesAndPlanesSettings.AdditionalUser(" ext@example.org", " Ext ", "Accountant "), "ext@example.org", settings,
            )
            Assertions.assertEquals(
                """{"first_name":"Ext","last_name":"Accountant","email":"ext@example.org","accounting_invoice_profile_ids":[123]}""",
                JsonUtils.toJson(additional, ignoreNullableProps = true),
                "Additional users: no ident, cost centers etc., so they are kept in L&P.",
            )
            null
        }
    }

    @Test
    fun userEmails() {
        persistenceService.runInTransaction { _ ->
            logon(TEST_FINANCE_USER)
            val mapped = addEmployee("lpMapped", "new.name@example.org")
            val unmapped = addEmployee("lpUnmapped", "unmapped@example.org")
            val collision = addEmployee("lpCollision", "lp.name@example.org")
            // No employee (any more), but known to L&P by the email of the settings.
            val former = PFUserDO().also {
                it.username = "lpFormer"
                it.firstname = "First"
                it.lastname = "lpFormer"
                it.email = "former.new@example.org"
            }
            initTestDB.addUser(former)
            val formerCollision = addEmployee("lpFormerCollision", "Former@example.org")
            val additionalCollision = addEmployee("lpAdditionalCollision", "extern@example.org")
            val settings = LanesAndPlanesSettings(
                accountingInvoiceProfileIds = listOf(1L),
                additionalUsers = listOf(LanesAndPlanesSettings.AdditionalUser("Extern@example.org", "Ext", "Ern")),
                userEmails = listOf(
                    LanesAndPlanesSettings.UserEmail(mapped.id, "LP.Name@example.org"),
                    LanesAndPlanesSettings.UserEmail(former.id, "former@example.org"),
                ),
            )
            val result = payloadBuilder.build(settings)
            val emailsByIdent = result.request.users.associate { it.ident to it.email }
            Assertions.assertEquals("LP.Name@example.org", emailsByIdent["${mapped.id}"], "The email known to L&P wins.")
            Assertions.assertEquals("unmapped@example.org", emailsByIdent["${unmapped.id}"])
            Assertions.assertFalse(
                emailsByIdent.containsKey("${collision.id}"),
                "The email of the user is sent for another one (case-insensitive): skipped.",
            )
            Assertions.assertFalse(
                emailsByIdent.containsKey("${formerCollision.id}"),
                "The email of a former employee in the settings isn't taken over by another one.",
            )
            Assertions.assertFalse(
                emailsByIdent.containsKey("${additionalCollision.id}"),
                "The email of an additional user isn't taken over by an employee.",
            )
            Assertions.assertTrue(result.request.users.any { it.ident == null && it.email == "Extern@example.org" })
            // Only the users of this test: employees of other tests are in the same database.
            val ownIds = setOf(mapped.id, unmapped.id, collision.id, formerCollision.id, additionalCollision.id)
            Assertions.assertEquals(setOf(unmapped.id), result.newUserEmails.keys.filter { it in ownIds }.toSet())
            Assertions.assertEquals("unmapped@example.org", result.newUserEmails[unmapped.id])
            Assertions.assertFalse(result.newUserEmails.containsKey(mapped.id), "Already in the settings.")
            Assertions.assertFalse(result.newUserEmails.containsKey(collision.id), "Not sent.")
            Assertions.assertEquals(1, result.differingEmails)
            null
        }
    }

    @Test
    fun requireStaffNumber() {
        persistenceService.runInTransaction { _ ->
            logon(TEST_FINANCE_USER)
            val withStaffNumber = addEmployee("lpWithStaffNumber", "with.staff.number@example.org", staffNumber = "4712")
            val withoutStaffNumber = addEmployee("lpWithoutStaffNumber", "without.staff.number@example.org", staffNumber = " ")
            val settings = LanesAndPlanesSettings(accountingInvoiceProfileIds = listOf(1L))
            val idents = { s: LanesAndPlanesSettings -> payloadBuilder.build(s).request.users.mapNotNull { it.ident } }
            Assertions.assertTrue(
                idents(settings).containsAll(listOf("${withStaffNumber.id}", "${withoutStaffNumber.id}")),
                "Not required by default.",
            )
            settings.requireStaffNumber = true
            val required = idents(settings)
            Assertions.assertTrue("${withStaffNumber.id}" in required)
            Assertions.assertFalse("${withoutStaffNumber.id}" in required, "Without staff number: skipped.")
            assertExcludedNotSkipped(settings) { it.requireStaffNumber = false }
            null
        }
    }

    @Test
    fun requireKost1() {
        persistenceService.runInTransaction { _ ->
            logon(TEST_FINANCE_USER)
            val active = kost1Dao.find(kost1Dao.insert(kost1(1, 731, 11, "lpActive")))!!
            val ended = kost1(1, 731, 12, "lpEnded").also { it.kostentraegerStatus = KostentraegerStatus.ENDED }
            kost1Dao.insert(ended)
            val withKost1 = addEmployee("lpWithKost1", "with.kost1@example.org", kost1 = active)
            val endedKost1 = addEmployee("lpEndedKost1", "ended.kost1@example.org", kost1 = kost1Dao.find(ended.id))
            val withoutKost1 = addEmployee("lpWithoutKost1", "without.kost1@example.org")
            val settings = LanesAndPlanesSettings(accountingInvoiceProfileIds = listOf(1L))
            val idents = { s: LanesAndPlanesSettings -> payloadBuilder.build(s).request.users.mapNotNull { it.ident } }
            Assertions.assertTrue(
                idents(settings).containsAll(listOf(withKost1, endedKost1, withoutKost1).map { "${it.id}" }),
                "Not required by default.",
            )
            settings.requireKost1 = true
            val required = idents(settings)
            Assertions.assertTrue("${withKost1.id}" in required)
            Assertions.assertFalse("${endedKost1.id}" in required, "Kost1 not active: skipped.")
            Assertions.assertFalse("${withoutKost1.id}" in required, "Without Kost1: skipped.")
            assertExcludedNotSkipped(settings) { it.requireKost1 = false }
            null
        }
    }

    @Test
    fun json() {
        val user = LanesAndPlanesUser(
            ident = "42",
            firstName = "Kai",
            lastName = "Tester",
            email = "k.tester@example.org",
            creditorAccount = "70123",
            costUnits = listOf(LanesAndPlanesCostObject("51234501", "51234501 Development - Project")),
            costCenters = listOf(LanesAndPlanesCostObject("10050200", "10050200 Travel costs")),
            accountingInvoiceProfileIds = listOf(123L),
        )
        val json = JsonUtils.toJson(LanesAndPlanesUsersRequest(listOf(user)), ignoreNullableProps = true)
        Assertions.assertEquals(
            """{"users":[{"ident":"42","first_name":"Kai","last_name":"Tester","email":"k.tester@example.org",""" +
                    """"creditor_account":"70123",""" +
                    """"cost_units":[{"ident":"51234501","name":"51234501 Development - Project"}],""" +
                    """"cost_centers":[{"ident":"10050200","name":"10050200 Travel costs"}],""" +
                    """"accounting_invoice_profile_ids":[123]}]}""",
            json,
        )
        val unzipped = GZIPInputStream(LanesAndPlanesSyncService.gzip(json).inputStream()).readBytes().toString(Charsets.UTF_8)
        Assertions.assertEquals(json, unzipped)
    }

    @Test
    fun requireCreditorAccount() {
        persistenceService.runInTransaction { _ ->
            logon(TEST_FINANCE_USER)
            val konto = kontoDao.find(kontoDao.insert(KontoDO().also { it.nummer = 79123; it.bezeichnung = "lpCreditor" }))!!
            val withAccount = addEmployee("lpWithAccount", "with.account@example.org", konto = konto)
            val known = addEmployee("lpKnownWithoutAccount", "known.without.account@example.org")
            val newOne = addEmployee("lpNewWithoutAccount", "new.without.account@example.org")
            val settings = LanesAndPlanesSettings(
                accountingInvoiceProfileIds = listOf(1L),
                userEmails = listOf(LanesAndPlanesSettings.UserEmail(known.id, "known.without.account@example.org")),
            )
            val build = { payloadBuilder.build(settings).request.users.filter { it.ident != null }.associateBy { it.ident } }
            Assertions.assertTrue(build().keys.containsAll(listOf(withAccount, known, newOne).map { "${it.id}" }), "Not required by default.")
            settings.requireCreditorAccount = true
            val users = build()
            Assertions.assertEquals("79123", users["${withAccount.id}"]?.creditorAccount)
            Assertions.assertTrue("${known.id}" in users, "Known to L&P: sent without creditor account.")
            Assertions.assertNull(users["${known.id}"]?.creditorAccount, "Not sent: kept in L&P.")
            Assertions.assertFalse("${newOne.id}" in users, "New in L&P without creditor account: skipped.")
            assertExcludedNotSkipped(settings) { it.requireCreditorAccount = false }
            null
        }
    }

    /** Left out by a rule of [settings]: counted as excluded, not as skipped (no errors of the push). */
    private fun assertExcludedNotSkipped(settings: LanesAndPlanesSettings, withoutRule: (LanesAndPlanesSettings) -> Unit) {
        val withRule = payloadBuilder.build(settings)
        withoutRule(settings)
        val without = payloadBuilder.build(settings)
        Assertions.assertTrue(withRule.excludedUsers > without.excludedUsers, "Left out by the rule: excluded.")
        Assertions.assertEquals(without.skippedUsers, withRule.skippedUsers, "Not counted as errors of the push.")
    }

    private fun addEmployee(
        username: String,
        email: String,
        staffNumber: String? = null,
        kost1: Kost1DO? = null,
        konto: KontoDO? = null,
    ): PFUserDO {
        val user = PFUserDO().also {
            it.username = username
            it.firstname = "First"
            it.lastname = username
            it.email = email
        }
        initTestDB.addUser(user)
        employeeDao.insert(EmployeeDO().also { it.user = user; it.staffNumber = staffNumber; it.kost1 = kost1; it.konto = konto }, checkAccess = false)
        return user
    }

    private fun kost1(nummernkreis: Int, bereich: Int, teilbereich: Int, description: String?) = Kost1DO().also {
        it.nummernkreis = nummernkreis
        it.bereich = bereich
        it.teilbereich = teilbereich
        it.description = description
    }

    private fun addKost2(kost2ArtId: Long, status: KostentraegerStatus? = null, teilbereich: Int = 5): Kost2DO {
        val kost2 = Kost2DO()
        kost2.nummernkreis = 3 // No number range (application-test.properties), so no project needed.
        kost2.bereich = 731
        kost2.teilbereich = teilbereich
        kost2.kost2Art = Kost2ArtDO().withId(kost2ArtId)
        kost2.kostentraegerStatus = status
        return kost2Dao.find(kost2Dao.insert(kost2))!!
    }
}
