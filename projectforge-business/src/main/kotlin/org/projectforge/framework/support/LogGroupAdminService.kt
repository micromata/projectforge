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

package org.projectforge.framework.support

import com.fasterxml.jackson.annotation.JsonIgnore
import io.github.oshai.kotlinlogging.KotlinLogging
import org.projectforge.Constants
import org.projectforge.business.configuration.DomainService
import org.projectforge.common.logging.LogAudience
import org.projectforge.common.logging.LogCategory
import org.projectforge.common.logging.LogEventRegistry
import org.projectforge.common.logging.LogLevel
import org.projectforge.common.logging.LogNotify
import org.projectforge.framework.i18n.TimeAgo
import org.projectforge.framework.i18n.translate
import org.projectforge.framework.integration.SubsystemProblemMatch
import org.projectforge.framework.integration.SubsystemState
import org.projectforge.framework.integration.SubsystemStatus
import org.projectforge.framework.integration.SubsystemStatusProvider
import org.projectforge.framework.integration.SubsystemStatusProviders
import org.projectforge.framework.integration.SubsystemSync
import org.projectforge.framework.persistence.jpa.PfPersistenceService
import org.springframework.beans.factory.ObjectProvider
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.stereotype.Service
import java.util.Date

private val log = KotlinLogging.logger {}

/** Which problems the dashboard lists. [OPEN]: new and acknowledged ones. */
enum class LogGroupStatusFilter(val statuses: Set<LogGroupStatus>?) {
    OPEN(setOf(LogGroupStatus.NEW, LogGroupStatus.ACKNOWLEDGED)),
    ALL(null),
    NEW(setOf(LogGroupStatus.NEW)),
    ACKNOWLEDGED(setOf(LogGroupStatus.ACKNOWLEDGED)),

    /** Open ones whose mute lies ahead ([LogGroupHandling.MUTED]). */
    MUTED(setOf(LogGroupStatus.NEW, LogGroupStatus.ACKNOWLEDGED)),
    IGNORED(setOf(LogGroupStatus.IGNORED)),
    RESOLVED(setOf(LogGroupStatus.RESOLVED)),
}

/** A selection of a key figure of the dashboard ([LogGroupSummary]) the other filters can't express. */
enum class LogGroupScope {
    /** First seen within the last 24 hours ([LogGroupSummary.newProblems24h]). */
    NEW_24H,

    /** Resolved problems that occurred again ([LogGroupSummary.regressions]). */
    REGRESSION,
}

/**
 * @param days Only problems occurred within the last days; null or 0 for all.
 * @param search Part of code, message, location or exception class, case-insensitive.
 */
class LogGroupFilter(
    var status: LogGroupStatusFilter = LogGroupStatusFilter.OPEN,
    var category: LogCategory? = null,
    var search: String? = null,
    var days: Int? = 7,
    /** Only the problems of the subsystem ([SubsystemStatusProvider.id]); none of an unknown one. */
    var subsystem: String? = null,
    var scope: LogGroupScope? = null,
)

/**
 * A tile of the dashboard: the state of an active subsystem and the statistics of its problems.
 * @param occurrences24h Occurrences of its problems within the last 24 hours, split by their handling.
 * @param open Its problems with status NEW or ACKNOWLEDGED (the list's status filter OPEN): active or muted.
 * @param trend As [LogGroupEntry.trend], summed over its active problems.
 */
class SubsystemEntry(
    val id: String,
    val title: String,
    val detail: String?,
    val state: SubsystemState,
    val syncs: List<SubsystemSync>,
    val occurrences24h: LogGroupCounts,
    val newProblems24h: Int,
    val open: LogGroupCounts,
    val trend: IntArray,
)

/**
 * A problem of the dashboard's list. Times as epoch millis.
 * @param notify The effective notify rule: the admin's override, else the one of the event.
 * @param regression A resolved problem that occurred again (and isn't looked at yet).
 * @param trend The occurrences of the last [LogGroupList.trendDays] days in bins of [LogGroupList.trendBinHours]
 * hours, oldest first.
 */
