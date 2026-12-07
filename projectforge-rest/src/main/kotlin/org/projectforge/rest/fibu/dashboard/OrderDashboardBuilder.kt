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

import org.projectforge.framework.time.DateHelper
import org.projectforge.rest.timesheet.TimesheetDashboard.Granularity
import org.projectforge.rest.timesheet.TimesheetDashboard.SubTaskGrouping
import org.projectforge.rest.timesheet.TimesheetDashboardBuilder
import org.projectforge.rest.timesheet.TimesheetDashboardBuilder.Entry
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * Builds the [OrderDashboard] of an order. Pure: the service collects the order, its positions, invoices, payment
 * schedule, forecast and the visible time sheets ([Input]); the names come through the [resolver] (whose `group`
 * maps a pool's task id to its label), so it is tested without a database.
 *
 * The time sheets come as [Entry]s whose `taskId` is already the *pool* they count for: the structure element of the
 * nearest position upwards (see `OrderDashboardService`), so a sheet counts once even if one position's element lies
 * below another's.
 */
class OrderDashboardBuilder(private val resolver: TimesheetDashboardBuilder.Resolver) {
    class Invoice(val date: LocalDate, val netSum: BigDecimal)

    class Position(
        val id: Long,
        val number: Short?,
        val title: String?,
        val statusLabel: String,
        /** Commissioned (or closed or escalated): only these count towards the budget of ordered person days. */
        val commissioned: Boolean,
        /** Closed (the position, or the order with the position commissioned): fully performed. */
        val closed: Boolean,
        /** The structure element its hours are measured on (its pool), null without one. */
        val poolTaskId: Long?,
        val taskTitle: String?,
        val personDays: BigDecimal?,
        val netSum: BigDecimal,
        val commissionedNetSum: BigDecimal,
        val invoicedSum: BigDecimal,
        val notYetInvoicedSum: BigDecimal,
        /** The end of its (effective) period of performance. */
        val periodEnd: LocalDate?,
        /** Its invoice positions that count as invoiced. */
        val invoices: List<Invoice>,
    )

    class Schedule(val date: LocalDate?, val amount: BigDecimal)

    class Input(
        /** The visible time sheets, `taskId` being the pool's task. */
        val entries: List<Entry>,
        val positions: List<Position>,
        /** The valid payment schedule entries. */
        val schedules: List<Schedule>,
        /** To be invoiced per month (first day of the month), as forecast. */
        val forecast: Map<LocalDate, BigDecimal>,
        val periodBegin: LocalDate?,
        val periodEnd: LocalDate?,
        val commissionedNetSum: BigDecimal,
        val invoicedSum: BigDecimal,
        val notYetInvoicedSum: BigDecimal,
        /** All millis booked on the pools (the task tree's sums), to tell whether [entries] are complete. */
        val taskMillis: Long,
        val today: LocalDate,
    )

    fun build(input: Input): OrderDashboard {
        val sheetBuilder = TimesheetDashboardBuilder(resolver)
        // Without tags and locations: the entries are summed up per pool, person, cost unit and day, so they carry
        // neither (see OrderDashboardService.entries); one "none" group of all hours would mislead.
        val hours = sheetBuilder.build(input.entries, SubTaskGrouping.ORDER_POSITIONS, span = span(input))
            .copy(tags = emptyList(), locations = emptyList())
        val periods = hours.periods
        val ends = periods.map { periodEnd(it.start, hours.granularity) }
        val periodIndex = periods.withIndex().associate { (index, period) -> period.start to index }
        fun indexOf(day: LocalDate): Int = periodIndex.getValue(sheetBuilder.periodStart(day, hours.granularity))
        // The series end today, or with the last booking or invoice if one is dated later (they are facts already).
        val lastFact = (input.entries.map { it.day } + input.positions.flatMap { p -> p.invoices.map { it.date } } +
                input.today).max()
        val nowIndex = periods.indexOfLast { !it.start.isAfter(lastFact) }
        fun <T> untilNow(values: List<T>): List<T?> = values.mapIndexed { i, v -> if (i <= nowIndex) v else null }

        // Booked millis per pool and period, cumulated.
        val byPool = input.entries.groupBy { it.taskId }.mapValues { (_, list) ->
            val perPeriod = LongArray(periods.size)
            list.forEach { perPeriod[indexOf(it.day)] += it.millis }
            cumulate(perPeriod.toList())
        }
        val lastBookingIndex = input.entries.groupBy { it.taskId }
            .mapValues { (_, list) -> indexOf(list.maxOf { it.day }) }
        val total = periods.indices.map { i -> byPool.values.sumOf { it[i] } }

        fun budgetOf(position: Position): Long? = position.personDays
            ?.takeIf { position.commissioned && position.poolTaskId != null && it.signum() > 0 }
            ?.multiply(DateHelper.MILLIS_PER_WORKING_DAY)?.toLong()
        val poolBudget = input.positions.groupBy { it.poolTaskId }
            .mapValues { (_, list) -> list.sumOf { budgetOf(it) ?: 0L } }
        val budgetMillis = input.positions.sumOf { budgetOf(it) ?: 0L }.takeIf { it > 0 }
        fun measurable(position: Position) = budgetOf(position) != null

        // The performance status per position and period, see OrderDashboard.performance.
        val performanceByPosition = input.positions.associate { position ->
            val value = position.commissionedNetSum
            val cumInvoiced = cumulativeAmounts(ends) { end -> position.invoices.filter { !it.date.isAfter(end) } }
            val pool = position.poolTaskId
            val fullFrom = when {
                !position.closed -> null
                pool != null && lastBookingIndex[pool] != null -> lastBookingIndex.getValue(pool)
                position.periodEnd != null -> ends.indexOfFirst { !it.isBefore(position.periodEnd) }
                    .let { if (it < 0) ends.lastIndex else it }
                else -> 0
            }
            position.id to periods.indices.map { i ->
                when {
                    fullFrom != null && i >= fullFrom -> value
                    measurable(position) -> {
                        val booked = byPool[pool]?.get(i) ?: 0L
                        val fraction = BigDecimal(booked).divide(BigDecimal(poolBudget.getValue(pool)), 6, RoundingMode.HALF_UP)
                        value.multiply(fraction.min(BigDecimal.ONE))
                    }
                    else -> cumInvoiced[i]
                }.money()
            }
        }
        val performance = periods.indices.map { i -> performanceByPosition.values.sumOf { it[i] }.money() }
        fun now(values: List<BigDecimal>) = if (nowIndex >= 0) values[nowIndex] else BigDecimal.ZERO.money()

        val allInvoices = input.positions.flatMap { it.invoices }
        val invoiced = cumulativeAmounts(ends) { end -> allInvoices.filter { !it.date.isAfter(end) } }
        val dated = input.schedules.filter { it.date != null }
        val scheduled = if (dated.isEmpty()) null else periods.indices.map { i ->
            dated.filter { !it.date!!.isAfter(ends[i]) }.sumOf { it.amount }.money()
        }

        val monthIndex = hours.months.withIndex().associate { (index, month) -> month.start to index }
        val monthInvoiced = Array(hours.months.size) { BigDecimal.ZERO }
        allInvoices.forEach { invoice ->
            monthIndex[invoice.date.withDayOfMonth(1)]?.let { monthInvoiced[it] += invoice.netSum }
        }
        val months = hours.months.mapIndexed { i, month ->
            OrderDashboard.MonthAmounts(monthInvoiced[i].money(), (input.forecast[month.start] ?: BigDecimal.ZERO).money())
        }

        val begin = input.periodBegin
        val end = input.periodEnd
        val periodDays = if (begin != null && end != null && !end.isBefore(begin)) {
            ChronoUnit.DAYS.between(begin, end) + 1
        } else null
        fun daysPassed(day: LocalDate): Long = (ChronoUnit.DAYS.between(begin, day) + 1).coerceIn(0, periodDays!!)
        val idealMillis = if (periodDays != null && budgetMillis != null) {
            ends.map { budgetMillis * daysPassed(it) / periodDays }
        } else null
        val millisByDay = input.entries.groupingBy { it.day }.fold(0L) { sum, entry -> sum + entry.millis }

        val positions = input.positions.map { position ->
            val pool = position.poolTaskId
            OrderDashboard.PositionRow(
                id = position.id,
                number = position.number,
                title = position.title,
                status = position.statusLabel,
                taskId = pool,
                taskTitle = position.taskTitle,
                personDays = position.personDays,
                bookedMillis = byPool[pool]?.lastOrNull() ?: 0L,
                budgetMillis = pool?.let { poolBudget[it] }?.takeIf { it > 0 },
                sharedWith = if (pool == null) emptyList() else input.positions
                    .filter { it.poolTaskId == pool && it.id != position.id }.mapNotNull { it.number },
                netSum = position.netSum.money(),
                commissionedNetSum = position.commissionedNetSum.money(),
                invoicedSum = position.invoicedSum.money(),
                notYetInvoicedSum = position.notYetInvoicedSum.money(),
                performedSum = now(performanceByPosition.getValue(position.id)),
                measurable = measurable(position),
            )
        }
        val hoursComplete = TimesheetDashboardBuilder.isComplete(hours.totalMillis, input.taskMillis)
        return OrderDashboard(
            hours = hours,
            hoursComplete = hoursComplete,
            budgetMillis = budgetMillis,
            personDaysWithoutTask = input.positions.filter { it.commissioned && it.poolTaskId == null }
                .sumOf { it.personDays ?: BigDecimal.ZERO },
            cumulativeMillis = untilNow(total),
            idealMillis = idealMillis,
            // Only from all sheets: the rate of a part of them says nothing about when the budget is used up.
            forecastDay = budgetMillis?.takeIf { hoursComplete }?.let {
                TimesheetDashboardBuilder.forecastDay(millisByDay, it - input.taskMillis, input.today)
            },
            periodOfPerformanceBegin = begin,
            periodOfPerformanceEnd = end,
            elapsedPercent = periodDays?.let { (100 * daysPassed(input.today) / it).toInt() },
            commissionedNetSum = input.commissionedNetSum.money(),
            invoicedSum = input.invoicedSum.money(),
            notYetInvoicedSum = input.notYetInvoicedSum.money(),
            performedSum = now(performance),
            measurableNetSum = input.positions.filter { measurable(it) }.sumOf { it.commissionedNetSum }.money(),
            performance = untilNow(performance),
            invoiced = untilNow(invoiced),
            scheduled = scheduled,
            unscheduledSum = input.schedules.filter { it.date == null }.sumOf { it.amount }.money(),
            months = months,
            positions = positions,
        )
    }

    /**
     * The days the time axis covers beside the bookings, see TimesheetDashboardBuilder.build. Bounded to
     * [MAX_SPAN_YEARS] around the period of performance (else the bookings, else today), so a mistyped date (a payment
     * schedule in 0205 or 2999) doesn't stretch the axis over centuries.
     */
    private fun span(input: Input): ClosedRange<LocalDate>? {
        val anchor = listOfNotNull(input.periodBegin, input.periodEnd).ifEmpty { input.entries.map { it.day } }
            .ifEmpty { listOf(input.today) }
        val window = anchor.min().minusYears(MAX_SPAN_YEARS)..anchor.max().plusYears(MAX_SPAN_YEARS)
        val days = (listOfNotNull(input.periodBegin, input.periodEnd) +
                input.positions.flatMap { position -> position.invoices.map { it.date } } +
                input.schedules.mapNotNull { it.date } +
                input.forecast.filterValues { it.signum() != 0 }.keys.flatMap { listOf(it, it.plusMonths(1).minusDays(1)) })
            .filter { it in window }
        val first = days.minOrNull() ?: return null
        return first..days.max()
    }

    private fun cumulativeAmounts(ends: List<LocalDate>, invoicesUntil: (LocalDate) -> List<Invoice>): List<BigDecimal> {
        return ends.map { end -> invoicesUntil(end).sumOf { it.netSum }.money() }
    }

    companion object {
        /** How far (in years) dates may lie from the period of performance and still widen the time axis. */
        const val MAX_SPAN_YEARS = 10L

        /** The last day of the period starting at [start]. */
        internal fun periodEnd(start: LocalDate, granularity: Granularity): LocalDate = when (granularity) {
            Granularity.DAY -> start
            Granularity.WEEK -> start.plusDays(6)
            Granularity.MONTH -> start.plusMonths(1).minusDays(1)
        }

        private fun cumulate(values: List<Long>): List<Long> {
            var sum = 0L
            return values.map { sum += it; sum }
        }

        private fun BigDecimal.money(): BigDecimal = setScale(2, RoundingMode.HALF_UP)
    }
}
