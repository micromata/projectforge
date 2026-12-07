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
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.projectforge.rest.fibu.dashboard.OrderDashboardBuilder.Invoice
import org.projectforge.rest.fibu.dashboard.OrderDashboardBuilder.Position
import org.projectforge.rest.fibu.dashboard.OrderDashboardBuilder.Schedule
import org.projectforge.rest.timesheet.TimesheetDashboard.Granularity
import org.projectforge.rest.timesheet.TimesheetDashboard.SubTaskGrouping
import org.projectforge.rest.timesheet.TimesheetDashboardBuilder
import org.projectforge.rest.timesheet.TimesheetDashboardBuilder.Entry
import org.projectforge.rest.timesheet.TimesheetDashboardBuilder.GroupKey
import java.math.BigDecimal
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

/**
 * The statistics of a single order ([OrderDashboardBuilder]), without database: the hours against the ordered person
 * days, the performance status against the invoices and the payment schedule, the axis and the month amounts.
 */
class OrderDashboardBuilderTest {
    private val hour = 3_600_000L

    private val resolver = object : TimesheetDashboardBuilder.Resolver {
        override fun userName(userId: Long) = "User $userId"

        override fun group(entry: Entry, grouping: SubTaskGrouping) =
            GroupKey(entry.taskId, "Pool ${entry.taskId}", taskId = entry.taskId)

        override fun costType(kost2Id: Long?): String? = null

        override fun weekStart(day: LocalDate): LocalDate =
            day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

        override fun weekLabel(start: LocalDate) = "W ${start.dayOfYear}"
    }

    private val builder = OrderDashboardBuilder(resolver)

    private fun day(month: Int, day: Int) = LocalDate.of(2026, month, day)

    private fun money(value: Int) = BigDecimal(value).setScale(2)

    private fun position(
        id: Long,
        pool: Long?,
        personDays: Int?,
        value: Int,
        invoices: List<Invoice> = emptyList(),
        commissioned: Boolean = true,
        closed: Boolean = false,
    ) = Position(
        id = id, number = id.toShort(), title = "Position $id", statusLabel = "", commissioned = commissioned,
        closed = closed,
        poolTaskId = pool, taskTitle = pool?.let { "Task $it" }, personDays = personDays?.let { BigDecimal(it) },
        netSum = BigDecimal(value), commissionedNetSum = BigDecimal(if (commissioned) value else 0),
        invoicedSum = invoices.sumOf { it.netSum }, notYetInvoicedSum = BigDecimal.ZERO, periodEnd = null,
        invoices = invoices,
    )

    private fun input(
        entries: List<Entry>,
        positions: List<Position>,
        today: LocalDate,
        begin: LocalDate? = null,
        end: LocalDate? = null,
        schedules: List<Schedule> = emptyList(),
        forecast: Map<LocalDate, BigDecimal> = emptyMap(),
        taskMillis: Long = entries.sumOf { it.millis },
    ) = OrderDashboardBuilder.Input(
        entries = entries, positions = positions, schedules = schedules, forecast = forecast, periodBegin = begin,
        periodEnd = end, commissionedNetSum = positions.sumOf { it.commissionedNetSum },
        invoicedSum = positions.sumOf { it.invoicedSum }, notYetInvoicedSum = BigDecimal.ZERO,
        taskMillis = taskMillis, today = today,
    )

    @Test
    fun `hours of a shared pool against its budget, an unmeasurable position counting its invoices`() {
        val result = builder.build(
            input(
                entries = listOf(Entry(1, 10, null, day(1, 10), 8 * hour), Entry(2, 10, null, day(2, 3), 8 * hour)),
                positions = listOf(
                    position(1, 10, 2, 1000),
                    position(2, 10, 2, 1000),
                    position(3, null, null, 500, invoices = listOf(Invoice(day(2, 20), BigDecimal(200)))),
                ),
                today = day(2, 15),
                begin = day(1, 1),
                end = day(12, 31),
            )
        )
        assertEquals(Granularity.MONTH, result.hours.granularity)
        assertEquals(12, result.hours.periods.size)
        assertEquals(SubTaskGrouping.ORDER_POSITIONS, result.hours.subTaskGrouping)
        assertTrue(result.hours.tags.isEmpty() && result.hours.locations.isEmpty())
        assertEquals(32 * hour, result.budgetMillis)
        assertEquals(listOf(8 * hour, 16 * hour, null), result.cumulativeMillis.take(3))
        // Per position of the pool: 1000 × 8 h / 32 h in January, × 16 h / 32 h in February; position 3: invoiced.
        assertEquals(listOf(money(500), money(1200), null), result.performance.take(3))
        assertEquals(listOf(money(0), money(200), null), result.invoiced.take(3))
        assertEquals(money(1200), result.performedSum)
        assertEquals(money(2000), result.measurableNetSum)
        assertEquals(32 * hour * 31 / 365, result.idealMillis!![0])
        assertEquals(32 * hour, result.idealMillis!!.last())
        assertEquals(12, result.elapsedPercent) // 46 of 365 days.
        assertEquals(money(200), result.months[1].invoiced)
        assertNull(result.scheduled)
        assertTrue(result.hoursComplete)
        val first = result.positions[0]
        assertEquals(listOf<Short>(2), first.sharedWith)
        assertEquals(16 * hour, first.bookedMillis)
        assertEquals(32 * hour, first.budgetMillis)
        assertEquals(money(500), first.performedSum)
        assertFalse(result.positions[2].measurable)
    }

