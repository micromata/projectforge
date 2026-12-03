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

import org.projectforge.rest.task.Consumption
import java.time.LocalDate

/**
 * The statistics view of the time sheet list: the filtered sheets aggregated by person, period, sub task, cost type,
 * tag and location (see [TimesheetDashboardBuilder], `TimesheetEntityRest.dashboard`). All durations in millis; the
 * client formats them.
 */
data class TimesheetDashboard(
    val totalMillis: Long,
    /** Number of time sheets. */
    val count: Int,
    /** Number of distinct persons. */
    val userCount: Int,
    /** Day of the first and the last booking (start of the sheet, in the user's time zone). */
    val firstDay: LocalDate?,
    val lastDay: LocalDate?,
    /** Average booked time per person and booked day (sum / number of distinct person-days). */
    val avgMillisPerPersonDay: Long,
    /** The step of [periods], chosen by the span from [firstDay] to [lastDay]. */
    val granularity: Granularity,
    /** The periods from the first to the last booking, without gaps. */
    val periods: List<Period>,
    /** The months from the first to the last booking, without gaps (the person × month matrix). */
    val months: List<Period>,
    /** All persons, the most booked first; their per-period values aligned with [periods], [months], [subTasks]. */
    val users: List<UserRow>,
    /** What [subTasks] groups by. */
    val subTaskGrouping: SubTaskGrouping,
    /** The most booked groups of [subTaskGrouping] (at most [TimesheetDashboardBuilder.MAX_GROUPS], the rest summed up). */
    val subTasks: List<Group>,
    /** Booked time per cost type (Kost2-Art); empty if cost accounting isn't configured. */
    val costTypes: List<Group>,
    val tags: List<Group>,
    val locations: List<Group>,
    /** Budget of the filtered task, only if the filter has a task the user may see. */
    val budget: Budget? = null,
    /** The list hit its row cap: the figures are over an incomplete result. */
    val truncated: Boolean = false,
) {
    enum class Granularity { DAY, WEEK, MONTH }

    enum class SubTaskGrouping {
        /** The direct children of the filtered task. */
        SUB_TASKS,

        /** The projects of the cost units (no task filtered). */
        PROJECTS,

        /** The booked tasks themselves (no task filtered, no cost units). */
        TASKS,

        /** The positions of an order (by their structure elements), see `OrderDashboard`. */
        ORDER_POSITIONS,
    }

    /**
     * One period of a series: its first day and, for a week, its label ("KW 49"); days and months the client
     * labels from [start] in the user's language.
     */
    class Period(val start: LocalDate, val label: String? = null)

    class UserRow(
        val id: Long,
        val name: String,
        val millis: Long,
        val byPeriod: List<Long>,
        val byMonth: List<Long>,
        val bySubTask: List<Long>,
    )

    class Group(
        /** Id of the task or project, null for "others" and for a value without one. */
        val id: Long?,
        val name: String,
        val millis: Long,
        /** The time sheets booked directly on the filtered task, not on one of its children. */
        val direct: Boolean = false,
        /** The sum of all groups beyond the most booked ones. */
        val others: Boolean = false,
        /** The task this group opens in the list (sub tasks and tasks), null if there is none. */
        val taskId: Long? = null,
    )

    class Budget(
        /** The consumption of the task as the task tree shows it: all its time sheets, not only the filtered. */
        val consumption: Consumption?,
        /** The budget in millis (person days × hours per working day), null if the task has none. */
        val budgetMillis: Long?,
        /** All time sheets booked on the task and its sub tasks. */
        val taskMillis: Long,
        /**
         * The filtered sheets are (nearly) all of the task: only then are the burn-up and the forecast of the filtered
         * sheets those of the budget.
         */
        val complete: Boolean,
        /** At the booking rate of the last four weeks, the day the budget is used up; null if not foreseeable. */
        val forecastDay: LocalDate? = null,
    )
}
