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

import org.projectforge.rest.timesheet.TimesheetDashboard.Granularity
import org.projectforge.rest.timesheet.TimesheetDashboard.Group
import org.projectforge.rest.timesheet.TimesheetDashboard.Period
import org.projectforge.rest.timesheet.TimesheetDashboard.SubTaskGrouping
import org.projectforge.rest.timesheet.TimesheetDashboard.UserRow
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * Aggregates the time sheets of a filtered list into a [TimesheetDashboard]. Pure: what it needs of the caches
 * (names, the sub task of a task, the cost type of a cost unit, the week start and label) comes through
 * [Resolver], so it is tested without a database (see `TimesheetEntityRest.dashboard` for the real one).
 */
class TimesheetDashboardBuilder(private val resolver: Resolver) {
    /**
     * One time sheet, reduced to what is aggregated, or several of them summed up beforehand (same person, task, cost
     * unit and day: [count] sheets, see `OrderDashboardService`).
     */
    class Entry(
        val userId: Long,
        val taskId: Long?,
        val kost2Id: Long?,
        /** The day of its start, in the user's time zone. */
        val day: LocalDate,
        val millis: Long,
        val tag: String? = null,
        val location: String? = null,
        /** The number of time sheets this entry stands for. */
        val count: Int = 1,
    )

    /** The group of the sub-task chart a sheet belongs to. */
    class GroupKey(
        val id: Long?,
        val name: String,
        val direct: Boolean = false,
        val taskId: Long? = null,
    )

    interface Resolver {
        fun userName(userId: Long): String

        /** The group of [entry] in the sub-task chart, by [grouping]. */
        fun group(entry: Entry, grouping: SubTaskGrouping): GroupKey

        /** The cost type of a cost unit as shown ("02 Development"), null without one. */
        fun costType(kost2Id: Long?): String?

        /** The first day of the week [day] belongs to. */
        fun weekStart(day: LocalDate): LocalDate

        /** The label of a week starting at [start] ("KW 49"). */
        fun weekLabel(start: LocalDate): String
    }

    /**
     * @param span Days the time axis (periods, months, granularity) covers beside the booking days, e.g. an order's
     *   period of performance and invoice dates, so further series can share the axis. [TimesheetDashboard.firstDay]
     *   and [TimesheetDashboard.lastDay] stay the booking days.
     */
    fun build(
        entries: List<Entry>,
        grouping: SubTaskGrouping,
        truncated: Boolean = false,
        span: ClosedRange<LocalDate>? = null,
    ): TimesheetDashboard {
        val totalMillis = entries.sumOf { it.millis }
        val firstDay = entries.minOfOrNull { it.day }
        val lastDay = entries.maxOfOrNull { it.day }
        val axisFirst = listOfNotNull(firstDay, span?.start).minOrNull()
        val axisLast = listOfNotNull(lastDay, span?.endInclusive).maxOrNull()
        val granularity = granularity(axisFirst, axisLast)
        val periods = periods(axisFirst, axisLast, granularity)
        val months = periods(axisFirst, axisLast, Granularity.MONTH)
        val periodIndex = periods.withIndex().associate { (index, period) -> period.start to index }
        val monthIndex = months.withIndex().associate { (index, period) -> period.start to index }

        // The sub-task groups, the most booked first; beyond MAX_GROUPS one "others" group.
        val groupOf = entries.associateWith { resolver.group(it, grouping) }
        val groupKeys = groupOf.values.distinctBy { it.id to it.name }.associateBy { it.id to it.name }
        val groupMillis = entries.groupBy { groupOf.getValue(it).let { key -> key.id to key.name } }
            .mapValues { (_, list) -> list.sumOf { it.millis } }
        val sortedGroups = groupMillis.entries.sortedByDescending { it.value }.map { it.key }
        val shownGroups = if (sortedGroups.size > MAX_GROUPS) sortedGroups.take(MAX_GROUPS - 1) else sortedGroups
        val groupIndex = shownGroups.withIndex().associate { (index, key) -> key to index }
        val othersIndex = if (sortedGroups.size > shownGroups.size) shownGroups.size else null
        fun subTaskIndex(entry: Entry): Int {
            val key = groupOf.getValue(entry).let { it.id to it.name }
            return groupIndex[key] ?: othersIndex!!
        }
        val subTasks = shownGroups.map { key ->
            val groupKey = groupKeys.getValue(key)
            Group(groupKey.id, groupKey.name, groupMillis.getValue(key), direct = groupKey.direct, taskId = groupKey.taskId)
        }.toMutableList()
        if (othersIndex != null) {
            val shownMillis = subTasks.sumOf { it.millis }
            subTasks.add(Group(null, "", totalMillis - shownMillis, others = true))
        }

        val users = entries.groupBy { it.userId }.map { (userId, list) ->
            val byPeriod = LongArray(periods.size)
            val byMonth = LongArray(months.size)
            val bySubTask = LongArray(subTasks.size)
            list.forEach { entry ->
                byPeriod[periodIndex.getValue(periodStart(entry.day, granularity))] += entry.millis
                byMonth[monthIndex.getValue(periodStart(entry.day, Granularity.MONTH))] += entry.millis
                bySubTask[subTaskIndex(entry)] += entry.millis
            }
            UserRow(
                userId,
                resolver.userName(userId),
                list.sumOf { it.millis },
                byPeriod.toList(),
                byMonth.toList(),
                bySubTask.toList(),
            )
        }.sortedWith(compareByDescending<UserRow> { it.millis }.thenBy { it.name })

        val personDays = entries.map { it.userId to it.day }.distinct().size
        return TimesheetDashboard(
            totalMillis = totalMillis,
            count = entries.sumOf { it.count },
            userCount = users.size,
            firstDay = firstDay,
            lastDay = lastDay,
            avgMillisPerPersonDay = if (personDays > 0) totalMillis / personDays else 0,
            granularity = granularity,
            periods = periods,
            months = months,
            users = users,
            subTaskGrouping = grouping,
            subTasks = subTasks,
            costTypes = distribution(entries) { resolver.costType(it.kost2Id) },
            tags = distribution(entries) { it.tag?.trim() ?: "" },
            locations = distribution(entries) { it.location?.trim() ?: "" },
            truncated = truncated,
        )
    }

