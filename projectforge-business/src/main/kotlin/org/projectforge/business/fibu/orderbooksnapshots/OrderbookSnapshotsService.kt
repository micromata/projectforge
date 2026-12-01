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

package org.projectforge.business.fibu.orderbooksnapshots

import com.fasterxml.jackson.core.type.TypeReference
import jakarta.annotation.PostConstruct
import jakarta.persistence.Tuple
import io.github.oshai.kotlinlogging.KotlinLogging
import org.projectforge.Constants
import org.projectforge.business.fibu.AuftragDO
import org.projectforge.business.fibu.AuftragDao
import org.projectforge.business.jobs.CronSanityCheckJob
import org.projectforge.common.scheduling.SchedulerJobArea
import org.projectforge.common.scheduling.SchedulerJobDefinition
import org.projectforge.common.scheduling.SchedulerJobRunner
import org.projectforge.common.scheduling.SchedulerSchedule
import org.projectforge.framework.json.JsonUtils
import org.projectforge.framework.persistence.database.TupleUtils
import org.projectforge.framework.persistence.jpa.PfPersistenceService
import org.projectforge.framework.time.PFDateTimeUtils
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Service
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.util.*
import java.util.zip.Deflater
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlin.math.abs

private val log = KotlinLogging.logger {}

@Service
class OrderbookSnapshotsService {
    class SerializedSnapshot(val count: Int, val gzBytes: ByteArray?, var date: LocalDate = LocalDate.now())

