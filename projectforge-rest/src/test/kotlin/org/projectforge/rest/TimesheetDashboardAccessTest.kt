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

package org.projectforge.rest

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.projectforge.business.test.AbstractTestBase
import org.projectforge.business.timesheet.TimesheetDO
import org.projectforge.business.timesheet.TimesheetDao
import org.projectforge.framework.persistence.api.MagicFilter
import org.projectforge.framework.persistence.api.MagicFilterEntry
import org.projectforge.framework.persistence.user.entities.PFUserDO
import org.projectforge.framework.time.PFDateTime.Companion.withDate
import org.projectforge.rest.timesheet.TimesheetDashboard
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.mock.web.MockHttpServletRequest
import java.time.Month

/**
 * The statistics view of the time sheet list ([TimesheetEntityRest.dashboard]) aggregates only the sheets the user
 * may read, exactly as the list shows them: an ordinary user gets nothing of others' sheets, the owner their own,
 * the admin all of them.
 */
class TimesheetDashboardAccessTest : AbstractTestBase() {
    @Autowired
    private lateinit var timesheetEntityRest: TimesheetEntityRest

    @Autowired
    private lateinit var timesheetDao: TimesheetDao

    @Test
    fun `aggregates only the readable sheets`() {
        val prefix = "ts-dashboard-"
        lateinit var user1: PFUserDO
        persistenceService.runInTransaction { _ ->
            logon(getUser(TEST_ADMIN_USER))
            initTestDB.addTask(prefix + "project", "root")
            initTestDB.addTask(prefix + "design", prefix + "project")
            initTestDB.addTask(prefix + "build", prefix + "project")
            user1 = initTestDB.addUser(prefix + "user1")
            val user2 = initTestDB.addUser(prefix + "user2")
            sheet(user1, prefix + "design", 7, 9, 12)
            sheet(user1, prefix + "build", 8, 9, 10)
            sheet(user2, prefix + "build", 8, 10, 14)
        }
        val taskId = initTestDB.getTask(prefix + "project")!!.id!!

        logon(getUser(TEST_ADMIN_USER))
        val all = timesheetEntityRest.dashboard(MockHttpServletRequest(), filter(taskId))
        assertEquals(3, all.count)
        assertEquals(2, all.userCount)
        assertEquals(8 * HOUR, all.totalMillis)
        assertEquals(listOf(prefix + "build", prefix + "design"), all.subTasks.map { it.name })
        assertEquals(listOf(5 * HOUR, 3 * HOUR), all.subTasks.map { it.millis })
        assertNotNull(all.budget, "The admin may see the task.")
        assertEquals(listOf(SECRET_LOCATION), all.locations.map { it.name })

        // Refused: the ordinary user reads none of these sheets, so nothing of them is aggregated.
        logon(getUser(TEST_USER))
        val none = timesheetEntityRest.dashboard(MockHttpServletRequest(), filter(taskId))
        assertEquals(0, none.count)
        assertEquals(0L, none.totalMillis)
        assertEquals(0, none.users.size)

        // The owner: only the own sheets, though the task holds others' too.
        logon(user1)
        val own = timesheetEntityRest.dashboard(MockHttpServletRequest(), filter(taskId))
        assertEquals(2, own.count)
        assertEquals(listOf(user1.id), own.users.map { it.id })
        assertEquals(4 * HOUR, own.totalMillis)
        // Not all sheets of the task: no burn-up or forecast from a part of them.
        own.budget?.let { assertEquals(false, it.complete) }
        // Without access to the task the own sheets are listed with their location hidden: the statistics too.
        assertEquals(listOf(TimesheetDao.HIDDEN_FIELD_MARKER), own.locations.map { it.name })

        logon(getUser(TEST_ADMIN_USER))
        // The task given as plain value, as the list's query reads it too.
        val byValue = timesheetEntityRest.dashboard(
            MockHttpServletRequest(),
            MagicFilter(entries = mutableListOf(MagicFilterEntry("task").also { it.value.value = taskId.toString() })),
        )
        assertEquals(TimesheetDashboard.SubTaskGrouping.SUB_TASKS, byValue.subTaskGrouping)
        assertNotNull(byValue.budget)
        // Without sub tasks: only the sheets on the task itself (none here), no burn-up or forecast against the
        // budget of the whole subtree.
        val withoutSubTasks = filter(taskId).also {
            it.entries.add(MagicFilterEntry(TimesheetEntityRest.WITHOUT_SUB_TASKS_FILTER).also { e -> e.value.value = "true" })
        }
        val direct = timesheetEntityRest.dashboard(MockHttpServletRequest(), withoutSubTasks)
        assertEquals(0, direct.count)
        assertEquals(TimesheetDashboard.SubTaskGrouping.TASKS, direct.subTaskGrouping)
        assertEquals(false, direct.budget!!.complete)
        assertNull(direct.budget!!.forecastDay)
    }

    @Test
    fun `without a period or task nothing is aggregated`() {
        logon(getUser(TEST_ADMIN_USER))
        val result = timesheetEntityRest.dashboard(MockHttpServletRequest(), MagicFilter())
        assertEquals(0, result.count)
        assertNull(result.budget)
    }

    private fun sheet(user: PFUserDO, task: String, day: Int, fromHour: Int, toHour: Int) {
        val ts = TimesheetDO()
        ts.startTime = withDate(2011, Month.MARCH, day, fromHour, 0, 0).sqlTimestamp
        ts.stopTime = withDate(2011, Month.MARCH, day, toHour, 0, 0).sqlTimestamp
        ts.task = initTestDB.getTask(task)
        ts.user = user
        ts.location = SECRET_LOCATION
        timesheetDao.insert(ts, checkAccess = false)
    }

    private fun filter(taskId: Long) = MagicFilter(
        entries = mutableListOf(MagicFilterEntry("task").also { it.value.id = taskId }),
    )

    companion object {
        private const val HOUR = 3_600_000L
        private const val SECRET_LOCATION = "Customer site"
    }
}
