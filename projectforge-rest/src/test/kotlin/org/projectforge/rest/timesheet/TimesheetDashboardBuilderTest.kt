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

package org.projectforge.rest.timesheet

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.projectforge.rest.timesheet.TimesheetDashboard.Granularity
import org.projectforge.rest.timesheet.TimesheetDashboard.SubTaskGrouping
import org.projectforge.rest.timesheet.TimesheetDashboardBuilder.Entry
import org.projectforge.rest.timesheet.TimesheetDashboardBuilder.GroupKey
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

/**
 * The aggregation of the time sheet statistics view ([TimesheetDashboardBuilder]), without database: groups, periods,
 * sub tasks, distributions and the budget forecast.
 */
class TimesheetDashboardBuilderTest {
    private val hour = 3_600_000L

    /** Users 1 and 2; tasks 10 (the filtered one), 11 and 12 its children, 13 a grandchild under 11. */
    private val resolver = object : TimesheetDashboardBuilder.Resolver {
        override fun userName(userId: Long) = "User $userId"

        override fun group(entry: Entry, grouping: SubTaskGrouping): GroupKey {
            return when (entry.taskId) {
                10L -> GroupKey(10, "Project", direct = true, taskId = 10)
                11L, 13L -> GroupKey(11, "Design", taskId = 11)
                else -> GroupKey(entry.taskId, "Task ${entry.taskId}", taskId = entry.taskId)
            }
        }

        override fun costType(kost2Id: Long?) = kost2Id?.let { "0$it Type" } ?: ""

        override fun weekStart(day: LocalDate): LocalDate =
            day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

        override fun weekLabel(start: LocalDate) = "W ${start.dayOfYear}"
    }

    private val builder = TimesheetDashboardBuilder(resolver)

    private fun day(month: Int, day: Int) = LocalDate.of(2026, month, day)

    @Test
    fun `totals, persons and sub tasks`() {
        val entries = listOf(
            Entry(1, 10, 1, day(3, 2), 2 * hour, tag = "A", location = "Office"),
            Entry(1, 13, 1, day(3, 2), 3 * hour, tag = "A"),
            Entry(2, 11, 2, day(3, 3), 4 * hour),
            Entry(2, 12, null, day(3, 4), 1 * hour, location = " Office "),
        )
        val result = builder.build(entries, SubTaskGrouping.SUB_TASKS)
        assertEquals(10 * hour, result.totalMillis)
        assertEquals(4, result.count)
        assertEquals(2, result.userCount)
        assertEquals(day(3, 2), result.firstDay)
        assertEquals(day(3, 4), result.lastDay)
        // Three person-days: user 1 on the 2nd, user 2 on the 3rd and the 4th.
        assertEquals(10 * hour / 3, result.avgMillisPerPersonDay)

        // Both users book 5 h: same time, sorted by name.
        assertEquals(listOf("User 1", "User 2"), result.users.map { it.name })
        assertEquals(listOf(5 * hour, 5 * hour), result.users.map { it.millis })

        // The grandchild 13 is counted on its child of the filtered task, 11.
        assertEquals(listOf("Design", "Project", "Task 12"), result.subTasks.map { it.name })
        assertEquals(listOf(7 * hour, 2 * hour, 1 * hour), result.subTasks.map { it.millis })
        assertTrue(result.subTasks[1].direct)
        assertEquals(listOf(3 * hour, 2 * hour, 0L), result.users[0].bySubTask)
        assertEquals(listOf(4 * hour, 0L, 1 * hour), result.users[1].bySubTask)

        assertEquals(listOf("01 Type", "02 Type", ""), result.costTypes.map { it.name })
        assertEquals(listOf("", "A"), result.tags.map { it.name })
        // Trimmed, so " Office " and "Office" are one.
        assertEquals(listOf("", "Office"), result.locations.map { it.name })
        assertEquals(listOf(7 * hour, 3 * hour), result.locations.map { it.millis })
    }