    /** The day of the given period kind [day] lies in. */
    internal fun periodStart(day: LocalDate, granularity: Granularity): LocalDate {
        return when (granularity) {
            Granularity.DAY -> day
            Granularity.WEEK -> resolver.weekStart(day)
            Granularity.MONTH -> day.withDayOfMonth(1)
        }
    }

    private fun periods(first: LocalDate?, last: LocalDate?, granularity: Granularity): List<Period> {
        if (first == null || last == null) {
            return emptyList()
        }
        val result = mutableListOf<Period>()
        var start = periodStart(first, granularity)
        val end = periodStart(last, granularity)
        while (!start.isAfter(end)) {
            result.add(Period(start, if (granularity == Granularity.WEEK) resolver.weekLabel(start) else null))
            start = when (granularity) {
                Granularity.DAY -> start.plusDays(1)
                Granularity.WEEK -> start.plusWeeks(1)
                Granularity.MONTH -> start.plusMonths(1)
            }
        }
        return result
    }

    /**
     * Booked time per value of [valueOf], the most booked first, beyond [MAX_GROUPS] summed up as "others". Empty if
     * no sheet has a value (null), e.g. cost types without cost accounting; an empty string is a value ("none").
     */
    private fun distribution(entries: List<Entry>, valueOf: (Entry) -> String?): List<Group> {
        val byValue = mutableMapOf<String, Long>()
        entries.forEach { entry ->
            valueOf(entry)?.let { byValue.merge(it, entry.millis, Long::plus) }
        }
        if (byValue.isEmpty()) {
            return emptyList()
        }
        val sorted = byValue.entries.sortedWith(compareByDescending<Map.Entry<String, Long>> { it.value }.thenBy { it.key })
        if (sorted.size <= MAX_GROUPS) {
            return sorted.map { Group(null, it.key, it.value) }
        }
        val shown = sorted.take(MAX_GROUPS - 1).map { Group(null, it.key, it.value) }
        return shown + Group(null, "", sorted.drop(MAX_GROUPS - 1).sumOf { it.value }, others = true)
    }

    companion object {
        /** At most this many groups per chart, the last one summing up the rest. */
        const val MAX_GROUPS = 25

        /** The days the booking rate of the forecast is measured over. */
        const val FORECAST_RATE_DAYS = 28L

        /** Up to this span (in days) the periods are days, up to [MAX_WEEK_SPAN_DAYS] weeks, beyond it months. */
        const val MAX_DAY_SPAN_DAYS = 31L
        const val MAX_WEEK_SPAN_DAYS = 183L

        internal fun granularity(first: LocalDate?, last: LocalDate?): Granularity {
            if (first == null || last == null) {
                return Granularity.DAY
            }
            val days = ChronoUnit.DAYS.between(first, last) + 1
            return when {
                days <= MAX_DAY_SPAN_DAYS -> Granularity.DAY
                days <= MAX_WEEK_SPAN_DAYS -> Granularity.WEEK
                else -> Granularity.MONTH
            }
        }

        /**
         * The day the rest of a budget is used up at the booking rate of the last [FORECAST_RATE_DAYS] days up to
         * [today]: null if nothing is left of it (already used up), or nothing was booked in that time.
         *
         * @param millisByDay The booked time per day.
         * @param remainingMillis What is left of the budget.
         */
        fun forecastDay(millisByDay: Map<LocalDate, Long>, remainingMillis: Long, today: LocalDate): LocalDate? {
            if (remainingMillis <= 0) {
                return null
            }
            val from = today.minusDays(FORECAST_RATE_DAYS - 1)
            val recentMillis = millisByDay.filterKeys { !it.isBefore(from) && !it.isAfter(today) }.values.sum()
            if (recentMillis <= 0) {
                return null
            }
            // Calendar days, as the rate is measured over calendar days too (weekends included).
            val days = Math.ceilDiv(remainingMillis * FORECAST_RATE_DAYS, recentMillis)
            return today.plusDays(days)
        }

        /**
         * Whether the filtered sheets are (nearly) all of the task: the filtered time is at least 99.5 % of the task's.
         * Tolerant, as the task tree's sums are cached.
         */
        fun isComplete(filteredMillis: Long, taskMillis: Long): Boolean {
            if (taskMillis <= 0) {
                return filteredMillis <= 0
            }
            return filteredMillis * 1000 >= taskMillis * 995
        }
    }
}
