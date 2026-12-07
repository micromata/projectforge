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

package org.projectforge.rest.fibu.dashboard

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.projectforge.business.fibu.AuftragDO
import org.projectforge.business.fibu.AuftragDao
import org.projectforge.business.fibu.AuftragsPositionDO
import org.projectforge.business.fibu.AuftragsStatus
import org.projectforge.business.test.AbstractTestBase
import org.projectforge.business.timesheet.TimesheetDO
import org.projectforge.business.timesheet.TimesheetDao
import org.projectforge.framework.access.AccessException
import org.projectforge.framework.persistence.user.entities.PFUserDO
import org.projectforge.framework.time.PFDateTime.Companion.withDate
import org.projectforge.rest.fibu.OrderEntityRest
import org.springframework.beans.factory.annotation.Autowired
import java.math.BigDecimal
import java.time.Month

/**
 * The statistics tab of an order ([OrderEntityRest.dashboard]): refused for a user who may not read the order, the
 * hours of the positions' structure elements (each sheet counted once, by the nearest position) for one who may.
 */
class OrderDashboardAccessTest : AbstractTestBase() {
    @Autowired
    private lateinit var orderEntityRest: OrderEntityRest

    @Autowired
    private lateinit var auftragDao: AuftragDao

    @Autowired
    private lateinit var timesheetDao: TimesheetDao

    @Test
    fun `refused without order access, the positions' hours with it`() {
        val prefix = "order-dashboard-"
        var orderId = 0L
        lateinit var owner: PFUserDO
        persistenceService.runInTransaction { _ ->
            logon(getUser(TEST_ADMIN_USER))
            initTestDB.addTask(prefix + "project", "root")
            initTestDB.addTask(prefix + "design", prefix + "project")
            initTestDB.addTask(prefix + "detail", prefix + "project")
            val user = initTestDB.addUser(prefix + "user")
            owner = user
            sheet(user, prefix + "project", 9, 10)
            sheet(user, prefix + "design", 10, 12)
            sheet(user, prefix + "detail", 12, 13)
            logon(TEST_FINANCE_USER)
            val order = AuftragDO().also {
                it.status = AuftragsStatus.BEAUFTRAGT
                it.nummer = auftragDao.getNextNumber(it)
                auftragDao.setContactPerson(it, getUserId(TEST_PROJECT_MANAGER_USER))
                it.addPosition(position(prefix + "project", 800))
                it.addPosition(position(prefix + "design", 1600))
                // Rejected, on the sub-element of the commissioned position: takes no hours away from it.
                it.addPosition(position(prefix + "detail", 400).also { pos -> pos.status = AuftragsStatus.ABGELEHNT })
            }
            orderId = auftragDao.insert(order)
        }

        // Refused: an ordinary user may not read the order.
        logon(TEST_USER)
        assertThrows<AccessException> {
            suppressErrorLogs { orderEntityRest.dashboard(orderId) }
        }

        // Finance reads the order and every sheet: the design hours count for its own position only.
        logon(TEST_FINANCE_USER)
        val result = orderEntityRest.dashboard(orderId).body!!
        assertEquals(4 * HOUR, result.hours.totalMillis)
        // The detail hour counts for the project's position, not for the rejected one on the detail.
        assertEquals(listOf(2 * HOUR, 2 * HOUR, 0L), result.positions.map { it.bookedMillis })
        assertEquals(16 * HOUR, result.budgetMillis)
        assertEquals(BigDecimal("2400.00"), result.commissionedNetSum)
        assertTrue(result.hoursComplete)
        assertEquals(3, result.hours.count)

        // Read page by page (here one sheet per page), every sheet exactly once.
        val taskIds = listOf("project", "design", "detail").map { initTestDB.getTask(prefix + it)!!.id!! }
        val read = mutableListOf<Long>()
        timesheetDao.forEachSheetOfTasks(taskIds, pageSize = 1) { read.add(it.id) }
        assertEquals(3, read.size)
        assertEquals(read.sorted(), read.distinct().sorted())
        // The check by task and owner answers as the check of each sheet: the owner yes, an ordinary user no.
        val sheets = timesheetDao.selectDashboardData(read)
        listOf(owner, getUser(TEST_USER), getUser(TEST_FINANCE_USER)).forEach { reader ->
            sheets.forEach { sheet ->
                assertEquals(
                    timesheetDao.hasUserSelectAccess(reader, sheet, false),
                    timesheetDao.hasUserSelectAccess(reader, sheet.task!!.id!!, sheet.user!!.id!!),
                )
            }
        }
        assertTrue(timesheetDao.hasUserSelectAccess(owner, taskIds[0], owner.id!!))
        assertFalse(timesheetDao.hasUserSelectAccess(getUser(TEST_USER), taskIds[0], owner.id!!))

        // The project manager of the order (its contact person) reads it too.
        logon(TEST_PROJECT_MANAGER_USER)
        val manager = orderEntityRest.dashboard(orderId).body
        assertNotNull(manager)
        assertTrue(manager!!.hours.totalMillis <= result.hours.totalMillis)
    }

    private fun position(task: String, netSum: Int) = AuftragsPositionDO().also {
        it.status = AuftragsStatus.BEAUFTRAGT
        it.task = initTestDB.getTask(task)
        it.personDays = BigDecimal.ONE
        it.nettoSumme = BigDecimal(netSum)
    }

    private fun sheet(user: PFUserDO, task: String, fromHour: Int, toHour: Int) {
        val ts = TimesheetDO()
        ts.startTime = withDate(2011, Month.MARCH, 7, fromHour, 0, 0).sqlTimestamp
        ts.stopTime = withDate(2011, Month.MARCH, 7, toHour, 0, 0).sqlTimestamp
        ts.task = initTestDB.getTask(task)
        ts.user = user
        timesheetDao.insert(ts, checkAccess = false)
    }

    companion object {
        private const val HOUR = 3_600_000L
    }
}
