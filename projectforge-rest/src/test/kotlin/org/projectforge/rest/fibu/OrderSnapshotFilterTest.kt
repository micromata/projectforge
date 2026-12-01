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

import jakarta.servlet.http.HttpServletRequest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.projectforge.business.fibu.AuftragDO
import org.projectforge.business.fibu.AuftragDao
import org.projectforge.business.fibu.AuftragForecastType
import org.projectforge.business.fibu.AuftragsPositionDO
import org.projectforge.business.fibu.AuftragsStatus
import org.projectforge.business.fibu.orderbooksnapshots.OrderbookSnapshotsService
import org.projectforge.business.test.AbstractTestBase
import org.projectforge.common.i18n.UserException
import org.projectforge.framework.access.AccessException
import org.projectforge.framework.persistence.api.MagicFilter
import org.projectforge.framework.persistence.api.MagicFilterEntry
import org.projectforge.framework.time.PFDay
import org.projectforge.rest.core.ListPageCache
import org.projectforge.rest.core.ResultSet
import org.projectforge.rest.core.getList
import org.projectforge.rest.core.getListPage
import org.projectforge.rest.dto.Auftrag
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.mock.web.MockHttpSession
import java.math.BigDecimal
import java.time.LocalDate

/**
 * The Stichtag filter of the order book: the list shows the orders as the order book snapshot of that day held them,
 * not as they are now, and only to those who may see the order book.
 */
class OrderSnapshotFilterTest : AbstractTestBase() {
    @Autowired
    private lateinit var orderEntityRest: OrderEntityRest

    @Autowired
    private lateinit var auftragDao: AuftragDao

    @Autowired
    private lateinit var listPageCache: ListPageCache

    @Autowired
    private lateinit var snapshotsService: OrderbookSnapshotsService

    private lateinit var request: HttpServletRequest

    @BeforeEach
    fun setup() {
        logon(TEST_FINANCE_USER)
        request = Mockito.mock(HttpServletRequest::class.java)
        Mockito.`when`(request.getSession(Mockito.anyBoolean())).thenReturn(MockHttpSession())
    }

    @Test
    fun `the list shows the state of the snapshot, not the current one`() {
        val stichtag = LocalDate.now().minusDays(2)
        val changed = insertOrder("Before", 1000)
        snapshotsService.storeOrderbookSnapshot(date = stichtag)
        // After the snapshot: the order is renamed, and a new one exists.
        auftragDao.find(changed, checkAccess = false)!!.let {
            it.titel = "After"
            auftragDao.update(it, checkAccess = false)
        }
        val added = insertOrder("New", 500)

        val rows = list(filter(stichtag)).resultSet.filterIsInstance<Auftrag>().associateBy { it.id }
        assertEquals("Before", rows[changed]?.titel, "The order as it was on the Stichtag.")
        assertFalse(added in rows, "An order created after the Stichtag doesn't exist yet.")
        assertEquals(stichtag, rows[changed]?.snapshotDate, "Every row says which state it is.")
        assertTrue(rows.values.all { it.snapshotDate == stichtag })

        val current = list(MagicFilter()).resultSet.filterIsInstance<Auftrag>().associateBy { it.id }
        assertEquals("After", current[changed]?.titel)
        assertNotNull(current[added])
        assertEquals(null, current[changed]?.snapshotDate)
    }

    @Test
    fun `the paged list and its statistics are the snapshot's too`() {
        val stichtag = LocalDate.now().minusDays(3)
        val id = insertOrder("Paged", 1000)
        snapshotsService.storeOrderbookSnapshot(date = stichtag)
        insertOrder("Later", 700)

        val filter = filter(stichtag)
        val page = getListPage(request, orderEntityRest, auftragDao, listPageCache, filter.clone(), 0, 50, false)
        val result = orderEntityRest.postProcessResultSet(page, request, filter.clone())
        val rows = result.resultSet.filterIsInstance<Auftrag>()
        assertNotNull(rows.find { it.id == id })
        assertFalse(rows.any { it.titel == "Later" })
        val statistics = result.statistics as OrderEntityRest.OrderStatistics
        assertEquals(stichtag, statistics.snapshotDate)
        assertEquals(rows.size, statistics.counter)
    }

    @Test
    fun `a day without a snapshot shows the newest one before it`() {
        // Far from the days of the other tests: they share the database, and their snapshots would be closer.
        val stichtag = LocalDate.now().minusDays(40)
        val id = insertOrder("Older", 100)
        snapshotsService.storeOrderbookSnapshot(date = stichtag)
        val rows = list(filter(stichtag.plusDays(3))).resultSet.filterIsInstance<Auftrag>()
        assertTrue(rows.isNotEmpty() && rows.all { it.snapshotDate == stichtag }, "The snapshot of the day before.")
        assertNotNull(rows.find { it.id == id })
    }

    @Test
    fun `a day before the first snapshot is refused`() {
        insertOrder("Any", 100)
        snapshotsService.storeOrderbookSnapshot(date = LocalDate.now().minusDays(1))
        assertThrows(UserException::class.java) { list(filter(LocalDate.of(2000, 1, 1))) }
    }