    // Access order: the least recently used snapshot is removed first, see [parsedSnapshot].
    private val parsedSnapshots = object : LinkedHashMap<LocalDate, List<Order>>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<LocalDate, List<Order>>?): Boolean =
            size > PARSED_SNAPSHOTS_MAX
    }

    /** Incremented whenever [parsedSnapshots] is cleared. */
    private var parsedSnapshotsGeneration = 0

    @Autowired
    private lateinit var auftragDao: AuftragDao

    @Autowired
    private lateinit var orderConverterService: OrderConverterService

    @Autowired
    private lateinit var persistenceService: PfPersistenceService

    @Autowired
    private lateinit var cronSanityCheckJob: CronSanityCheckJob

    @Autowired
    private lateinit var schedulerJobRunner: SchedulerJobRunner

    @PostConstruct
    private fun postConstruct() {
        instance = this
        schedulerJobRunner.register(SCHEDULER_JOB, ::createDailySnapshots)
        OrderbookSnapshotsSanityCheck(this).let {
            cronSanityCheckJob.registerJob(it)
        }
    }

    /**
     * Creates daily snapshots of the order book at the beginning of a day (after midnight).
     * This jobs runs hourly and check, if a snapshot for today exists. If not, it will be created.
     * For the beginning of a new month, a full backup is created. All other backups are incremental.
     */
    @Scheduled(fixedDelay = SNAPSHOT_DELAY_MILLIS, initialDelay = SNAPSHOT_INITIAL_DELAY_MILLIS)
    fun createDailySnapshots() {
        // Exceptions are logged by the scheduler (job failed).
        schedulerJobRunner.runAsync(SCHEDULER_JOB) {
            log.info { "Checking daily snapshots..." }
            persistenceService.runInNewTransaction(recordCallStats = true) { context ->
                val today = LocalDate.now()
                if (auftragDao.select(deleted = false, checkAccess = false).isEmpty()) {
                    log.debug { "No orders exist. Skipping snapshot creation." }
                    return@runInNewTransaction
                }
                val entry = findEntry(today)
                if (entry != null) {
                    log.info { "Order book snapshot for today ($today UTC) already exists. OK, nothing to do." }
                    return@runInNewTransaction
                }
                var incrementalBasedOn: LocalDate? = null
                if (today.dayOfMonth != 1) {
                    // For the first day of month, full backup is created. So handle all other days as incremental:
                    // Find the last full backup:
                    selectRecentFullBackup()?.let {
                        log.debug { "Found recent full backup: ${it.date}" }
                        it.date?.let { snapshotDate ->
                            if (snapshotDate.month == today.month) {
                                log.info { "Full backup found in the current month: ${it.date}, so store an incremental snapshot..." }
                                try {
                                    // Checking for sanity:
                                    readSnapshot(snapshotDate)
                                    incrementalBasedOn = it.date
                                } catch (e: Exception) {
                                    log.error { "Recent full backup seems to be corrupted. Creating a full backup again: ${e.message}" }
                                }
                            }
                        }
                    }
                }
                storeOrderbookSnapshot(incrementalBasedOn = incrementalBasedOn, date = today)
                log.info { "Checking daily snapshots done. ${context.formatStats()}" }
            }
        }
    }

    /**
     * Creates a snapshot of the current order book's state.
     * @param incrementalBasedOn if given, this entry contains only the orders which were modified after this date.
     * @param returnGZipBytes if true, the gzipped bytes are returned.
     * @return the date and the number of stored orders.
     */
    @JvmOverloads
    fun createOrderbookSnapshot(incrementalBasedOn: LocalDate? = null): SerializedSnapshot {
        if (incrementalBasedOn != null) {
            log.info { "Creating incremental order book snapshot based on $incrementalBasedOn..." }
        } else {
            log.info { "Creating full order book snapshot..." }
        }
        // First, select all orders that are not deleted:
        val auftragList = auftragDao.select(deleted = false, checkAccess = false)
        val incrementList = if (incrementalBasedOn != null) {
            val basedOn = selectMeta(incrementalBasedOn)
            if (basedOn == null) {
                log.error { "No order book found, which based on given date: $incrementalBasedOn. Falling back to full backup." }
                auftragList
            } else {
                val basedOnDate = PFDateTimeUtils.getBeginOfDateAsUtildate(incrementalBasedOn)
                // Filter all orders that were modified at or after the given date:
                auftragList.filter { (it.lastUpdate ?: Date()) >= basedOnDate }
            }
        } else {
            auftragList
        }
        log.info { "Converting ${incrementList.size}/${auftragList.size} orders..." }
        val orderbook = (orderConverterService.convertFromAuftragDO(incrementList) ?: emptyList()) +
                deletedMarkers(incrementalBasedOn)
        if (orderbook.isEmpty()) {
            log.warn { "No orders found to store!!!" }
            return SerializedSnapshot(count = 0, gzBytes = null)
        }
        val count = orderbook.size
        log.info { "Converting ${incrementList.size}/${auftragList.size} orders to json..." }
        val json = JsonUtils.toJson(orderbook, ignoreNullableProps = true)
        log.info { "Zipping ${incrementList.size} orders..." }
        val gzBytes = gzip(json)
        return SerializedSnapshot(count = count, gzBytes = gzBytes)
    }

    /**
     * The markers of the orders deleted at or after [incrementalBasedOn] (see [Order.deleted]): the full backup holds
     * them, but they weren't part of the order book anymore. Empty for a full backup.
     */
    private fun deletedMarkers(incrementalBasedOn: LocalDate?): List<Order> {
        incrementalBasedOn ?: return emptyList()
        selectMeta(incrementalBasedOn) ?: return emptyList() // Fallback to a full backup, see createOrderbookSnapshot.
        val basedOnDate = PFDateTimeUtils.getBeginOfDateAsUtildate(incrementalBasedOn)
        return auftragDao.select(deleted = true, checkAccess = false)
            .filter { (it.lastUpdate ?: Date()) >= basedOnDate }
            .map { Order().apply { id = it.id; deleted = true } }
    }

    /**
     * If today's order book snapshot is already stored, nothing will be done.
     * @param date the date of the order book's snapshot (default is today). This is for testing purposes only.
     * Public for the tests of other modules (e. g. the forecast charts of projectforge-rest).
     */
    fun storeOrderbookSnapshot(
        incrementalBasedOn: LocalDate? = null,
        date: LocalDate = LocalDate.now(),
    ): SerializedSnapshot {
        val rawSnapshot = createOrderbookSnapshot(incrementalBasedOn)
        rawSnapshot.date = date
        // Store the order book in the database:
        OrderbookSnapshotDO().also {
            it.date = date
            it.serializedOrderBook = rawSnapshot.gzBytes
            it.size = it.serializedOrderBook?.size
            it.incrementalBasedOn = incrementalBasedOn
        }.let {
            persistenceService.runInTransaction { context ->
                val entry = selectMeta(date)
                if (entry != null) {
                    entry.serializedOrderBook = it.serializedOrderBook
                    context.em.merge(entry)
                } else {
                    context.em.persist(it)
                }
            }
        }
        // A stored snapshot may be the base of incremental ones, so all parsed snapshots may be outdated.
        synchronized(parsedSnapshots) {
            parsedSnapshots.clear()
            parsedSnapshotsGeneration++
        }
        log.info { "Storing order book done." }
        return rawSnapshot
    }

    fun findClosestSnapshotDate(date: LocalDate?): LocalDate? {
        date ?: return null
        selectMetas(onlyFullBackups = false).also { entries ->
            return entries.minByOrNull { abs((it.date?.toEpochDay() ?: 0L) - date.toEpochDay()) }?.date
        }
    }

    /**
     * The newest snapshot taken on [date] or before: the state of the order book at the beginning of that day, or the
     * last one known before it. Null if the order book was not stored that early. Unlike [findClosestSnapshotDate] it
     * never answers a later state than asked for.
     */
    fun findSnapshotDateOnOrBefore(date: LocalDate): LocalDate? {
        return selectMetas(onlyFullBackups = false).mapNotNull { it.date }.filter { it <= date }.maxOrNull()
    }

    /** The day of the oldest stored snapshot, null if there is none. */
    fun findOldestSnapshotDate(): LocalDate? {
        return selectMetas(onlyFullBackups = false).mapNotNull { it.date }.minOrNull()
    }

    fun readSnapshot(date: LocalDate): List<AuftragDO>? {
        return orderConverterService.convertFromOrder(parsedSnapshot(date), date).also {
            log.info { "${it?.size} orders restored from snapshot of $date." }
        }
    }

    /**
     * The orders of the snapshot of [date], incremental ones applied to their base. Unzipping and parsing take
     * their time and the planning of the order statistics asks for the same date again and again, so the last
     * [PARSED_SNAPSHOTS_MAX] are kept. The [Order]s aren't modified by [OrderConverterService.convertFromOrder].
     */
    private fun parsedSnapshot(date: LocalDate): Collection<Order> {
        val generation = synchronized(parsedSnapshots) {
            parsedSnapshots[date]?.let { return it }
            parsedSnapshotsGeneration
        }
        val orderbook = mutableMapOf<Long, Order>()
        readSnapshot(date, orderbook)
        val orders = orderbook.values.toList()
        synchronized(parsedSnapshots) {
            // Not, if a snapshot was stored meanwhile: the parsed one may already be outdated.
            if (generation == parsedSnapshotsGeneration) {
                parsedSnapshots[date] = orders
            }
        }
        return orders
    }

    private fun readSnapshot(date: LocalDate, orderbook: MutableMap<Long, Order>) {
        val entry = findEntry(date)
        if (entry == null) {
            log.error { "No order book found for date: $date" }
            return
        }
        if (entry.incremental) {
            log.info { "Restoring order book for date $date (incremental based on ${entry.incrementalBasedOn})..." }
        } else {
            log.info { "Restoring order book for date $date..." }
        }
        entry.incrementalBasedOn?.let { incrementalBasedOn ->
            log.info { "Restoring order book from previous backup first: date=$date..." }
            if (date <= incrementalBasedOn) {
                log.error { "Internal error: Incremental based on date is greater than the date of the order book: $incrementalBasedOn > $date" }
            }
            // Load order book from the incremental based on date first:
            readSnapshot(incrementalBasedOn, orderbook)
        }
        val serialized = entry.serializedOrderBook
        if (serialized != null && serialized.isNotEmpty()) {
            readSnapshot(serialized, orderbook)
        }
        if (entry.incremental) {
            removeDeletedBefore(entry.created, orderbook)
        }
    }

    private fun readSnapshot(serialized: ByteArray, orderbook: MutableMap<Long, Order>) {
        val json = gunzip(serialized)
        JsonUtils.fromJson(json, object : TypeReference<List<Order?>?>() {})?.forEach { order ->
            order?.id?.let { id ->
                if (order.deleted == true) {
                    orderbook.remove(id)
                } else {
                    orderbook[id] = order
                }
            }
        }
    }

    /**
     * Incremental snapshots stored before [Order.deleted] was introduced don't know of the orders deleted since their
     * full backup, so these are still taken from the backup. An order deleted now whose last update is before the
     * snapshot was created was already deleted then: marking an order as deleted updates it, and so does any later
     * change. Not detected: an order deleted before the snapshot, but changed after it (newer snapshots have their
     * [Order.deleted] markers for this).
     */
    private fun removeDeletedBefore(snapshotCreated: Date?, orderbook: MutableMap<Long, Order>) {
        snapshotCreated ?: return
        auftragDao.select(deleted = true, checkAccess = false).forEach { order ->
            if ((order.lastUpdate ?: return@forEach) < snapshotCreated) {
                orderbook.remove(order.id)
            }
        }
    }

    private fun selectRecentFullBackup(): OrderbookSnapshotDO? {
        // selectMetas is already sorted by date descending, but to be sure:
        return selectMetas(onlyFullBackups = true).sortedByDescending { it.date }.firstOrNull()
    }

    private fun selectMeta(date: LocalDate): OrderbookSnapshotDO? {
        return persistenceService.selectNamedSingleResult(
            OrderbookSnapshotDO.FIND_META_BY_DATE,
            Tuple::class.java,
            "date" to date,
        )?.let {
            OrderbookSnapshotDO().also { result ->
                result.date = TupleUtils.getLocalDate(it, "date")
                result.incrementalBasedOn = TupleUtils.getLocalDate(it, "incrementalBasedOn")
                result.size = TupleUtils.getInt(it, "size")
            }
        }
    }

    internal fun selectMetas(onlyFullBackups: Boolean = false): List<OrderbookSnapshotDO> {
        val named =
            if (onlyFullBackups) OrderbookSnapshotDO.SELECT_ALL_FULLBACKUP_METAS else OrderbookSnapshotDO.SELECT_ALL_METAS
        val res = persistenceService.executeNamedQuery(
            named,
            Tuple::class.java,
        ).map {
            OrderbookSnapshotDO().also { result ->
                result.date = TupleUtils.getLocalDate(it, "date")
                result.incrementalBasedOn = TupleUtils.getLocalDate(it, "incrementalBasedOn")
                result.size = TupleUtils.getInt(it, "size")
            }
        }
        return if (onlyFullBackups) {
            res.filter { it.incrementalBasedOn == null } // incrementalBasedOn == null means full backup (double check)
        } else {
            return res
        }
    }

    /**
     * Returns the serialized (gzipped) order book bytes for a given date.
     * @param date The date of the snapshot.
     * @return The gzipped byte array, or null if not found.
     */
    fun getSerializedOrderBook(date: LocalDate): ByteArray? {
        return findEntry(date)?.serializedOrderBook
    }

    /**
     * Returns the order book snapshot as uncompressed JSON string for a given date.
     * @param date The date of the snapshot.
     * @return The JSON string, or null if not found or empty.
     */
    fun getSnapshotAsJson(date: LocalDate): String? {
        val entry = findEntry(date) ?: return null
        val serialized = entry.serializedOrderBook ?: return null
        if (serialized.isEmpty()) return null
        return gunzip(serialized)
    }

    private fun findEntry(date: LocalDate): OrderbookSnapshotDO? {
        return persistenceService.find(OrderbookSnapshotDO::class.java, date)
    }

    private fun gzip(str: String): ByteArray {
        val byteArrayOutputStream = ByteArrayOutputStream()
        object : GZIPOutputStream(byteArrayOutputStream) {
            init {
                def.setLevel(Deflater.BEST_COMPRESSION)
            }
        }.use { gzipOutputStream ->
            gzipOutputStream.write(str.toByteArray(Charsets.UTF_8))
        }
        return byteArrayOutputStream.toByteArray()
    }

    private fun gunzip(compressed: ByteArray): String {
        val byteArrayInputStream = ByteArrayInputStream(compressed)
        GZIPInputStream(byteArrayInputStream).use { gzipStream ->
            return gzipStream.readBytes().toString(Charsets.UTF_8)
        }
    }

    companion object {
        lateinit var instance: OrderbookSnapshotsService
            private set

        private const val PARSED_SNAPSHOTS_MAX = 3

        private const val SNAPSHOT_DELAY_MILLIS = 1 * Constants.MILLIS_PER_HOUR
        private const val SNAPSHOT_INITIAL_DELAY_MILLIS = 2 * Constants.MILLIS_PER_MINUTE

        val SCHEDULER_JOB = SchedulerJobDefinition(
            "orderbook.dailySnapshots", SchedulerJobArea.BUSINESS, OrderbookSnapshotsService::class.java,
            "createDailySnapshots", SchedulerSchedule.FixedDelay(SNAPSHOT_DELAY_MILLIS, SNAPSHOT_INITIAL_DELAY_MILLIS),
        )
    }
}