class LogGroupEntry(
    val id: Long,
    val code: String,
    val category: LogCategory,
    val level: LogLevel,
    val location: String?,
    val exceptionClass: String?,
    val message: String?,
    val firstSeen: Long,
    val lastSeen: Long,
    /** The last occurrence as "5 minutes ago" in the user's locale. */
    val lastSeenTimeAgo: String?,
    val totalCount: Long,
    val count24h: Int,
    val status: LogGroupStatus,
    val mutedUntil: Long?,
    val muted: Boolean,
    val notify: LogNotify,
    val overrideNotify: LogNotify?,
    val regression: Boolean,
    val trend: IntArray,
)

/**
 * Problems or their occurrences, split by what was done about them: [active] ones are open (NEW or ACKNOWLEDGED)
 * and not muted, so they still need a look; the others are handled.
 */
class LogGroupCounts(val active: Int = 0, val muted: Int = 0, val ignored: Int = 0, val resolved: Int = 0) {
    @get:JsonIgnore
    val total: Int
        get() = active + muted + ignored + resolved
}

/** What was done about a problem, see [LogGroupCounts]. */
internal enum class LogGroupHandling { ACTIVE, MUTED, IGNORED, RESOLVED }

/**
 * The key figures of all problems, whatever the filter, each split by the handling of its problems: resolving,
 * ignoring or muting a problem moves it out of the active figure.
 */
class LogGroupSummary(
    /** Problems with occurrences within the last 24 hours, the lead figure (a single problem may occur 100,000 times). */
    val problems24h: LogGroupCounts,
    /** Occurrences of all problems within the last 24 hours. */
    val occurrences24h: LogGroupCounts,
    /** Occurrences of the most frequent active problem within the last 24 hours, its share of the active [occurrences24h]. */
    val topOccurrences24h: Int,
    /** Problems first seen within the last 24 hours. */
    val newProblems24h: LogGroupCounts,
    /** Resolved problems that occurred again and are new again. */
    val regressions: LogGroupCounts,
    /** External systems (category EXTERNAL) with problems within the last 24 hours. */
    val externalProblems24h: LogGroupCounts,
    /** Problems with status NEW. */
    val open: LogGroupCounts,
)

/**
 * @param enabled False, if the log aggregation is disabled (`projectforge.support.logAggregation.enabled`).
 * @param total The number of matching problems; [entries] holds at most [LogGroupAdminService.MAX_ENTRIES].
 */
class LogGroupList(
    val enabled: Boolean,
    val entries: List<LogGroupEntry>,
    val total: Int,
    val summary: LogGroupSummary,
    val trendDays: Int = LogGroupAdminService.TREND_DAYS,
    val trendBinHours: Int = LogGroupAdminService.TREND_BIN_HOURS,
)

/**
 * A problem with everything known about it: the texts of its event and the sample of an occurrence.
 * @param registered The code is one of a known event ([LogEventRegistry]); otherwise explanation etc. are missing.
 * @param hourly The occurrences of the last 7 days per hour, oldest first, starting at [hourlyStart].
 * @param daily The occurrences of the last 30 days per 24 hours, oldest first, starting at [dailyStart].
 */
class LogGroupDetail(
    val entry: LogGroupEntry,
    val registered: Boolean,
    val explanation: String?,
    val action: String?,
    val eventNotify: LogNotify,
    val audience: LogAudience,
    val threshold: Int,
    val sampleMessage: String?,
    val sampleStackTrace: String?,
    val sampleRequest: String?,
    val lastNotified: Long?,
    val reopenedAt: Long?,
    val distinctUsers24h: Int,
    val hourly: IntArray,
    val hourlyStart: Long,
    val daily: IntArray,
    val dailyStart: Long,
)

enum class LogGroupAction {
    ACKNOWLEDGE,
    IGNORE,
    RESOLVE,

    /** Back to NEW. */
    REOPEN,

    /** Not reported for [LogGroupUpdate.muteDays] days. */
    MUTE,
    UNMUTE,