    @Test
    fun `capped performance, closed and lost positions, payment schedule and forecast`() {
        val result = builder.build(
            input(
                entries = listOf(Entry(1, 10, null, day(1, 5), 16 * hour), Entry(1, 20, null, day(3, 5), hour)),
                positions = listOf(
                    position(1, 10, 1, 800),
                    position(2, 20, 10, 1000, closed = true),
                    position(3, 10, 5, 999, commissioned = false),
                ),
                today = day(6, 15),
                schedules = listOf(Schedule(day(4, 1), BigDecimal(300)), Schedule(null, BigDecimal(100))),
                forecast = mapOf(day(7, 1) to BigDecimal(400)),
                taskMillis = 20 * hour,
            )
        )
        // The axis: from the first booking (January) to the end of the forecast month (July).
        assertEquals(Granularity.MONTH, result.hours.granularity)
        assertEquals(7, result.hours.periods.size)
        // Position 1 is over its 8 h (capped at its value), position 2 closed from its last booking in March; the
        // rejected (not commissioned) position 3 adds neither budget nor value.
        assertEquals(88 * hour, result.budgetMillis)
        assertEquals(8 * hour, result.positions[0].budgetMillis)
        assertEquals(
            listOf(money(800), money(800), money(1800), money(1800), money(1800), money(1800), null),
            result.performance,
        )
        assertEquals(listOf(money(0), money(0), money(0), money(300), money(300), money(300), money(300)), result.scheduled)
        assertEquals(money(100), result.unscheduledSum)
        assertEquals(money(400), result.months[6].forecast)
        assertNull(result.idealMillis)
        assertNull(result.elapsedPercent)
        assertFalse(result.hoursComplete) // 17 of 20 h visible.
    }

    @Test
    fun `bookings dated after today still count`() {
        val result = builder.build(
            input(
                entries = listOf(Entry(1, 10, null, day(8, 3), 4 * hour)),
                positions = listOf(position(1, 10, 1, 800)),
                today = day(1, 15),
                begin = day(1, 1),
                end = day(12, 31),
            )
        )
        // The series run up to August, the month of the booking, not only up to today's January.
        assertEquals(4 * hour, result.cumulativeMillis[7])
        assertNull(result.cumulativeMillis[8])
        assertEquals(money(400), result.performedSum)
    }

    @Test
    fun `only commissioned person days are the budget, the forecast only from all sheets`() {
        fun build(taskMillis: Long) = builder.build(
            input(
                entries = listOf(Entry(1, 10, null, day(6, 1), 8 * hour), Entry(1, 10, null, day(6, 10), 8 * hour)),
                positions = listOf(position(1, 10, 4, 1000), position(2, 10, 4, 500, commissioned = false)),
                today = day(6, 14),
                begin = day(1, 1),
                end = day(12, 31),
                taskMillis = taskMillis,
            )
        )
        val complete = build(16 * hour)
        // The offered position 2 adds nothing: position 1 has booked half of its 32 h.
        assertEquals(32 * hour, complete.budgetMillis)
        assertEquals(money(500), complete.positions[0].performedSum)
        // 16 h left at 16 h in the last 28 days: in 28 days.
        assertEquals(day(6, 14).plusDays(28), complete.forecastDay)
        // A part of the sheets only: no forecast from them.
        val partial = build(40 * hour)
        assertFalse(partial.hoursComplete)
        assertNull(partial.forecastDay)
    }

    @Test
    fun `a date far off doesn't stretch the axis`() {
        val result = builder.build(
            input(
                entries = emptyList(),
                positions = listOf(position(1, 10, 1, 100)),
                today = day(6, 1),
                begin = day(1, 1),
                end = day(12, 31),
                schedules = listOf(Schedule(LocalDate.of(2326, 1, 1), BigDecimal(100))),
            )
        )
        assertEquals(12, result.hours.periods.size)
    }

    @Test
    fun `an order without any data`() {
        val result = builder.build(input(emptyList(), emptyList(), today = day(6, 1)))
        assertTrue(result.hours.periods.isEmpty())
        assertNull(result.budgetMillis)
        assertNull(result.forecastDay)
        assertEquals(money(0), result.performedSum)
    }
}