    @Test
    fun `an ordinary user sees nothing of the snapshot`() {
        val stichtag = LocalDate.now().minusDays(4)
        val id = insertOrder("Secret", 100)
        snapshotsService.storeOrderbookSnapshot(date = stichtag)
        // The finance user may see it, ...
        assertNotNull(list(filter(stichtag)).resultSet.filterIsInstance<Auftrag>().find { it.id == id })
        assertEquals(200, orderEntityRest.snapshotView(stichtag.toString(), id).statusCode.value())
        // ... the ordinary one neither in the list nor in the view.
        logon(TEST_USER)
        val rows = try {
            list(filter(stichtag)).resultSet.filterIsInstance<Auftrag>()
        } catch (ex: AccessException) {
            emptyList()
        }
        assertTrue(rows.none { it.id == id })
        val view = try {
            orderEntityRest.snapshotView(stichtag.toString(), id).statusCode.value()
        } catch (ex: AccessException) {
            403
        }
        assertTrue(view == 403 || view == 404, "The snapshot view of an order the user may not see is refused.")
    }

    @Test
    fun `the snapshot view shows the order as it was`() {
        val stichtag = LocalDate.now().minusDays(6)
        val id = insertOrder("Viewed", 1200)
        snapshotsService.storeOrderbookSnapshot(date = stichtag)
        auftragDao.find(id, checkAccess = false)!!.let {
            it.titel = "Renamed"
            auftragDao.update(it, checkAccess = false)
        }
        val view = orderEntityRest.snapshotView(stichtag.plusDays(1).toString(), id).body!!
        assertEquals("Viewed", view.titel)
        assertEquals(stichtag, view.snapshotDate)
        assertEquals(stichtag.plusDays(1), view.requestedDate)
        assertEquals(1, view.positions.size)
        assertEquals(0, BigDecimal(1200).compareTo(view.netSum))
    }

    @Test
    fun `the Stichtag alone keeps the forecast export unfiltered`() {
        assertTrue(OrderEntityRest.isUnfiltered(filter(LocalDate.now())))
    }

    @Test
    fun `the cached id list belongs to the snapshot day it was built from`() {
        val requested = LocalDate.now().minusDays(60)
        insertOrder("Fingerprint", 100)
        snapshotsService.storeOrderbookSnapshot(date = requested.minusDays(2))
        val before = orderEntityRest.listFingerprint(filter(requested))
        // A snapshot of the very day is stored later: the same filter now means another state.
        snapshotsService.storeOrderbookSnapshot(date = requested)
        val after = orderEntityRest.listFingerprint(filter(requested))
        assertFalse(before == after, "A page must not be read from another snapshot than its id list.")
        assertEquals(MagicFilter().resultFingerprint, orderEntityRest.listFingerprint(MagicFilter()))
    }

    @Test
    fun `the search finds the title of a position and statistics name the day asked for`() {
        val stichtag = LocalDate.now().minusDays(70)
        val id = insertOrder("Head", 100, positionTitle = "Uniquepositiontitle")
        snapshotsService.storeOrderbookSnapshot(date = stichtag)
        val filter = filter(stichtag.plusDays(1))
        filter.searchString = "uniquepositiontitle"
        val result = list(filter)
        assertEquals(listOf(id), result.resultSet.filterIsInstance<Auftrag>().map { it.id })
        val statistics = result.statistics as OrderEntityRest.OrderStatistics
        assertEquals(stichtag, statistics.snapshotDate)
        assertEquals(stichtag.plusDays(1), statistics.requestedSnapshotDate)
    }

    private fun list(filter: MagicFilter): ResultSet<*> =
        orderEntityRest.postProcessResultSet(getList(request, orderEntityRest, auftragDao, filter.clone()), request, filter)

    private fun filter(stichtag: LocalDate): MagicFilter {
        val filter = MagicFilter()
        // One day, as the DAY filter field sends it.
        val entry = MagicFilterEntry(OrderEntityRest.SNAPSHOT_DATE_FILTER, stichtag.toString())
        filter.entries.add(entry)
        return filter
    }

    /** One commissioned order with a single position. */
    private fun insertOrder(title: String, netSum: Int, positionTitle: String = "Pos $netSum"): Long {
        val begin = PFDay.now().beginOfMonth.plusMonths(1)
        val order = AuftragDO().also {
            it.nummer = auftragDao.nextNumber
            it.titel = title
            it.status = AuftragsStatus.BEAUFTRAGT
            it.forecastType = AuftragForecastType.CURRENT_MONTH
            it.periodOfPerformanceBegin = begin.localDate
            it.periodOfPerformanceEnd = begin.endOfMonth.localDate
            it.addPosition(AuftragsPositionDO().also { pos ->
                pos.titel = positionTitle
                pos.nettoSumme = netSum.toBigDecimal()
                pos.status = AuftragsStatus.BEAUFTRAGT
            })
        }
        auftragDao.insert(order, checkAccess = false)
        return order.id!!
    }
}