    /** Overrides the notify rule of the event by [LogGroupUpdate.notify], null for the event's one. */
    SET_NOTIFY,
}

class LogGroupUpdate(
    var ids: List<Long> = emptyList(),
    var action: LogGroupAction? = null,
    var muteDays: Int? = null,
    var notify: LogNotify? = null,
)

/**
 * The admin dashboard of the log aggregation (`next/systemDashboard`): lists the problems ([LogGroupDO]) with their
 * trends ([LogBucketDO]) and changes their status. No access checks here, see `AdminErrorsRest`.
 */
@Service
class LogGroupAdminService {
    @Autowired
    private lateinit var persistenceService: PfPersistenceService

    @Autowired
    private lateinit var logAggregationService: LogAggregationService

    @Autowired
    private lateinit var domainService: DomainService

    /** Lazily: the providers live in all modules and may depend on beans depending on this one. */
    @Autowired
    private lateinit var subsystemProviders: ObjectProvider<SubsystemStatusProvider>

    @Autowired
    private lateinit var subsystemProviderGroups: ObjectProvider<SubsystemStatusProviders>

    fun list(filter: LogGroupFilter, now: Long = System.currentTimeMillis()): LogGroupList {
        val currentHour = PendingLogGroup.hourOf(now)
        val trendStart = currentHour - (TREND_DAYS * 24 - 1) * Constants.MILLIS_PER_HOUR
        val (rows, buckets) = loadRecent(trendStart)
        val bucketsByGroup = buckets.groupBy { it.groupId }
        val since24h = currentHour - 23 * Constants.MILLIS_PER_HOUR
        val occurrencesByGroup24h = buckets.filter { it.bucketStart.time >= since24h }
            .groupBy { it.groupId }.mapValues { (_, groupBuckets) -> groupBuckets.sumOf { it.occurrences } }
            .filterValues { it > 0 }
        val recentRows = rows.filter { occurrencesByGroup24h.containsKey(it.id) }
        val summary = LogGroupSummary(
            problems24h = countsOf(recentRows, now),
            occurrences24h = countsOf(recentRows, now) { occurrencesByGroup24h[it.id] ?: 0 },
            topOccurrences24h = recentRows.filter { handlingOf(it, now) == LogGroupHandling.ACTIVE }
                .maxOfOrNull { occurrencesByGroup24h[it.id] ?: 0 } ?: 0,
            newProblems24h = countsOf(rows.filter { it.firstSeen.time >= now - Constants.MILLIS_PER_DAY }, now),
            regressions = countsOf(rows.filter { isRegression(it) }, now),
            externalProblems24h = countsOf(
                rows.filter { it.category == LogCategory.EXTERNAL && it.lastSeen.time >= now - Constants.MILLIS_PER_DAY },
                now,
            ),
            open = countsOf(rows.filter { it.status == LogGroupStatus.NEW }, now),
        )
        val subsystem = subsystemMatchOf(filter)
        val matching = rows.filter { matches(it, filter, now, subsystem) }
        val entries = matching.take(MAX_ENTRIES).map { row ->
            val groupBuckets = bucketsByGroup[row.id].orEmpty()
            entryOf(
                row, now,
                count24h = groupBuckets.filter { it.bucketStart.time >= since24h }.sumOf { it.occurrences },
                trend = bins(groupBuckets, trendStart, TREND_BIN_HOURS, TREND_DAYS * 24 / TREND_BIN_HOURS),
            )
        }
        return LogGroupList(logAggregationService.enabled, entries, matching.size, summary)
    }

