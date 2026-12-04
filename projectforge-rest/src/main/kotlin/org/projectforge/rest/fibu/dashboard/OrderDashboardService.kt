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

import org.projectforge.business.PfCaches
import org.projectforge.business.fibu.AuftragDO
import org.projectforge.business.fibu.AuftragsCache
import org.projectforge.business.fibu.AuftragsOrderState
import org.projectforge.business.fibu.AuftragsStatus
import org.projectforge.business.fibu.ForecastOrderAnalysis
import org.projectforge.business.fibu.OrderPositionInfo
import org.projectforge.business.fibu.RechnungCache
import org.projectforge.business.fibu.kost.KostCache
import org.projectforge.business.task.TaskTree
import org.projectforge.business.timesheet.TimesheetDao
import org.projectforge.framework.i18n.translate
import org.projectforge.framework.persistence.user.api.ThreadLocalUserContext
import org.projectforge.framework.time.PFDay
import org.projectforge.rest.timesheet.TimesheetDashboard
import org.projectforge.rest.timesheet.TimesheetDashboardBuilder
import org.projectforge.rest.timesheet.TimesheetDashboardResolver
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.stereotype.Service
import java.math.BigDecimal
import java.time.LocalDate

/**
 * Collects what the [OrderDashboard] of an order is built of ([OrderDashboardBuilder]): its positions with their
 * invoices, the payment schedule, the forecast and the time sheets booked on the positions' structure elements.
 *
 * The order must have been read with access check by the caller (`AuftragDao.find`); the time sheets are checked
 * here row by row ([TimesheetDao.hasUserSelectAccess]), as in the time sheet list. Stateless.
 */
@Service
class OrderDashboardService {
    @Autowired
    private lateinit var auftragsCache: AuftragsCache

    @Autowired
    private lateinit var caches: PfCaches

    @Autowired
    private lateinit var forecastOrderAnalysis: ForecastOrderAnalysis

    @Autowired
    private lateinit var kostCache: KostCache

    @Autowired
    private lateinit var rechnungCache: RechnungCache

    @Autowired
    private lateinit var taskTree: TaskTree

    @Autowired
    private lateinit var timesheetDao: TimesheetDao

    fun build(order: AuftragDO): OrderDashboard {
        val info = auftragsCache.getOrderInfo(order)
        val positions = info.infoPositions.orEmpty().filter { !it.deleted }.sortedBy { it.number }
        // The pools: the structure elements of the positions (existing, not deleted). Not of rejected or replaced
        // positions: they would take the sheets of their structure element away from a commissioned position above.
        val poolTaskIds = positions.filter { it.status.orderState != AuftragsOrderState.LOST }.mapNotNull { it.taskId }
            .filter { taskTree.getTaskNodeById(it)?.isDeleted == false }.toSet()
        val poolOf = poolOf(poolTaskIds)
        val entries = entries(poolOf)
        // The pools not below another one: their sub trees together are all the pools cover.
        val taskMillis = poolTaskIds.filter { id -> ancestors(id).none { it in poolTaskIds } }
            .sumOf { (taskTree.getTaskNodeById(it)?.getDuration(taskTree, true) ?: 0L) * 1000 }
        val (begin, end) = info.effectivePeriodOfPerformance()
        val input = OrderDashboardBuilder.Input(
            entries = entries,
            positions = positions.map { position(it, info.status, info.positionPeriodEnd(it), poolTaskIds) },
            schedules = info.paymentScheduleEntries.orEmpty().filter { it.valid }
                .map { OrderDashboardBuilder.Schedule(it.scheduleDate, it.amount!!) },
            forecast = forecast(order.id),
            periodBegin = begin,
            periodEnd = end,
            commissionedNetSum = info.commissionedNetSum,
            invoicedSum = info.invoicedSum,
            notYetInvoicedSum = info.notYetInvoicedSum,
            taskMillis = taskMillis,
            today = PFDay.now().localDate,
        )
        return OrderDashboardBuilder(resolver(positions, poolTaskIds)).build(input)
    }

    /**
     * The visible time sheets of the pools' sub trees, summed up per pool, person, cost unit and day while they are
     * read (page by page, see [TimesheetDao.forEachSheetOfTasks]): a position on a large project doesn't hold all of
     * its sheets in memory. The access is checked once per task and owner ([TimesheetDao.hasUserSelectAccess]), as it
     * depends on nothing else.
     */
    private fun entries(poolOf: Map<Long, Long>): List<TimesheetDashboardBuilder.Entry> {
        val user = ThreadLocalUserContext.loggedInUser!!
        val access = mutableMapOf<Pair<Long, Long>, Boolean>()
        val sums = mutableMapOf<SumKey, LongArray>() // millis, count
        timesheetDao.forEachSheetOfTasks(poolOf.keys) { sheet ->
            val taskId = sheet.taskId ?: return@forEachSheetOfTasks
            val ownerId = sheet.userId ?: return@forEachSheetOfTasks
            val start = sheet.startTime ?: return@forEachSheetOfTasks
            val pool = poolOf[taskId] ?: return@forEachSheetOfTasks
            if (!access.getOrPut(taskId to ownerId) { timesheetDao.hasUserSelectAccess(user, taskId, ownerId) }) {
                return@forEachSheetOfTasks
            }
            val sum = sums.getOrPut(SumKey(pool, ownerId, sheet.kost2Id, PFDay.from(start).localDate)) { LongArray(2) }
            sum[0] += sheet.duration
            sum[1]++
        }
        return sums.map { (key, sum) ->
            TimesheetDashboardBuilder.Entry(
                userId = key.userId,
                taskId = key.pool,
                kost2Id = key.kost2Id,
                day = key.day,
                millis = sum[0],
                count = sum[1].toInt(),
            )
        }
    }

