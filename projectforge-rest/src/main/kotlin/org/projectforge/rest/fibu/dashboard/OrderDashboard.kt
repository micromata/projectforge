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

import org.projectforge.rest.timesheet.TimesheetDashboard
import java.math.BigDecimal
import java.time.LocalDate

/**
 * The statistics tab of a single order: the hours booked on the structure elements of its positions against the
 * ordered person days, the performance status in money against what was invoiced and scheduled, and the invoicing per
 * month. No costs: the accounting records can't be split per structure element.
 *
 * Every series is aligned with [hours]'s periods (`hours.periods`), every month list with `hours.months`; the axis
 * covers the bookings, the period of performance, the invoices, the payment schedule and the forecast.
 * Only the time sheets the user may see are counted (each row checked, as in the time sheet list).
 */
data class OrderDashboard(
    /**
     * The booked hours by person, period and position ([TimesheetDashboard.SubTaskGrouping.ORDER_POSITIONS]); no tags
     * and locations (always empty).
     */
    val hours: TimesheetDashboard,
    /** Whether the visible sheets are (nearly) all of the positions' structure elements. */
    val hoursComplete: Boolean,
    /** The person days of the commissioned positions with a structure element, as millis; null without any. */
    val budgetMillis: Long?,
    /** Person days of commissioned positions without a structure element: not measurable by hours. */
    val personDaysWithoutTask: BigDecimal,
    /**
     * The booked millis up to and including each period; null after today (or after the last booking or invoice, if
     * dated later), as [performance] and [invoiced].
     */
    val cumulativeMillis: List<Long?>,
    /** The budget spread linearly over the period of performance; null without the period or a budget. */
    val idealMillis: List<Long?>?,
    /**
     * The day the budget is used up at the recent booking rate, see TimesheetDashboardBuilder.forecastDay. Null
     * unless [hoursComplete].
     */
    val forecastDay: LocalDate?,
    val periodOfPerformanceBegin: LocalDate?,
    val periodOfPerformanceEnd: LocalDate?,
    /** How much of the period of performance has passed today, 0..100; null without the period. */
    val elapsedPercent: Int?,
    val commissionedNetSum: BigDecimal,
    val invoicedSum: BigDecimal,
    val notYetInvoicedSum: BigDecimal,
    /** The performance status today, see [performance]. */
    val performedSum: BigDecimal,
    /** The part of [commissionedNetSum] whose performance is measured by hours (positions with task and person days). */
    val measurableNetSum: BigDecimal,
    /**
     * The performance status up to each period, cumulative: per position its commissioned value × booked / ordered
     * hours of its structure element (at most 1); a closed position is fully performed; a position that can't be
     * measured counts as performed what was invoiced on it. Null after today.
     */
    val performance: List<BigDecimal?>,
    /** Invoiced up to each period (by invoice date); null after today. */
    val invoiced: List<BigDecimal?>,
    /** The payment schedule up to each period (by schedule date); null without dated schedule entries. */
    val scheduled: List<BigDecimal>?,
    /** The sum of the schedule entries without a date. */
    val unscheduledSum: BigDecimal,
    /** Invoiced and forecast to be invoiced per month, aligned with `hours.months`. */
    val months: List<MonthAmounts>,
    val positions: List<PositionRow>,
) {
    class MonthAmounts(val invoiced: BigDecimal, val forecast: BigDecimal)

    class PositionRow(
        val id: Long,
        val number: Short?,
        val title: String?,
        /** The translated status. */
        val status: String,
        val taskId: Long?,
        val taskTitle: String?,
        val personDays: BigDecimal?,
        /** The booked millis of the structure element (and its sub-elements not carrying positions of their own). */
        val bookedMillis: Long,
        /** The ordered millis of all positions on the same structure element. */
        val budgetMillis: Long?,
        /** The numbers of the other positions on the same structure element. */
        val sharedWith: List<Short>,
        val netSum: BigDecimal,
        val commissionedNetSum: BigDecimal,
        val invoicedSum: BigDecimal,
        val notYetInvoicedSum: BigDecimal,
        val performedSum: BigDecimal,
        /** Whether the performance status is measured by hours (structure element and person days). */
        val measurable: Boolean,
    )
}