    /**
     * The tiles of the active subsystems ([SubsystemStatusProvider]), ordered by title. Open errors of the last 24
     * hours degrade a subsystem that is OK by its syncs.
     */
    fun subsystems(now: Long = System.currentTimeMillis()): List<SubsystemEntry> {
        val active = allSubsystemProviders().mapNotNull { provider ->
            val status = try {
                provider.status()
            } catch (ex: Exception) {
                log.warn(ex) { "Status of subsystem '${provider.id}' not available: ${ex.message}" }
                SubsystemStatus(SubsystemState.UNKNOWN, detail = ex.message)
            }
            status?.let { provider to it }
        }
        if (active.isEmpty()) {
            return emptyList()
        }
        val currentHour = PendingLogGroup.hourOf(now)
        val trendStart = currentHour - (TREND_DAYS * 24 - 1) * Constants.MILLIS_PER_HOUR
        val since24h = currentHour - 23 * Constants.MILLIS_PER_HOUR
        val (rows, buckets) = loadRecent(trendStart)
        val bucketsByGroup = buckets.groupBy { it.groupId }
        return active.map { (provider, status) ->
            val own = rows.filter { provider.problems.matches(it.code, it.location, it.message) }
            val open = own.filter { LogGroupStatusFilter.OPEN.statuses!!.contains(it.status) }
            val occurrences24h = own.associate { row ->
                row.id to bucketsByGroup[row.id].orEmpty().filter { it.bucketStart.time >= since24h }.sumOf { it.occurrences }
            }
            // Of the active problems only, as the tile's lead figure.
            val activeBuckets = own.filter { handlingOf(it, now) == LogGroupHandling.ACTIVE }
                .flatMap { bucketsByGroup[it.id].orEmpty() }
            val recentErrors = open.any {
                it.level <= LogLevel.ERROR && // FATAL or ERROR
                        it.lastSeen.time >= now - Constants.MILLIS_PER_DAY &&
                        (it.mutedUntil?.time ?: 0) <= now
            }
            SubsystemEntry(
                id = provider.id,
                title = translate(provider.titleKey),
                detail = status.detail,
                state = if (recentErrors) maxOf(status.state, SubsystemState.DEGRADED) else status.state,
                syncs = status.syncs,
                occurrences24h = countsOf(own, now) { occurrences24h[it.id] ?: 0 },
                newProblems24h = own.count { it.firstSeen.time >= now - Constants.MILLIS_PER_DAY },
                open = countsOf(open, now),
                trend = bins(activeBuckets, trendStart, TREND_BIN_HOURS, TREND_DAYS * 24 / TREND_BIN_HOURS),
            )
        }.sortedBy { it.title.lowercase() }
    }

    /** All problems and the hourly counts since [since]. Flushes first: the counts of the last 30 seconds. */
    private fun loadRecent(since: Long): Pair<List<LogGroupRow>, List<LogBucketRow>> {
        logAggregationService.flush()
        return persistenceService.runReadOnly { context ->
            context.executeNamedQuery(LogGroupDO.SELECT_ROWS, LogGroupRow::class.java) to
                    context.executeNamedQuery(LogBucketDO.SELECT_SINCE, LogBucketRow::class.java, "since" to Date(since))
        }
    }

    /** Null without a subsystem filter, a match of nothing for an unknown (e.g. no longer active) subsystem. */
    private fun subsystemMatchOf(filter: LogGroupFilter): SubsystemProblemMatch? {
        val id = filter.subsystem?.takeIf { it.isNotBlank() } ?: return null
        return allSubsystemProviders().find { it.id == id }?.problems ?: SubsystemProblemMatch()
    }

    /** The providers of the tiles: the beans and those of the groups ([SubsystemStatusProviders]). */
    private fun allSubsystemProviders(): List<SubsystemStatusProvider> =
        subsystemProviders.orderedStream().toList() + subsystemProviderGroups.orderedStream().toList().flatMap { it.providers }