    @Test
    fun `periods follow the span without gaps`() {
        val days = builder.build(
            listOf(Entry(1, 10, null, day(3, 2), hour), Entry(1, 10, null, day(3, 5), hour)),
            SubTaskGrouping.TASKS,
        )
        assertEquals(Granularity.DAY, days.granularity)
        assertEquals(4, days.periods.size)
        assertEquals(listOf(hour, 0L, 0L, hour), days.users[0].byPeriod)
        assertNull(days.periods[0].label)

        // 2 March (a Monday) to 30 April: weeks, from the Monday of the first to the Monday of the last.
        val weeks = builder.build(
            listOf(Entry(1, 10, null, day(3, 4), hour), Entry(1, 10, null, day(4, 30), hour)),
            SubTaskGrouping.TASKS,
        )
        assertEquals(Granularity.WEEK, weeks.granularity)
        assertEquals(day(3, 2), weeks.periods.first().start)
        assertEquals(day(4, 27), weeks.periods.last().start)
        assertEquals(9, weeks.periods.size)
        assertEquals("W ${day(3, 2).dayOfYear}", weeks.periods.first().label)
        assertEquals(listOf(day(3, 1), day(4, 1)), weeks.months.map { it.start })

        val months = builder.build(
            listOf(Entry(1, 10, null, day(1, 15), hour), Entry(2, 10, null, day(12, 1), 2 * hour)),
            SubTaskGrouping.TASKS,
        )
        assertEquals(Granularity.MONTH, months.granularity)
        assertEquals(12, months.periods.size)
        assertEquals(2 * hour, months.users.first().byMonth.last())
    }

    @Test
    fun `beyond the limit the rest is summed up as others`() {
        val count = TimesheetDashboardBuilder.MAX_GROUPS + 5
        val entries = (1..count).map { Entry(1, 100L + it, null, day(3, 2), it * hour, location = "L$it") }
        val result = builder.build(entries, SubTaskGrouping.TASKS)
        assertEquals(TimesheetDashboardBuilder.MAX_GROUPS, result.subTasks.size)
        assertTrue(result.subTasks.last().others)
        assertEquals(result.totalMillis, result.subTasks.sumOf { it.millis })
        assertEquals(result.totalMillis, result.users[0].bySubTask.sum())
        assertEquals(TimesheetDashboardBuilder.MAX_GROUPS, result.locations.size)
        assertEquals(result.totalMillis, result.locations.sumOf { it.millis })
        // Most booked first.
        assertEquals("L$count", result.locations.first().name)
    }

    @Test
    fun `empty result`() {
        val result = builder.build(emptyList(), SubTaskGrouping.TASKS)
        assertEquals(0, result.count)
        assertTrue(result.periods.isEmpty())
        assertTrue(result.users.isEmpty())
        assertTrue(result.tags.isEmpty())
    }

    @Test
    fun `forecast at the rate of the last four weeks`() {
        val today = day(6, 30)
        // 56 h in the last 28 days = 2 h a day; 20 h left → 10 days.
        val entries = listOf(
            Entry(1, 10, null, today, 28 * hour),
            Entry(2, 10, null, today.minusDays(27), 28 * hour),
            // Before the four weeks: not counted.
            Entry(2, 10, null, today.minusDays(28), 100 * hour),
        )
        val byDay = entries.groupingBy { it.day }.fold(0L) { sum, entry -> sum + entry.millis }
        assertEquals(today.plusDays(10), TimesheetDashboardBuilder.forecastDay(byDay, 20 * hour, today))
        assertNull(TimesheetDashboardBuilder.forecastDay(byDay, 0, today), "Already used up.")
        assertNull(TimesheetDashboardBuilder.forecastDay(emptyMap(), 20 * hour, today), "Nothing booked.")
    }

    @Test
    fun `complete means nearly all of the task`() {
        assertTrue(TimesheetDashboardBuilder.isComplete(1000 * hour, 1000 * hour))
        assertTrue(TimesheetDashboardBuilder.isComplete(996 * hour, 1000 * hour))
        assertFalse(TimesheetDashboardBuilder.isComplete(900 * hour, 1000 * hour))
        assertTrue(TimesheetDashboardBuilder.isComplete(0, 0))
    }

    @Test
    fun `entries summed up beforehand count their sheets`() {
        val entries = listOf(Entry(1, 10, null, day(3, 2), 3 * hour, count = 3), Entry(2, 10, null, day(3, 2), hour))
        val result = builder.build(entries, SubTaskGrouping.TASKS)
        assertEquals(4, result.count)
        assertEquals(4 * hour, result.totalMillis)
    }

    @Test
    fun `the span widens the axis beyond the bookings`() {
        val entries = listOf(Entry(1, 10, null, day(3, 2), hour))
        val result = builder.build(entries, SubTaskGrouping.TASKS, span = day(1, 1)..day(12, 31))
        assertEquals(Granularity.MONTH, result.granularity)
        assertEquals(12, result.periods.size)
        assertEquals(12, result.months.size)
        assertEquals(day(3, 2), result.firstDay)
        assertEquals(listOf(0L, 0L, hour), result.users[0].byPeriod.take(3))
    }
}
