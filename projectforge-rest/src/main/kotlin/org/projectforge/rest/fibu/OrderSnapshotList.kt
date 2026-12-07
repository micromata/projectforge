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


package org.projectforge.rest.fibu

import io.github.oshai.kotlinlogging.KotlinLogging
import org.projectforge.business.fibu.AuftragDO
import org.projectforge.business.fibu.AuftragDao
import org.projectforge.business.fibu.AuftragFakturiertFilter
import org.projectforge.business.fibu.AuftragForecastPeriodFilter
import org.projectforge.business.fibu.orderbooksnapshots.OrderbookSnapshotsService
import org.projectforge.common.i18n.UserException
import org.projectforge.framework.persistence.api.QueryFilter
import org.projectforge.framework.persistence.api.impl.CustomResultFilter
import org.projectforge.framework.persistence.api.impl.DBPredicate
import org.projectforge.common.DateFormatType
import org.projectforge.framework.time.PFDayUtils
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.stereotype.Service
import java.time.LocalDate

private val log = KotlinLogging.logger {}

/**
 * The orders of the order book as they were on a past day (the "Stichtag" filter of the order book), read from the
 * daily order book snapshots ([OrderbookSnapshotsService]).
 *
 * The snapshot knows only part of an order (see `orderbooksnapshots/Order`), so only the criteria on that part can be
 * applied; [isSupported] says which. What a user may see is decided by the current order book (the same access check
 * as the normal list), as the snapshot itself has no contact persons to decide it by.
 */
@Service
class OrderSnapshotList {
    @Autowired
    private lateinit var snapshotsService: OrderbookSnapshotsService

    @Autowired
    private lateinit var auftragDao: AuftragDao

    private class Cached(val loadedAt: Long, val orders: List<AuftragDO>)

    // Access order: the least recently used day is removed first.
    private val cache = object : LinkedHashMap<LocalDate, Cached>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<LocalDate, Cached>?): Boolean = size > CACHE_MAX
    }

    /**
     * The day of the snapshot that shows the order book on [requested]: the newest one taken on that day or before.
     * @throws UserException if the order book was not stored that early.
     */
    fun resolveDay(requested: LocalDate): LocalDate {
        snapshotsService.findSnapshotDateOnOrBefore(requested)?.let { return it }
        val oldest = snapshotsService.findOldestSnapshotDate()
            ?: throw UserException("fibu.auftrag.snapshotNone")
        throw UserException("fibu.auftrag.snapshotMissing", PFDayUtils.format(oldest, DateFormatType.DATE))
    }

    /** All orders of the snapshot of [day], restored with the state of that day (see `OrderInfo.snapshotDate`). */
    fun orders(day: LocalDate): List<AuftragDO> {
        synchronized(cache) {
            cache[day]?.takeIf { System.currentTimeMillis() - it.loadedAt < CACHE_MILLIS }?.let { return it.orders }
        }
        val orders = snapshotsService.readSnapshot(day) ?: emptyList()
        synchronized(cache) { cache[day] = Cached(System.currentTimeMillis(), orders) }
        return orders
    }

    /**
     * The orders of the snapshot of [day] the logged-in user may see, by the rights on the current order book. An order
     * deleted since was part of the order book then, so it is shown too (`deleted = null`: deleted or not).
     */
    fun visibleOrders(day: LocalDate): List<AuftragDO> {
        val visible = auftragDao.selectIds(
            auftragDao.createQueryFilter().also { it.deleted = null }, null,
        ).ids.toHashSet()
        return orders(day).filter { it.id in visible }
    }

    /**
     * The orders of the snapshot of [day] the user may see and that match [queryFilter] and [customResultFilters], as
     * built from the list filter exactly as for the database query.
     */
    fun match(
        day: LocalDate,
        queryFilter: QueryFilter,
        customResultFilters: List<CustomResultFilter<AuftragDO>>?,
    ): List<AuftragDO> {
        val predicates = queryFilter.createDBFilter().allPredicates.filter { predicate ->
            // The full text search is a term filter below; a criterion on what the snapshot lacks is left out
            // rather than excluding every order (the list says so, see unsupportedFields).
            predicate !is DBPredicate.FullSearch && isSupportedField(predicate.field)
        }
        val terms = queryFilter.fulltextSearchString?.split(Regex("\\s+"))
            ?.map { it.trim('*', '%').lowercase() }?.filter { it.isNotEmpty() } ?: emptyList()
        val custom = customResultFilters?.filter { it is AuftragFakturiertFilter || it is AuftragForecastPeriodFilter }
        val result = visibleOrders(day).filter { order ->
            predicates.all { predicate -> matches(predicate, order) } &&
                    (terms.isEmpty() || terms.all { term -> text(order).contains(term) })
        }.toMutableList()
        return result.filter { order -> custom?.all { it.match(result, order) } ?: true }
    }

    private fun matches(predicate: DBPredicate, order: AuftragDO): Boolean {
        return try {
            predicate.match(order)
        } catch (ex: Exception) {
            log.warn { "Can't evaluate $predicate on a snapshot order: ${ex.message}" }
            false
        }
    }

    /**
     * What a search term looks for: number, title, customer, project and the titles of the positions — what the
     * snapshot knows of the fields the full text search of the current list covers.
     */
    private fun text(order: AuftragDO): String {
        return (listOfNotNull(
            order.nummer?.toString(), order.titel, order.kunde?.displayName, order.kundeText, order.projekt?.displayName,
        ) + (order.info.infoPositions?.mapNotNull { it.titel } ?: emptyList())).joinToString(" ").lowercase()
    }

    companion object {
        private const val CACHE_MAX = 3
        private const val CACHE_MILLIS = 5 * 60 * 1000L

        /** The properties of an order the snapshot knows, so a criterion on them can be applied to it. */
        private val SUPPORTED_PROPERTIES = setOf(
            "id", "deleted", "nummer", "titel", "status", "kunde", "kundeText", "projekt", "angebotsDatum",
            "periodOfPerformanceBegin", "periodOfPerformanceEnd", "probabilityOfOccurrence", "forecastType",
        )

        /** The filter entries (by field) that apply to a snapshot, besides the properties above. */
        private val SUPPORTED_ENTRIES = SUPPORTED_PROPERTIES + setOf(
            OrderEntityRest.SNAPSHOT_DATE_FILTER,
            OrderEntityRest.PERIOD_OF_PERFORMANCE_FILTER,
            OrderEntityRest.FORECAST_PERIOD_FILTER,
            CustomerChecklistFilter.FIELD,
            ProjectChecklistFilter.FIELD,
            BusinessUnitChecklistFilter.FIELD,
            "fakturiert",
        )

        private fun isSupportedField(field: String?): Boolean {
            return field == null || field.substringBefore('.') in SUPPORTED_PROPERTIES
        }

        /**
         * The fields of the criteria of [fields] a snapshot can't answer, which are ignored for it.
         */
        fun unsupportedFields(fields: Collection<String?>): List<String> {
            return fields.filterNotNull().filter { it.substringBefore('.') !in SUPPORTED_ENTRIES }.distinct()
        }
    }
}