    fun detail(id: Long, now: Long = System.currentTimeMillis()): LogGroupDetail? {
        logAggregationService.flush()
        val currentHour = PendingLogGroup.hourOf(now)
        val hourlyStart = currentHour - (7 * 24 - 1) * Constants.MILLIS_PER_HOUR
        val dailyStart = currentHour - (30 * 24 - 1) * Constants.MILLIS_PER_HOUR
        val (group, buckets) = persistenceService.runReadOnly { context ->
            val group = context.find(LogGroupDO::class.java, id) ?: return@runReadOnly null
            group to context.executeNamedQuery(LogBucketDO.FIND_BY_GROUP, LogBucketDO::class.java, "groupId" to id)
                .filter { it.bucketStart!!.time >= dailyStart }
                .map { LogBucketRow(id, it.bucketStart!!, it.occurrences, it.distinctUsers) }
        } ?: return null
        val since24h = currentHour - 23 * Constants.MILLIS_PER_HOUR
        val recent = buckets.filter { it.bucketStart.time >= since24h }
        val event = LogEventRegistry.get(group.code)
        val category = group.category!!
        return LogGroupDetail(
            entry = entryOf(rowOf(group), now, recent.sumOf { it.occurrences }, bins(buckets, hourlyStart, 6, 28)),
            registered = event != null,
            explanation = event?.explanation,
            action = event?.action,
            eventNotify = event?.notify ?: category.defaultNotify,
            audience = event?.audience ?: category.defaultAudience,
            threshold = event?.threshold ?: 1,
            sampleMessage = group.sampleMessage,
            sampleStackTrace = group.sampleStackTrace,
            sampleRequest = group.sampleRequest,
            lastNotified = group.lastNotified?.time,
            reopenedAt = group.reopenedAt?.time,
            // A user of several hours is counted per hour (see LogAggregationBuffer).
            distinctUsers24h = recent.sumOf { it.distinctUsers },
            hourly = bins(buckets, hourlyStart, 1, 7 * 24),
            hourlyStart = hourlyStart,
            daily = bins(buckets, dailyStart, 24, 30),
            dailyStart = dailyStart,
        )
    }

    /**
     * All problems matching the filter, without the [MAX_ENTRIES] limit of the list, with their full samples and the
     * occurrences of the last 30 days: the dashboard's download for an analysis (see [LogAnalysisExport]).
     */
    fun export(filter: LogGroupFilter, now: Long = System.currentTimeMillis()): LogAnalysisExport {
        logAggregationService.flush()
        val rows = persistenceService.runReadOnly { context ->
            context.executeNamedQuery(LogGroupDO.SELECT_ROWS, LogGroupRow::class.java)
        }
        val subsystem = subsystemMatchOf(filter)
        return LogAnalysisExport(
            source = LogAnalysisExport.SOURCE_DASHBOARD,
            instance = domainService.domain,
            generatedAt = LogAnalysisExport.iso(now)!!,
            filter = filter,
            problems = analysisProblems(rows.filter { matches(it, filter, now, subsystem) }.map { it.id }, now),
        )
    }