    private data class SumKey(val pool: Long, val userId: Long, val kost2Id: Long?, val day: LocalDate)

    /** Every task below the pools (and the pools themselves) by the pool it counts for: the nearest one upwards. */
    private fun poolOf(poolTaskIds: Set<Long>): Map<Long, Long> {
        val result = mutableMapOf<Long, Long>()
        poolTaskIds.forEach { pool ->
            taskTree.getDescendantTaskIds(pool, true).filterNotNull().forEach { taskId ->
                if (taskId !in result) {
                    result[taskId] = (listOf(taskId) + ancestors(taskId)).first { it in poolTaskIds }
                }
            }
        }
        return result
    }

    /** The ancestors of a task, the parent first. */
    private fun ancestors(taskId: Long): List<Long> {
        val result = mutableListOf<Long>()
        var node = taskTree.getTaskNodeById(taskId)?.parent
        while (node != null && result.size < MAX_DEPTH) {
            node.id?.let { result.add(it) }
            node = node.parent
        }
        return result
    }

    private fun position(
        pos: OrderPositionInfo,
        orderStatus: AuftragsStatus,
        periodEnd: LocalDate?,
        poolTaskIds: Set<Long>,
    ): OrderDashboardBuilder.Position {
        val pool = pos.taskId?.takeIf { it in poolTaskIds }
        val invoices = rechnungCache.getRechnungsPosInfosByAuftragsPositionId(pos.id).orEmpty()
            .filter { it.isInvoiced }
            .mapNotNull { invoice ->
                invoice.rechnungInfo?.date?.let { OrderDashboardBuilder.Invoice(it, invoice.netSum) }
            }
        val commissioned = pos.status.orderState == AuftragsOrderState.COMMISSIONED
        return OrderDashboardBuilder.Position(
            id = pos.id!!,
            number = pos.number,
            title = pos.titel,
            statusLabel = translate(pos.status.i18nKey),
            commissioned = commissioned,
            closed = pos.status == AuftragsStatus.ABGESCHLOSSEN ||
                    (orderStatus == AuftragsStatus.ABGESCHLOSSEN && commissioned),
            poolTaskId = pool,
            taskTitle = pool?.let { taskTree.getTaskById(it)?.title },
            personDays = pos.personDays,
            netSum = pos.netSum,
            commissionedNetSum = pos.commissionedNetSum,
            invoicedSum = pos.invoicedSum,
            notYetInvoicedSum = pos.notYetInvoiced,
            periodEnd = periodEnd,
            invoices = invoices,
        )
    }

    /** To be invoiced per month by the forecast analysis (which reads the order with access check again). */
    private fun forecast(orderId: Long?): Map<LocalDate, BigDecimal> {
        val result = mutableMapOf<LocalDate, BigDecimal>()
        forecastOrderAnalysis.exportOrderAnalysis(orderId)?.forEach { position ->
            position.months.forEach { month ->
                if (month.toBeInvoicedSum.signum() != 0) {
                    result.merge(month.date.beginOfMonth.localDate, month.toBeInvoicedSum, BigDecimal::add)
                }
            }
        }
        return result
    }

    /** The persons, cost types and weeks from the caches; a pool is labelled by its positions and its task. */
    private fun resolver(positions: List<OrderPositionInfo>, poolTaskIds: Set<Long>): TimesheetDashboardBuilder.Resolver {
        val labels = poolTaskIds.associateWith { pool ->
            val numbers = positions.filter { it.taskId == pool }.mapNotNull { it.number }.joinToString(", ") { "#$it" }
            "$numbers: ${taskTree.getTaskById(pool)?.title ?: ""}"
        }
        return object : TimesheetDashboardResolver(caches, kostCache) {
            override fun group(
                entry: TimesheetDashboardBuilder.Entry,
                grouping: TimesheetDashboard.SubTaskGrouping,
            ): TimesheetDashboardBuilder.GroupKey {
                return TimesheetDashboardBuilder.GroupKey(entry.taskId, labels[entry.taskId] ?: "", taskId = entry.taskId)
            }
        }
    }

    companion object {
        /** Guard against a cyclic task tree. */
        private const val MAX_DEPTH = 100
    }
}