    /**
     * The problems of the given ids as written to the database (not flushed here), most recent first, as part of a
     * [LogAnalysisExport]; unknown ids are skipped.
     */
    fun analysisProblems(ids: Collection<Long>, now: Long = System.currentTimeMillis()): List<LogAnalysisProblem> {
        if (ids.isEmpty()) {
            return emptyList()
        }
        val currentHour = PendingLogGroup.hourOf(now)
        val dailyStart = currentHour - (30 * 24 - 1) * Constants.MILLIS_PER_HOUR
        val since24h = currentHour - 23 * Constants.MILLIS_PER_HOUR
        // Chunked: an IN clause has a limit of parameters.
        val chunks = ids.distinct().chunked(MAX_IN_IDS)
        val (groups, buckets) = persistenceService.runReadOnly { context ->
            chunks.flatMap { context.executeNamedQuery(LogGroupDO.FIND_BY_IDS, LogGroupDO::class.java, "ids" to it) } to
                    chunks.flatMap {
                        context.executeNamedQuery(
                            LogBucketDO.SELECT_BY_GROUPS_BETWEEN, LogBucketRow::class.java, "groupIds" to it,
                            "since" to Date(dailyStart), "until" to Date(currentHour + Constants.MILLIS_PER_HOUR),
                        )
                    }
        }
        val bucketsByGroup = buckets.groupBy { it.groupId }
        val dashboardUrl = domainService.getDomain(DASHBOARD_PATH)
        return groups.sortedByDescending { it.lastSeen }.map { group ->
            val groupBuckets = bucketsByGroup[group.id].orEmpty()
            val recent = groupBuckets.filter { it.bucketStart.time >= since24h }
            val entry = entryOf(rowOf(group), now, recent.sumOf { it.occurrences }, IntArray(0))
            val event = LogEventRegistry.get(entry.code)
            LogAnalysisProblem(
                id = entry.id,
                code = entry.code,
                registered = event != null,
                category = entry.category,
                level = entry.level,
                status = entry.status,
                notify = entry.notify,
                overrideNotify = entry.overrideNotify,
                audience = event?.audience ?: entry.category.defaultAudience,
                threshold = event?.threshold ?: 1,
                explanation = event?.explanation,
                action = event?.action,
                exceptionClass = entry.exceptionClass,
                location = entry.location,
                message = group.sampleMessage,
                firstSeen = LogAnalysisExport.iso(entry.firstSeen),
                lastSeen = LogAnalysisExport.iso(entry.lastSeen),
                totalCount = entry.totalCount,
                count24h = entry.count24h,
                // A user of several hours is counted per hour (see LogAggregationBuffer).
                distinctUsers24h = recent.sumOf { it.distinctUsers },
                regression = entry.regression,
                mutedUntil = LogAnalysisExport.iso(entry.mutedUntil),
                daily30 = bins(groupBuckets, dailyStart, 24, 30).toList(),
                sampleStackTrace = group.sampleStackTrace,
                sampleRequest = group.sampleRequest,
                dashboardUrl = dashboardUrl?.let { "$it?id=${entry.id}" },
            )
        }
    }

    /**
     * @return The number of changed problems.
     * @throws IllegalArgumentException if the action or its parameter is missing.
     */
    fun update(update: LogGroupUpdate, now: Long = System.currentTimeMillis()): Int {
        val action = requireNotNull(update.action) { "No action given." }
        val change: (LogGroupDO) -> Unit = when (action) {
            LogGroupAction.ACKNOWLEDGE -> { group -> group.status = LogGroupStatus.ACKNOWLEDGED }
            LogGroupAction.IGNORE -> { group -> group.status = LogGroupStatus.IGNORED }
            LogGroupAction.RESOLVE -> { group -> group.status = LogGroupStatus.RESOLVED }
            LogGroupAction.REOPEN -> { group -> group.status = LogGroupStatus.NEW }
            LogGroupAction.MUTE -> {
                val days = requireNotNull(update.muteDays?.takeIf { it in 1..MAX_MUTE_DAYS }) {
                    "muteDays must be 1..$MAX_MUTE_DAYS."
                }
                val until = Date(now + days * Constants.MILLIS_PER_DAY);
                { group -> group.mutedUntil = until }
            }

            LogGroupAction.UNMUTE -> { group -> group.mutedUntil = null }
            LogGroupAction.SET_NOTIFY -> { group -> group.overrideNotify = update.notify }
        }
        return logAggregationService.modifyGroups(update.ids, change)
    }

    /** @param subsystem The match of [LogGroupFilter.subsystem], see [subsystemMatchOf]. */
    private fun matches(row: LogGroupRow, filter: LogGroupFilter, now: Long, subsystem: SubsystemProblemMatch?): Boolean {
        if (filter.status.statuses?.contains(row.status) == false) {
            return false
        }
        if (filter.status == LogGroupStatusFilter.MUTED && handlingOf(row, now) != LogGroupHandling.MUTED) {
            return false
        }
        if (subsystem != null && !subsystem.matches(row.code, row.location, row.message)) {
            return false
        }
        if (filter.category != null && row.category != filter.category) {
            return false
        }
        when (filter.scope) {
            LogGroupScope.NEW_24H -> if (row.firstSeen.time < now - Constants.MILLIS_PER_DAY) return false
            LogGroupScope.REGRESSION -> if (!isRegression(row)) return false
            null -> {}
        }
        filter.days?.takeIf { it > 0 }?.let { days ->
            if (row.lastSeen.time < now - days * Constants.MILLIS_PER_DAY) {
                return false
            }
        }
        val search = filter.search?.trim()?.takeIf { it.isNotEmpty() } ?: return true
        return listOf(row.code, row.message, row.location, row.exceptionClass)
            .any { it?.contains(search, ignoreCase = true) == true }
    }

    private fun entryOf(row: LogGroupRow, now: Long, count24h: Int, trend: IntArray): LogGroupEntry {
        val mutedUntil = row.mutedUntil?.time?.takeIf { it > now }
        return LogGroupEntry(
            id = row.id,
            code = row.code,
            category = row.category,
            level = row.level,
            location = row.location,
            exceptionClass = row.exceptionClass,
            message = row.message,
            firstSeen = row.firstSeen.time,
            lastSeen = row.lastSeen.time,
            lastSeenTimeAgo = TimeAgo.getMessage(row.lastSeen),
            totalCount = row.totalCount,
            count24h = count24h,
            status = row.status,
            mutedUntil = mutedUntil,
            muted = row.status == LogGroupStatus.IGNORED || mutedUntil != null,
            notify = row.overrideNotify ?: LogEventRegistry.get(row.code)?.notify ?: row.category.defaultNotify,
            overrideNotify = row.overrideNotify,
            regression = isRegression(row),
            trend = trend,
        )
    }

    private fun rowOf(group: LogGroupDO) = LogGroupRow(
        group.id!!, group.code!!, group.category!!, group.level!!, group.location, group.exceptionClass,
        group.sampleMessage?.take(300), group.firstSeen!!, group.lastSeen!!, group.totalCount, group.status,
        group.mutedUntil, group.overrideNotify, group.reopenedAt,
    )

    companion object {
        const val MAX_ENTRIES = 500
        const val TREND_DAYS = 7
        const val TREND_BIN_HOURS = 6
        const val MAX_MUTE_DAYS = 365

        /** The problem dashboard of projectforge-next, a problem is linked as `?id=<id>`. */
        const val DASHBOARD_PATH = "next/systemDashboard"
        private const val MAX_IN_IDS = 1000

        internal fun isRegression(row: LogGroupRow) = row.status == LogGroupStatus.NEW && row.reopenedAt != null

        /** Ignored and resolved by their status, open ones are muted while [LogGroupRow.mutedUntil] lies ahead. */
        internal fun handlingOf(row: LogGroupRow, now: Long) = when {
            row.status == LogGroupStatus.IGNORED -> LogGroupHandling.IGNORED
            row.status == LogGroupStatus.RESOLVED -> LogGroupHandling.RESOLVED
            (row.mutedUntil?.time ?: 0) > now -> LogGroupHandling.MUTED
            else -> LogGroupHandling.ACTIVE
        }

        /** The [rows] split by their handling, each counted with its [weight] (1: the number of problems). */
        internal fun countsOf(rows: List<LogGroupRow>, now: Long, weight: (LogGroupRow) -> Int = { 1 }): LogGroupCounts {
            val sums = IntArray(LogGroupHandling.entries.size)
            rows.forEach { sums[handlingOf(it, now).ordinal] += weight(it) }
            return LogGroupCounts(
                active = sums[LogGroupHandling.ACTIVE.ordinal],
                muted = sums[LogGroupHandling.MUTED.ordinal],
                ignored = sums[LogGroupHandling.IGNORED.ordinal],
                resolved = sums[LogGroupHandling.RESOLVED.ordinal],
            )
        }

        /** The occurrences of the buckets in [count] bins of [binHours] hours from [start] on; older or newer ones are skipped. */
        internal fun bins(buckets: List<LogBucketRow>, start: Long, binHours: Int, count: Int): IntArray {
            val result = IntArray(count)
            val binMillis = binHours * Constants.MILLIS_PER_HOUR
            buckets.forEach { bucket ->
                val offset = bucket.bucketStart.time - start
                if (offset >= 0) {
                    val index = (offset / binMillis).toInt()
                    if (index < count) {
                        result[index] += bucket.occurrences
                    }
                }
            }
            return result
        }
    }
}
