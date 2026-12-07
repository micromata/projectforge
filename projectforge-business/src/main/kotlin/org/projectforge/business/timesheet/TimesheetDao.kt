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

package org.projectforge.business.timesheet

import jakarta.annotation.PostConstruct
import jakarta.persistence.Tuple
import org.projectforge.business.PfCaches
import io.github.oshai.kotlinlogging.KotlinLogging
import org.apache.commons.lang3.Validate
import org.apache.commons.lang3.builder.ToStringBuilder
import org.projectforge.business.common.AutoCompletionUtils
import org.projectforge.business.fibu.ProjektStatus
import org.projectforge.business.fibu.kost.Kost2DO
import org.projectforge.business.fibu.kost.Kost2Dao
import org.projectforge.business.task.TaskDO
import org.projectforge.business.task.TaskNode
import org.projectforge.business.task.TaskTree
import org.projectforge.business.task.bookinggrant.TaskBookingGrantCache
import org.projectforge.business.task.bookinggrant.TaskBookingGrantDO
import org.projectforge.business.user.ProjectForgeGroup
import org.projectforge.business.user.UserDao
import org.projectforge.common.extensions.isZeroOrNull
import org.projectforge.common.i18n.MessageParam
import org.projectforge.common.i18n.UserException
import org.projectforge.common.task.TaskStatus
import org.projectforge.common.task.TimesheetBookingStatus
import org.projectforge.framework.access.AccessException
import org.projectforge.framework.access.AccessType
import org.projectforge.framework.access.OperationType
import org.projectforge.framework.configuration.Configuration
import org.projectforge.framework.configuration.ConfigurationParam
import org.projectforge.framework.persistence.api.BaseDao
import org.projectforge.framework.persistence.api.BaseSearchFilter
import org.projectforge.framework.persistence.api.HibernateUtils
import org.projectforge.framework.persistence.api.QueryFilter
import org.projectforge.framework.persistence.api.SelectAccessProjection
import org.projectforge.framework.persistence.api.QueryFilter.Companion.and
import org.projectforge.framework.persistence.api.QueryFilter.Companion.eq
import org.projectforge.framework.persistence.api.QueryFilter.Companion.ge
import org.projectforge.framework.persistence.api.QueryFilter.Companion.gt
import org.projectforge.framework.persistence.api.QueryFilter.Companion.isIn
import org.projectforge.framework.persistence.api.QueryFilter.Companion.le
import org.projectforge.framework.persistence.api.QueryFilter.Companion.lt
import org.projectforge.framework.persistence.api.QueryFilter.Companion.ne
import org.projectforge.framework.persistence.api.SortProperty
import org.projectforge.framework.persistence.api.SortProperty.Companion.asc
import org.projectforge.framework.persistence.api.SortProperty.Companion.desc
import org.projectforge.framework.persistence.user.api.ThreadLocalUserContext
import org.projectforge.framework.persistence.user.entities.PFUserDO
import org.projectforge.framework.persistence.utils.SQLHelper.getYearsByTupleOfDate
import org.projectforge.framework.time.DateHelper
import org.projectforge.framework.time.PFDateTime.Companion.from
import org.projectforge.framework.time.PFDateTime.Companion.now
import org.projectforge.framework.utils.NumberHelper.isEqual
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Service
import java.math.BigDecimal
import java.util.*

private val log = KotlinLogging.logger {}

/**
 * @author Kai Reinhard
 */
@Service
open class TimesheetDao : BaseDao<TimesheetDO>(TimesheetDO::class.java) {
    @Value("\${projectforge.timesheets.timeSavingsByAI.enabled}")
    var timeSavingsByAIEnabled = false
        private set

    @Autowired
    private lateinit var userDao: UserDao

    @Autowired
    private lateinit var kost2Dao: Kost2Dao

    @Autowired
    private lateinit var taskTree: TaskTree

    @Autowired
    private lateinit var taskBookingGrantCache: TaskBookingGrantCache

    /** Set by [runAccepting] only: [onUpdate] keeps the stored [TimesheetDO.acceptancePending] otherwise. */
    private val accepting = ThreadLocal<Boolean>()

    /** Set by [reallocate] only: [onUpdate] keeps the booking grant and skips the validation of the cost unit. */
    private val reallocating = ThreadLocal<Boolean>()

    @PostConstruct
    fun init() {
        AITimeSavings.timeSavingsByAIEnabled = timeSavingsByAIEnabled
    }

    /**
     * Return list of configured tags including any already given tag in time sheet.
     */
    @JvmOverloads
    fun getTags(currentTag: String? = null): List<String>? {
        val tags = Configuration.instance.getStringValue(ConfigurationParam.TIMESHEET_TAGS)?.split(";")
        if (currentTag.isNullOrBlank()) {
            return tags
        }
        if (tags.isNullOrEmpty()) {
            return listOf(currentTag)
        }
        return if (tags.contains(currentTag)) {
            tags
        } else {
            tags + currentTag
        }
    }

    open fun showTimesheetsOfOtherUsers(): Boolean {
        return accessChecker.isLoggedInUserMemberOfGroup(
            ProjectForgeGroup.CONTROLLING_GROUP,
            ProjectForgeGroup.FINANCE_GROUP,
            ProjectForgeGroup.HR_GROUP,
            ProjectForgeGroup.ORGA_TEAM,
            ProjectForgeGroup.PROJECT_MANAGER,
            ProjectForgeGroup.PROJECT_ASSISTANT
        )
    }

    override val additionalSearchFields: Array<String>
        get() = ADDITIONAL_SEARCH_FIELDS

    /**
     * Newest sheets first, as [TimesheetFilter.orderType] defaults to [OrderDirection.DESC]. Only used when the
     * caller asks for no order of its own (see [BaseDao.select]/[org.projectforge.framework.persistence.api.impl.DBQuery]):
     * the Wicket list page adds the same order explicitly ([buildQueryFilter]), while the REST list has no default
     * of its own, so without this it would come back unordered.
     */
    override val defaultSortProperties: Array<SortProperty>
        get() = DEFAULT_SORT_PROPERTIES

    /** [hasUserSelectAccess] reads the sheet's task and user, nothing else. */
    override val selectAccessProjection = SelectAccessProjection(listOf("task.id", "user.id")) { values ->
        TimesheetDO().also { sheet ->
            sheet.task = (values[0] as Long?)?.let { id -> TaskDO().also { it.id = id } }
            sheet.user = (values[1] as Long?)?.let { id -> PFUserDO().also { it.id = id } }
        }
    }

    /**
     * The data the list statistics need for the given time sheets, as a lean projection instead of the whole
     * entities: only the columns [AITimeSavings.buildStats] and [getOverlapDurations] read — id and user (as id-only
     * stub), start and stop for the duration, the AI amount and its unit. Returned as detached [TimesheetDO] stubs
     * (nothing else set) so the existing [AITimeSavings.buildStats] can consume them unchanged.
     *
     * One `SELECT` of six columns, no lazy relations and no row hydration: the id list of a server-side paged
     * list can be thousands of sheets, and loading them whole (all columns, in `IN` batches) only to sum
     * durations is exactly what this avoids (see `TimesheetEntityRest.aggregate`). Access is already checked -
     * the ids come from the access-filtered id list of the paged result.
     */
    open fun selectStatisticsData(ids: Collection<Long>): List<TimesheetDO> {
        if (ids.isEmpty()) {
            return emptyList()
        }
        // Batched IN query: the id list can hold up to the list row cap (100k), which a single IN clause
        // would push past PostgreSQL's 65535 bind-parameter limit. buildStatistics sums the whole returned
        // list afterwards, so batching is transparent to the caller (see executeQueryBatched).
        return persistenceService.executeQueryBatched(
            "SELECT t.id AS id, t.user.id AS userId, t.startTime AS startTime, t.stopTime AS stopTime, t.timeSavedByAI AS timeSavedByAI, t.timeSavedByAIUnit AS timeSavedByAIUnit" +
                    " FROM TimesheetDO t WHERE t.id IN :ids",
            Tuple::class.java,
            batchParam = "ids",
            batchValues = ids,
        ).map { tuple ->
            TimesheetDO().also {
                it.id = tuple.get("id") as Long?
                it.user = (tuple.get("userId") as Long?)?.let { id -> PFUserDO().also { user -> user.id = id } }
                it.startTime = tuple.get("startTime") as Date?
                it.stopTime = tuple.get("stopTime") as Date?
                it.timeSavedByAI = tuple.get("timeSavedByAI") as BigDecimal?
                it.timeSavedByAIUnit = tuple.get("timeSavedByAIUnit") as TimesheetDO.TimeSavedByAIUnit?
            }
        }
    }

    /**
     * The data the statistics view of the time sheet list needs for the given time sheets, as a lean projection like
     * [selectStatisticsData]: user, task, cost unit and booking grant (as id-only stubs), start and stop, tag and
     * location. No description, no hydration of the entities; batched for a long id list (PostgreSQL's bind-parameter
     * limit). Deleted sheets are left out.
     *
     * No access check here: the ids come from a cached id list, so the caller checks every row again with
     * [hasUserSelectAccess], as the list's pages do (which also hides the location where the list hides it). The
     * stubs carry everything [hasAccess] reads.
     */
    open fun selectDashboardData(ids: Collection<Long>): List<TimesheetDO> {
        return selectDashboardProjection("t.id IN :ids", "ids", ids)
    }

    /** One time sheet as [forEachSheetOfTasks] reads it: ids and times only. */
    class SheetTimes(
        val id: Long,
        val userId: Long?,
        val taskId: Long?,
        val kost2Id: Long?,
        val startTime: Date?,
        val stopTime: Date?,
    ) {
        val duration: Long
            get() = if (startTime != null && stopTime != null) stopTime.time - startTime.time else 0L
    }

    /**
     * Calls [action] for every (not deleted) time sheet booked on the given tasks (e.g. all structure elements below an
     * order's positions), read in pages of [pageSize] (by id), so the caller can sum them up without ever holding all
     * of them. No access check: the caller checks them with [hasUserSelectAccess] (by task and owner).
     */
    open fun forEachSheetOfTasks(taskIds: Collection<Long>, pageSize: Int = 10_000, action: (SheetTimes) -> Unit) {
        require(pageSize > 0) { "The page size must be positive: $pageSize" }
        taskIds.chunked(TASK_ID_CHUNK_SIZE).forEach { chunk ->
            var lastId = 0L
            while (true) {
                val page = persistenceService.executeQuery(
                    "SELECT t.id AS id, t.user.id AS userId, t.task.id AS taskId, t.kost2.id AS kost2Id," +
                            " t.startTime AS startTime, t.stopTime AS stopTime FROM TimesheetDO t" +
                            " WHERE t.task.id IN :taskIds AND t.deleted = false AND t.id > :lastId ORDER BY t.id",
                    Tuple::class.java,
                    "taskIds" to chunk,
                    "lastId" to lastId,
                    maxResults = pageSize,
                )
                page.forEach { tuple ->
                    action(
                        SheetTimes(
                            id = tuple.get("id") as Long,
                            userId = tuple.get("userId") as Long?,
                            taskId = tuple.get("taskId") as Long?,
                            kost2Id = tuple.get("kost2Id") as Long?,
                            startTime = tuple.get("startTime") as Date?,
                            stopTime = tuple.get("stopTime") as Date?,
                        )
                    )
                }
                if (page.size < pageSize) {
                    break
                }
                lastId = page.last().get("id") as Long
            }
        }
    }

    private fun selectDashboardProjection(where: String, param: String, values: Collection<Long>): List<TimesheetDO> {
        if (values.isEmpty()) {
            return emptyList()
        }
        return persistenceService.executeQueryBatched(
            "SELECT t.id AS id, t.user.id AS userId, t.task.id AS taskId, t.kost2.id AS kost2Id," +
                    " t.bookingGrant.id AS bookingGrantId, t.startTime AS startTime, t.stopTime AS stopTime," +
                    " t.tag AS tag, t.location AS location" +
                    " FROM TimesheetDO t WHERE $where AND t.deleted = false",
            Tuple::class.java,
            batchParam = param,
            batchValues = values,
        ).map { tuple ->
            TimesheetDO().also {
                it.id = tuple.get("id") as Long?
                it.user = (tuple.get("userId") as Long?)?.let { id -> PFUserDO().also { user -> user.id = id } }
                it.task = (tuple.get("taskId") as Long?)?.let { id -> TaskDO().also { task -> task.id = id } }
                it.kost2 = (tuple.get("kost2Id") as Long?)?.let { id -> Kost2DO().also { kost2 -> kost2.id = id } }
                it.bookingGrant = (tuple.get("bookingGrantId") as Long?)?.let { id ->
                    TaskBookingGrantDO().also { grant -> grant.id = id }
                }
                it.startTime = tuple.get("startTime") as Date?
                it.stopTime = tuple.get("stopTime") as Date?
                it.tag = tuple.get("tag") as String?
                it.location = tuple.get("location") as String?
            }
        }
    }

    /**
     * The booked time of each of the given sheets that overlaps another sheet of its user (shared costs actually used,
     * see [TimesheetOverlapUtils.overlapDurations]). The partners are loaded here (id, user, start and stop only), not
     * taken from [sheets]: a filtered list (e.g. by project) holds only one side of an overlap.
     *
     * No access check: only durations of the given (access-checked) sheets are returned, the partners are only
     * compared.
     *
     * @param sheets with id, user (id) and start/stop set, e.g. from [selectStatisticsData].
     * @return map of `timesheet.id` -> overlapping millis, only for sheets of [sheets] that overlap at all.
     */
    open fun getOverlapDurations(sheets: Collection<TimesheetDO>): Map<Long, Long> {
        val valid = sheets.filter { it.id != null && it.user?.id != null && it.startTime != null && it.stopTime != null }
        if (valid.isEmpty()) {
            return emptyMap()
        }
        val ids = valid.mapTo(HashSet()) { it.id!! }
        val result = HashMap<Long, Long>()
        valid.groupBy { it.user!!.id!! }.forEach { (userId, userSheets) ->
            val from = userSheets.minOf { it.startTime!! }
            val to = userSheets.maxOf { it.stopTime!! }
            val all = persistenceService.executeQuery(
                "SELECT t.id AS id, t.startTime AS startTime, t.stopTime AS stopTime FROM TimesheetDO t" +
                        " WHERE t.user.id = :userId AND t.deleted = false AND t.startTime < :to AND t.stopTime > :from",
                Tuple::class.java,
                Pair("userId", userId), Pair("from", from), Pair("to", to),
            ).map { tuple ->
                TimesheetDO().also {
                    it.id = tuple.get("id") as Long?
                    it.startTime = tuple.get("startTime") as Date?
                    it.stopTime = tuple.get("stopTime") as Date?
                }
            }
            TimesheetOverlapUtils.overlapDurations(all).forEach { (id, millis) ->
                if (id in ids) {
                    result[id] = millis
                }
            }
        }
        return result
    }

    /**
     * List of all years with time sheets of the given user: select min(startTime), max(startTime) from t_timesheet where
     * user=?.
     */
    open fun getYears(userId: Long?): IntArray {
        val minMaxDate = persistenceService.selectNamedSingleResult(
            TimesheetDO.SELECT_MIN_MAX_DATE_FOR_USER,
            Tuple::class.java,
            Pair("userId", userId),
        )
        return getYearsByTupleOfDate(minMaxDate)
    }

    /**
     * @param userId If null, then task will be set to null;
     * @see BaseDao.findOrLoad
     */
    open fun setUser(sheet: TimesheetDO, userId: Long?) {
        userId ?: return
        val user = userDao.findOrLoad(userId)
        sheet.user = user
    }

    /**
     * @param taskId If null, then task will be set to null;
     * @see TaskTree.getTaskById
     */
    open fun setTask(sheet: TimesheetDO, taskId: Long?) {
        val task = taskTree.getTaskById(taskId)
        sheet.task = task
    }

    /**
     * @param kost2Id If null, then kost2 will be set to null;
     * @see BaseDao.findOrLoad
     */
    open fun setKost2(sheet: TimesheetDO, kost2Id: Long?) {
        kost2Id ?: return
        val kost2 = kost2Dao.findOrLoad(kost2Id)
        sheet.kost2 = kost2
    }

    /**
     * Gets the available Kost2DO's for the given time sheet. The task must already be assigned to this time sheet.
     *
     * @return Available list of Kost2DO's or null, if not exist.
     */
    open fun getKost2List(timesheet: TimesheetDO?): List<Kost2DO>? {
        return if (timesheet?.taskId == null) {
            null
        } else taskTree.getKost2List(timesheet.taskId)
    }

    private fun buildQueryFilter(filter: TimesheetFilter): QueryFilter {
        val queryFilter = QueryFilter(filter)
        if (filter.userId != null) {
            queryFilter.add(eq("user.id", filter.userId))
        }
        if (filter.startTime != null && filter.stopTime != null) {
            queryFilter.add(
                and(
                    ge("stopTime", filter.startTime), le("startTime", filter.stopTime)
                )
            )
        } else if (filter.startTime != null) {
            queryFilter.add(ge("startTime", filter.startTime))
        } else if (filter.stopTime != null) {
            queryFilter.add(le("startTime", filter.stopTime))
        }
        if (filter.taskId != null) {
            if (filter.isRecursive) {
                val node = taskTree.getTaskNodeById(filter.taskId)!!
                val taskIds = node.descendantIds
                taskIds.add(node.id)
                queryFilter.add(isIn<Any>("task.id", taskIds))
                if (log.isDebugEnabled()) {
                    log.debug { "search in tasks: $taskIds" }
                }
            } else {
                queryFilter.add(eq("task.id", filter.taskId))
            }
        }
        if (filter.kost2Id != null) {
            queryFilter.add(eq("kost2.id", filter.kost2Id))
        }
        if (filter.orderType == OrderDirection.DESC) {
            queryFilter.addOrder(desc("startTime"))
        } else {
            queryFilter.addOrder(asc("startTime"))
        }
        if (log.isDebugEnabled()) {
            log.debug { ToStringBuilder.reflectionToString(filter) }
        }
        return queryFilter
    }

    /**
     * @see org.projectforge.framework.persistence.api.BaseDao.selectForSearchDao
     */
    override fun selectForSearchDao(filter: BaseSearchFilter, checkAccess: Boolean): List<TimesheetDO> {
        val timesheetFilter = TimesheetFilter(filter)
        if (filter.modifiedByUserId == null) {
            timesheetFilter.userId = ThreadLocalUserContext.loggedInUserId
        }
        return select(timesheetFilter, checkAccess)
    }

    /**
     * Gets the list filtered by the given filter.
     */
    @Throws(AccessException::class)
    override fun select(filter: BaseSearchFilter): List<TimesheetDO> {
        return internalGetList(filter, true)
    }

    fun internalGetList(
        filter: BaseSearchFilter?,
        checkAccess: Boolean,
    ): List<TimesheetDO> {
        val myFilter = if (filter is TimesheetFilter) {
            filter
        } else {
            TimesheetFilter(filter)
        }
        if (myFilter.stopTime != null) {
            val dateTime = from(myFilter.stopTime).endOfDay
            myFilter.stopTime = dateTime.utilDate
        }
        if (accessChecker.isLoggedInUserMemberOfGroup(
                ProjectForgeGroup.CONTROLLING_GROUP, ProjectForgeGroup.FINANCE_GROUP
            )
        ) {
            // Financial staff needs sometimes to query a lot of time sheets for exporting, statistics etc.
            myFilter.maxRows = 100000
        }
        val queryFilter = buildQueryFilter(myFilter)
        var result = select(queryFilter, checkAccess = checkAccess)
        if (myFilter.isOnlyBillable) {
            val list: List<TimesheetDO> = result
            result = ArrayList()
            for (entry in list) {
                if (entry.kost2?.kost2Art?.fakturiert == true) {
                    result.add(entry)
                }
            }
        }
        return result
    }

    /**
     * Rechecks the time sheet overlaps.
     */
    override fun afterInsertOrModify(obj: TimesheetDO, operationType: OperationType) {
        taskTree.resetTotalDuration(obj.taskId!!)
        if (obj.bookingGrant != null) {
            // Booked by a grant: maybe to be accepted, or accepted now.
            taskBookingGrantCache.pendingTimesheetsModified()
        }
    }

    /**
     * A time sheet booked by the user on an own task without group access to it, only by an ad hoc booking grant,
     * refers to the grant; it is to be accepted by the project management, if the grant was proposed by an employee
     * (see [TaskBookingGrantDO.acceptanceRequired]). Never taken from the client.
     */
    override fun onInsert(obj: TimesheetDO) {
        obj.bookingGrant = null
        obj.acceptancePending = false
        val grant = findOwnBookingGrant(obj, OperationType.INSERT) ?: return
        obj.bookingGrant = TaskBookingGrantDO().also { it.id = grant.id }
        obj.acceptancePending = grant.acceptanceRequired
    }

    /**
     * The grant the logged-in user books the own time sheet by: without group access to its task, only by an ad hoc
     * booking grant. Null otherwise.
     */
    private fun findOwnBookingGrant(obj: TimesheetDO, operationType: OperationType): TaskBookingGrantCache.Grant? {
        val user = ThreadLocalUserContext.loggedInUser ?: return null
        if (!accessChecker.userEquals(user, obj.user) ||
            accessChecker.hasPermission(user, obj.taskId, AccessType.OWN_TIMESHEETS, operationType, false)
        ) {
            return null
        }
        val zone = ThreadLocalUserContext.timeZone
        return taskBookingGrantCache.findGrant(
            user.id, obj.taskId, operationType,
            startDay = obj.startTime?.let { from(it, zone).localDate },
            stopDay = obj.stopTime?.let { from(it, zone).localDate },
            kost2Id = obj.kost2Id,
        )
    }

    /** The own time sheet of the logged-in user, on a task they book on by their groups. */
    private fun isBookedByOwnGroups(obj: TimesheetDO): Boolean {
        val user = ThreadLocalUserContext.loggedInUser ?: return false
        return accessChecker.userEquals(user, obj.user) &&
                accessChecker.hasPermission(user, obj.taskId, AccessType.OWN_TIMESHEETS, OperationType.UPDATE, false)
    }

    /**
     * Marking as deleted and undeleting copy the posted time sheet without [onUpdate]: the grant and the acceptance
     * are the stored ones as well, not the posted ones.
     */
    override fun onDelete(obj: TimesheetDO) {
        keepStoredBookingGrant(obj)
    }

    override fun onUndelete(obj: TimesheetDO) {
        keepStoredBookingGrant(obj)
    }

    private fun keepStoredBookingGrant(obj: TimesheetDO) {
        val id = obj.id ?: return
        val row = persistenceService.executeQuery(
            "SELECT g.id, t.acceptancePending FROM TimesheetDO t LEFT JOIN t.bookingGrant g WHERE t.id = :id",
            Array<Any?>::class.java,
            Pair("id", id),
        ).firstOrNull() ?: return
        obj.bookingGrant = (row[0] as? Number)?.toLong()?.let { grantId -> TaskBookingGrantDO().also { it.id = grantId } }
        obj.acceptancePending = row[1] == true
    }

    /**
     * Checks the start and stop time. If seconds or millis is not null, a RuntimeException will be thrown.
     */
    override fun onInsertOrModify(obj: TimesheetDO, operationType: OperationType) {
        validateTimestamp(obj.startTime, "startTime")
        validateTimestamp(obj.stopTime, "stopTime")
        validateTimeSavingsByAI(obj)?.let { throw UserException(it) }
        if (obj.duration < 60000) {
            throw UserException("timesheet.error.zeroDuration") // "Duration of time sheet must be at minimum 60s!
        }
        if (obj.duration > MAXIMUM_DURATION) {
            throw UserException("timesheet.error.maximumDurationExceeded")
        }
        Validate.isTrue(obj.startTime!!.before(obj.stopTime), "Stop time of time sheet is before start time!")
        
        // Perform final overlap check within transaction to prevent race conditions
        if (hasTimeOverlap(obj, true)) {
            throw UserException("timesheet.error.timeCollision")
        }
        if (operationType == OperationType.INSERT) {
            validateKost2(obj)
        }
        // An update is checked in onUpdate, as it needs the stored time sheet; a (un)delete keeps the booking.
    }

    override fun onUpdate(obj: TimesheetDO, dbObj: TimesheetDO) {
        // Never changed by the client: the grant stays, the acceptance is done by runAccepting only.
        obj.bookingGrant = dbObj.bookingGrant
        obj.acceptancePending = dbObj.acceptancePending
        if (reallocating.get() == true) {
            // Moved by the Kost2 reallocation: the booking grant and the acceptance stay as they are.
        } else if (accepting.get() == true && dbObj.acceptancePending) {
            if (!hasForeignTimesheetWriteAccess(ThreadLocalUserContext.requiredLoggedInUser, dbObj.taskId)) {
                throw AccessException("access.exception.noAccess")
            }
            obj.acceptancePending = false
        } else if (isBookingChanged(obj, dbObj)) {
            val grant = findOwnBookingGrant(obj, OperationType.UPDATE)
            if (grant != null) {
                // Booked anew by a grant (moved onto its task, or an accepted time sheet changed): maybe to be
                // accepted again.
                obj.bookingGrant = TaskBookingGrantDO().also { it.id = grant.id }
                if (grant.acceptanceRequired) {
                    obj.acceptancePending = true
                }
            } else if (isBookedByOwnGroups(obj)) {
                // Moved to a task the user books on anyway: nothing to accept (the grant stays, for reading).
                obj.acceptancePending = false
            }
        }
        if (compareValues(obj.taskId, dbObj.taskId) != 0) {
            taskTree.resetTotalDuration(dbObj.taskId!!)
        }
        if (reallocating.get() != true &&
            (compareValues(obj.taskId, dbObj.taskId) != 0 || compareValues(obj.kost2Id, dbObj.kost2Id) != 0)
        ) {
            validateKost2(obj)
        }
    }

    /** Whether the booking itself changes: task, cost unit or time. */
    private fun isBookingChanged(obj: TimesheetDO, dbObj: TimesheetDO): Boolean {
        return compareValues(obj.taskId, dbObj.taskId) != 0 || compareValues(obj.kost2Id, dbObj.kost2Id) != 0 ||
                obj.startTime?.time != dbObj.startTime?.time || obj.stopTime?.time != dbObj.stopTime?.time
    }

    /**
     * The cost 2 unit must be one the task may be booked on ([TaskTree.getKost2List]: active cost 2 units of
     * the task's project). Checked for a new time sheet and for a changed task or cost 2 unit only: an existing
     * booking stays editable (and deletable) after its cost 2 unit was deactivated or its project ended.
     *
     * The task's project (the nearest one in the task tree) must not be ended or deleted. Its cost 2 units are
     * ended then, but that alone doesn't block a booking: without any bookable cost 2 unit, the task would take
     * a time sheet without one, or the cost 2 units of an ancestor task's project ([TaskTree.getKost2List]).
     */
    private fun validateKost2(obj: TimesheetDO) {
        taskTree.getProjekt(obj.taskId)?.let { projekt ->
            if (projekt.status == ProjektStatus.ENDED || projekt.deleted) {
                throw UserException("timesheet.error.projectEnded")
            }
        }
        if (Configuration.instance.isCostConfigured) {
            val kost2List = taskTree.getKost2List(obj.taskId)
            val kost2Id = obj.kost2Id
            if (kost2Id == null) {
                // Check, if there is any cost definition in any descendant task:
                val taskNode = taskTree.getTaskNodeById(obj.taskId)
                if (taskNode != null) {
                    val descendents = taskNode.descendantIds
                    for (taskId in descendents) {
                        if (!taskTree.getKost2List(taskId).isNullOrEmpty()) {
                            // But Kost2 is available for sub task, so user should book his time sheet
                            // on a sub task with kost2s.
                            throw UserException("timesheet.error.kost2NeededChooseSubTask")
                        }
                    }
                }
            }
            if (!kost2List.isNullOrEmpty()) {
                if (kost2Id == null) {
                    throw UserException("timesheet.error.kost2Required")
                }
                var kost2IdFound = false
                kost2List.forEach { kost2 ->
                    if (isEqual(kost2Id, kost2.id)) {
                        kost2IdFound = true
                        return@forEach
                    }
                }
                if (!kost2IdFound) {
                    throw UserException("timesheet.error.invalidKost2") // Kost2Id of time sheet is not available in the task's kost2 list!
                }
            } else {
                if (kost2Id != null) {
                    throw UserException("timesheet.error.invalidKost2") // Kost2Id can't be given for task without any kost2 entries!
                }
            }
        }
    }

    override fun prepareHibernateSearch(obj: TimesheetDO, operationType: OperationType) {
        val user = obj.user
        if (user != null && !HibernateUtils.isFullyInitialized(user)) {
            obj.user = userGroupCache.getUser(user.id)
        }
        val task = obj.task
        if (task != null && !HibernateUtils.isFullyInitialized(task)) {
            obj.task = taskTree.getTaskById(task.id)
        }
    }

    fun validateTimeSavingsByAI(timesheet: TimesheetDO): String? {
        return validateTimeSavingsByAI(timesheet.timeSavedByAI, timesheet.timeSavedByAIUnit)
    }

    fun validateTimeSavingsByAI(timeSavedByAI: BigDecimal?, unit: TimesheetDO.TimeSavedByAIUnit?): String? {
        if (timeSavedByAI.isZeroOrNull()) {
            return null
        }
        unit ?: return "timesheet.ai.timeSavedByAI.error.unitMissing"
        if (unit == TimesheetDO.TimeSavedByAIUnit.PERCENTAGE) {
            if (timeSavedByAI!! < BigDecimal.ZERO || timeSavedByAI > BigDecimal(99)) {
                return "timesheet.ai.timeSavedByAI.error.invalidPercentage"
            }
        }
        // All values (also negative ones) are allowed for hours.
        return null
    }

    private fun validateTimestamp(date: Date?, name: String) {
        if (date == null) {
            return
        }
        val cal = Calendar.getInstance()
        cal.time = date
        Validate.isTrue(cal[Calendar.MILLISECOND] == 0, "Millis of $name is not 0!")
        Validate.isTrue(cal[Calendar.SECOND] == 0, "Seconds of $name is not 0!")
        val m = cal[Calendar.MINUTE]
        Validate.isTrue(m % 5 == 0, "Minutes of $name must be 00, 5, 10, ..., 55")
    }

    /**
     * Checks if the time sheet overlaps with another time sheet of the same user. Should be checked on every insert or
     * update (also undelete). For time collision detection deleted time sheets are ignored.
     *
     * Overlaps are allowed (no collision) for a pair of time sheets if at least one of the two time sheets is booked on
     * a shared cost element AND the two time sheets don't belong to the same project (booking overlapping time twice
     * inside the same project is always a forbidden double booking). A time sheet is booked on a shared cost element if
     * its cost unit says so ([Kost2DO.sharedCost]); if the cost unit doesn't say anything (null) or there is none, its
     * task decides ([TaskDO.allowTimeOverlap], inherited from ancestor tasks). A cost unit's explicit setting (true or
     * false) takes precedence over the task's one. See [TimesheetOverlapUtils] for the purpose (cost sharing between
     * projects/customers).
     *
     * Never allowed, shared or not:
     * - Two time sheets on the same cost unit, or on the same task if neither has a cost unit (e.g. a double vacation).
     * - Two time sheets on cost units of the same overlap group ([TimesheetOverlapGroups],
     *   [ConfigurationParam.TIMESHEET_OVERLAP_GROUPS], e.g. all cost units 6.*): a group counts like one
     *   project and takes precedence over the cost unit's project.
     *
     * @return true, if at least one overlapping time sheet is a forbidden collision.
     */
    open fun hasTimeOverlap(timesheet: TimesheetDO, throwException: Boolean): Boolean {
        val begin = System.currentTimeMillis()
        requireNotNull(timesheet.user)
        val queryFilter = QueryFilter()
        queryFilter.add(eq("user", timesheet.user!!))
        queryFilter.add(eq("deleted", false))
        timesheet.stopTime?.let { queryFilter.add(lt("startTime", it)) }
        timesheet.startTime?.let { queryFilter.add(gt("stopTime", it)) }
        if (timesheet.id != null) {
            // Update time sheet, do not compare with itself.
            queryFilter.add(ne("id", timesheet.id!!))
        }
        val list = select(queryFilter)
        // Find the first overlapping time sheet that is a real (forbidden) collision. Overlaps with shared cost
        // elements in other projects are allowed.
        val collision = list.firstOrNull { !isOverlapAllowed(timesheet, it) }
        val end = System.currentTimeMillis()
        log.info { "TimesheetDao.hasTimeOverlap took: " + (end - begin) + " ms." }
        if (collision != null) {
            if (throwException) {
                log.info { "Time sheet collision detected of time sheet $timesheet with existing time sheet $collision" }
                val startTime = DateHelper.formatIsoTimestamp(collision.startTime)
                val stopTime = DateHelper.formatIsoTimestamp(collision.stopTime)
                throw UserException(
                    "timesheet.error.timeperiodOverlapDetection", MessageParam(
                        collision.id
                    ), MessageParam(startTime), MessageParam(stopTime)
                )
            }
            return true
        }
        return false
    }

    /**
     * @return true, if the two time sheets, overlapping in time, are a forbidden collision as [hasTimeOverlap] refuses
     * it. The time sheets themselves aren't compared, the caller knows that they overlap. Only the ids of task and
     * cost unit are used (resolved by the caches), so detached time sheets with lazy cost units are fine.
     */
    open fun isCollision(timesheet: TimesheetDO, other: TimesheetDO): Boolean {
        return !isOverlapAllowed(timesheet, other)
    }

    private fun isOverlapAllowed(timesheet: TimesheetDO, other: TimesheetDO): Boolean {
        return isOverlapAllowed(timesheet.taskId, timesheet.kost2?.id, other.taskId, other.kost2?.id)
    }

    /**
     * @return true, if two time sheets of the given tasks and cost units are allowed to overlap in time (see
     * [hasTimeOverlap]): not on the same cost unit (or, without cost units, the same task), at least one of them booked
     * on a shared cost element (see [isSharedCost]) and not in the same project or overlap group (see [overlapKeyOf]).
     */
    private fun isOverlapAllowed(taskId: Long?, kost2Id: Long?, otherTaskId: Long?, otherKost2Id: Long?): Boolean {
        if (kost2Id != null || otherKost2Id != null) {
            if (kost2Id == otherKost2Id) {
                return false // Same cost unit => forbidden double booking.
            }
        } else if (taskId == otherTaskId) {
            return false // No cost units, same task => forbidden double booking.
        }
        if (!isSharedCost(taskId, kost2Id) && !isSharedCost(otherTaskId, otherKost2Id)) {
            return false
        }
        // Same project or overlap group => forbidden double booking. Time sheets without project and group (internal
        // tasks) never count as the same project.
        val key = overlapKeyOf(taskId, kost2Id) ?: return true
        return key != overlapKeyOf(otherTaskId, otherKost2Id)
    }

    /**
     * The start times of the time sheets of all users (deleted ones ignored) starting within [from] (inclusive) and
     * [to] (exclusive), by user id. One `SELECT` of two columns, no row hydration and no access check: for jobs
     * evaluating the bookings of all employees (e.g. the notification rule for missing time sheets).
     */
    open fun getStartTimesByUser(from: Date, to: Date): Map<Long, List<Date>> {
        val sql = "SELECT t.user.id AS userId, t.startTime AS startTime FROM TimesheetDO t" +
                " WHERE t.deleted = false AND t.startTime >= :from AND t.startTime < :to"
        val result = mutableMapOf<Long, MutableList<Date>>()
        persistenceService.executeQuery(sql, Tuple::class.java, Pair("from", from), Pair("to", to)).forEach { tuple ->
            val userId = tuple.get("userId") as Long? ?: return@forEach
            val startTime = tuple.get("startTime") as Date? ?: return@forEach
            result.getOrPut(userId) { mutableListOf() }.add(startTime)
        }
        return result
    }

    /** A time sheet without cost 2 unit, see [getTimesheetsWithoutKost2]. */
    class TimesheetWithoutKost2(val userId: Long, val taskId: Long?, val startTime: Date, val durationMillis: Long)

    /**
     * The time sheets without cost 2 unit of all users (deleted ones ignored) starting within [from] (inclusive) and
     * [to] (exclusive), by user id: booked on a task without cost 2 units, they are missing in the salary export. One
     * `SELECT` of four columns, no row hydration and no access check: for jobs (e.g. the notification rule).
     */
    open fun getTimesheetsWithoutKost2(from: Date, to: Date): Map<Long, List<TimesheetWithoutKost2>> {
        val sql = "SELECT t.user.id AS userId, t.task.id AS taskId, t.startTime AS startTime, t.stopTime AS stopTime" +
                " FROM TimesheetDO t WHERE t.deleted = false AND t.kost2 IS NULL AND t.startTime >= :from AND t.startTime < :to"
        val result = mutableMapOf<Long, MutableList<TimesheetWithoutKost2>>()
        persistenceService.executeQuery(sql, Tuple::class.java, Pair("from", from), Pair("to", to)).forEach { tuple ->
            val userId = tuple.get("userId") as Long? ?: return@forEach
            val startTime = tuple.get("startTime") as Date? ?: return@forEach
            val duration = (tuple.get("stopTime") as Date?)?.let { it.time - startTime.time }?.coerceAtLeast(0) ?: 0
            result.getOrPut(userId) { mutableListOf() }
                .add(TimesheetWithoutKost2(userId, tuple.get("taskId") as Long?, startTime, duration))
        }
        return result
    }

    /** A time sheet to be accepted, see [getTimesheetsToAccept]. */
    class TimesheetToAccept(val userId: Long, val taskId: Long, val durationMillis: Long)

    /**
     * The time sheets to be accepted by the project management ([TimesheetDO.acceptancePending]) of all users (deleted
     * ones ignored). One `SELECT` of four columns, no access check: for jobs (e.g. the notification rule).
     */
    open fun getTimesheetsToAccept(): List<TimesheetToAccept> {
        val sql = "SELECT t.user.id AS userId, t.task.id AS taskId, t.startTime AS startTime, t.stopTime AS stopTime" +
                " FROM TimesheetDO t WHERE t.deleted = false AND t.acceptancePending = true"
        return persistenceService.executeQuery(sql, Tuple::class.java).mapNotNull { tuple ->
            val userId = tuple.get("userId") as Long? ?: return@mapNotNull null
            val taskId = tuple.get("taskId") as Long? ?: return@mapNotNull null
            val startTime = tuple.get("startTime") as Date?
            val stopTime = tuple.get("stopTime") as Date?
            val duration = if (startTime != null && stopTime != null) (stopTime.time - startTime.time).coerceAtLeast(0) else 0
            TimesheetToAccept(userId, taskId, duration)
        }
    }

    /**
     * The ids of the given user's time sheets (deleted ones ignored) that collide in time with another of the user's
     * time sheets — the forbidden overlaps [hasTimeOverlap] refuses on save; an overlap released by a shared cost
     * element doesn't count. Sheets saved before that check existed (or imported) may still collide, this finds them:
     * the "only collisions" option of the time sheet list.
     *
     * One `SELECT` of five columns, no row hydration (a user may have many thousand sheets). [from]/[to] narrow it to
     * the sheets that may collide with one touching that window — widened by [MAXIMUM_DURATION], the longest a sheet
     * may last; null means unbounded. No access check: the caller filters an access checked result with it.
     */
    open fun getCollidingTimesheetIds(userId: Long, from: Date?, to: Date?): Set<Long> {
        val sql = StringBuilder(
            "SELECT t.id AS id, t.startTime AS startTime, t.stopTime AS stopTime, t.task.id AS taskId, t.kost2.id AS kost2Id" +
                    " FROM TimesheetDO t WHERE t.user.id = :userId AND t.deleted = false"
        )
        val params = mutableListOf<Pair<String, Any?>>(Pair("userId", userId))
        from?.let {
            sql.append(" AND t.stopTime >= :from")
            params.add(Pair("from", Date(it.time - MAXIMUM_DURATION)))
        }
        to?.let {
            sql.append(" AND t.startTime <= :to")
            params.add(Pair("to", Date(it.time + MAXIMUM_DURATION)))
        }
        sql.append(" ORDER BY t.startTime")
        val sheets = persistenceService.executeQuery(sql.toString(), Tuple::class.java, *params.toTypedArray())
            .mapNotNull { tuple ->
                val start = (tuple.get("startTime") as Date?)?.time ?: return@mapNotNull null
                val stop = (tuple.get("stopTime") as Date?)?.time ?: return@mapNotNull null
                CollisionCandidate(tuple.get("id") as Long, start, stop, tuple.get("taskId") as Long?, tuple.get("kost2Id") as Long?)
            }
        val result = mutableSetOf<Long>()
        // Sweep over the sheets sorted by start: the active ones are those still running at the current start, so
        // only sheets that really overlap are compared (a handful), not every pair.
        val active = mutableListOf<CollisionCandidate>()
        sheets.forEach { sheet ->
            active.removeAll { it.stop <= sheet.start }
            active.forEach { other ->
                // Strictly overlapping, as hasTimeOverlap (one ending when the other starts is no collision).
                if (sheet.stop > other.start && !isOverlapAllowed(sheet.taskId, sheet.kost2Id, other.taskId, other.kost2Id)) {
                    result.add(sheet.id)
                    result.add(other.id)
                }
            }
            active.add(sheet)
        }
        return result
    }

    private class CollisionCandidate(val id: Long, val start: Long, val stop: Long, val taskId: Long?, val kost2Id: Long?)

    /**
     * @return true, if a time sheet of the given task and cost unit is booked on a shared cost element: the cost
     * unit's own setting ([Kost2DO.sharedCost]) wins if set, otherwise the task's (inherited) one
     * ([TaskDO.allowTimeOverlap]). The cost unit is taken from the cache, so its current setting counts.
     */
    private fun isSharedCost(taskId: Long?, kost2Id: Long?): Boolean {
        return PfCaches.instance.getKost2(kost2Id)?.sharedCost ?: taskTree.isTimeOverlapAllowed(taskId)
    }

    /**
     * What "the same project" means for [isOverlapAllowed]: the overlap group of the cost unit
     * ([TimesheetOverlapGroups]), if it belongs to one, otherwise the project of the task or cost unit.
     *
     * @return null, if there is neither group nor project.
     */
    private fun overlapKeyOf(taskId: Long?, kost2Id: Long?): OverlapKey? {
        val kost2 = PfCaches.instance.getKost2(kost2Id)
        TimesheetOverlapGroups.current().groupOf(kost2)?.let { return OverlapKey.Group(it) }
        val projektId = taskTree.getProjekt(taskId)?.id ?: kost2?.projekt?.id ?: return null
        return OverlapKey.Projekt(projektId)
    }

    private sealed interface OverlapKey {
        data class Group(val index: Int) : OverlapKey
        data class Projekt(val id: Long) : OverlapKey
    }

    /**
     * return Always true, no generic select access needed for address objects.
     */
    override fun hasUserSelectAccess(user: PFUserDO, throwException: Boolean): Boolean {
        return true
    }

    override fun hasAccess(
        user: PFUserDO, obj: TimesheetDO?, oldObj: TimesheetDO?, operationType: OperationType, throwException: Boolean
    ): Boolean {
        require(obj != null) { "Given timesheet as obj parameter mustn't be null." }
        if (accessChecker.userEquals(user, obj.user)) {
            // Own time sheet: by the groups or by an ad hoc booking grant on the task.
            if (!accessChecker.hasPermission(user, obj.taskId, AccessType.OWN_TIMESHEETS, operationType, false) &&
                !isAllowedByBookingGrant(user, obj, oldObj, operationType) &&
                // Booked by a grant and moved by the project management: still readable.
                !(operationType == OperationType.SELECT && obj.bookingGrant != null)
            ) {
                if (throwException) {
                    throw AccessException(obj.taskId, AccessType.OWN_TIMESHEETS, operationType)
                }
                return false
            }
        } else {
            // Foreign time sheet
            if (accessChecker.isUserMemberOfGroup(user, ProjectForgeGroup.FINANCE_GROUP)) {
                return true
            }
            if (!accessChecker.hasPermission(
                    user, obj.taskId, AccessType.TIMESHEETS, operationType, throwException
                )
            ) {
                return false
            }
        }
        return if (operationType == OperationType.DELETE) {
            // UPDATE and INSERT is already checked, SELECT will be ignored.
            checkTimesheetProtection(user, obj, null, operationType, throwException)
        } else true
    }

    /**
     * Whether the user may book (or read) the own time sheet by an ad hoc booking grant on its task (see
     * [TaskBookingGrantCache.allows]): the grant is for exactly this task, not for its descendants. On an update, the
     * stored version must be allowed as well, a sheet can't be moved into the period of a grant.
     */
    private fun isAllowedByBookingGrant(
        user: PFUserDO, obj: TimesheetDO, oldObj: TimesheetDO?, operationType: OperationType,
    ): Boolean {
        fun allows(sheet: TimesheetDO): Boolean {
            if (!accessChecker.userEquals(user, sheet.user)) {
                return false
            }
            val zone = ThreadLocalUserContext.timeZone
            return taskBookingGrantCache.allows(
                user.id, sheet.taskId, operationType,
                startDay = sheet.startTime?.let { from(it, zone).localDate },
                stopDay = sheet.stopTime?.let { from(it, zone).localDate },
                kost2Id = sheet.kost2Id,
            )
        }
        return allows(obj) && (oldObj == null || oldObj.taskId != obj.taskId || allows(oldObj))
    }

    /**
     * Whether the user may edit the time sheets of others on the given task: a member of the finance group, an admin
     * or a member of a group with the right to update foreign time sheets ([AccessType.TIMESHEETS]) on it — as
     * [hasAccess] decides for the time sheet of another user. Who may grant ad hoc bookings on the task, too
     * ([org.projectforge.business.task.bookinggrant.TaskBookingGrantDao]).
     */
    open fun hasForeignTimesheetWriteAccess(user: PFUserDO, taskId: Long?): Boolean {
        taskId ?: return false
        if (accessChecker.isUserMemberOfGroup(user, ProjectForgeGroup.FINANCE_GROUP)) {
            return true
        }
        return accessChecker.hasPermission(user, taskId, AccessType.TIMESHEETS, OperationType.UPDATE, false)
    }

    /**
     * Runs the block accepting the updated time sheets booked by a grant proposed by an employee
     * ([TimesheetDO.acceptancePending]), with the changes given (e.g. another task or cost unit). Accepts who may edit
     * the time sheets of others on the stored task ([hasForeignTimesheetWriteAccess]), see [onUpdate]; a move is
     * checked like any update (the new task included). The history shows who accepted. A time sheet not to be accepted
     * is just updated.
     */
    open fun <T> runAccepting(block: () -> T): T {
        accepting.set(true)
        try {
            return block()
        } finally {
            accepting.remove()
        }
    }

    /**
     * Moves the time sheet to the given task and cost unit for the Kost2 reallocation of finance (applying or reverting
     * a run). Finance members only, also for their own time sheets: the time sheet protection
     * ([checkTimesheetProtection]), the bookability of the task and the cost unit of the task ([validateKost2]) aren't
     * checked, as the reallocation moves time sheets of months already exported (also of ended projects) and the
     * revert restores the old cost unit under the new task. Times are unchanged, the other checks of an update
     * ([onInsertOrModify]) remain. The history shows the change.
     * @throws AccessException if the logged-in user isn't a member of the finance group.
     */
    open fun reallocate(timesheet: TimesheetDO, task: TaskDO, kost2: Kost2DO?) {
        val user = ThreadLocalUserContext.requiredLoggedInUser
        if (!accessChecker.isUserMemberOfGroup(user, ProjectForgeGroup.FINANCE_GROUP)) {
            throw AccessException(
                user, "access.exception.userHasNotRight", ProjectForgeGroup.FINANCE_GROUP.key, OperationType.UPDATE,
            )
        }
        timesheet.task = task
        timesheet.kost2 = kost2
        reallocating.set(true)
        try {
            update(timesheet, checkAccess = false)
        } finally {
            reallocating.remove()
        }
    }

    /**
     * Accepts the time sheet, see [runAccepting].
     * @param obj The time sheet to store, its id is the one of the stored one.
     */
    open fun accept(obj: TimesheetDO) {
        runAccepting { update(obj) }
    }

    /**
     * User can always see his own time sheets. But if he has no access then the location and description values are
     * hidden (empty strings).
     */
    override fun hasUserSelectAccess(user: PFUserDO, obj: TimesheetDO, throwException: Boolean): Boolean {
        if (!hasAccess(user, obj, null, OperationType.SELECT, false)) {
            // User has no access by definition.
            if (accessChecker.userEquals(user, obj.user) || accessChecker.isUserMemberOfGroup(
                    user,
                    ProjectForgeGroup.PROJECT_MANAGER
                )
            ) {
                if (!accessChecker.userEquals(user, obj.user)) {
                    // Check protection of privacy for foreign time sheets:
                    val pathToRoot = taskTree.getPathToRoot(obj.taskId)
                    for (node in pathToRoot) {
                        if (node.task.protectionOfPrivacy) {
                            return false
                        }
                    }
                }
                // An user should see his own time sheets, but the values should be hidden.
                // A project manager should also see all time sheets, but the values should be hidden.
                // em.detach(obj)
                obj.description = HIDDEN_FIELD_MARKER
                obj.location = HIDDEN_FIELD_MARKER
                log.debug { "User has no access to own time sheet (or project manager): $obj" }
                return true
            }
        }
        return super.hasUserSelectAccess(user, obj, throwException)
    }

    /**
     * Whether [user] may see the time sheets of [ownerId] on [taskId], as [hasUserSelectAccess] decides for each of
     * them: the decision depends on the owner and the task only (own sheets always, foreign ones by the finance group,
     * the time sheet access to the task or as project manager without privacy protection), not on the times or the
     * booking grant of a sheet. So an aggregation over many sheets checks each (task, owner) pair once.
     */
    open fun hasUserSelectAccess(user: PFUserDO, taskId: Long, ownerId: Long): Boolean {
        val stub = TimesheetDO().also {
            it.task = TaskDO().also { task -> task.id = taskId }
            it.user = PFUserDO().also { owner -> owner.id = ownerId }
        }
        return hasUserSelectAccess(user, stub, false)
    }

    override fun hasHistoryAccess(user: PFUserDO, obj: TimesheetDO, throwException: Boolean): Boolean {
        return hasAccess(user, obj, null, OperationType.SELECT, throwException)
    }

    override fun hasUpdateAccess(
        user: PFUserDO, obj: TimesheetDO, dbObj: TimesheetDO?, throwException: Boolean
    ): Boolean {
        requireNotNull(dbObj)
        requireNotNull(dbObj.taskId)
        requireNotNull(obj.taskId)
        if (!hasAccess(user, obj, dbObj, OperationType.UPDATE, throwException)) {
            return false
        }
        if (dbObj.userId != obj.userId) {
            // User changes the owner of the time sheet:
            if (!hasAccess(user, dbObj, null, OperationType.DELETE, throwException)) {
                // Deleting of time sheet of another user is not allowed.
                return false
            }
        }
        if (dbObj.taskId != obj.taskId) {
            // User moves the object to another task:
            if (!hasAccess(user, obj, null, OperationType.INSERT, throwException)) {
                // Inserting of object under new task not allowed.
                return false
            }
            if (!hasAccess(user, dbObj, null, OperationType.DELETE, throwException)) {
                // Deleting of object under old task not allowed.
                return false
            }
        }
        if (hasTimeOverlap(obj, throwException)) {
            return false
        }
        var result = checkTimesheetProtection(user, obj, dbObj, OperationType.UPDATE, throwException)
        if (result) {
            result = checkTaskBookable(obj, dbObj, OperationType.UPDATE, throwException)
        }
        return result
    }

    override fun hasInsertAccess(user: PFUserDO, obj: TimesheetDO?, throwException: Boolean): Boolean {
        requireNotNull(obj) { "Given timesheet as obj parameter mustn't be null." }
        if (!hasAccess(user, obj, null, OperationType.INSERT, throwException)) {
            return false
        }
        if (hasTimeOverlap(obj, throwException)) {
            return false
        }
        var result = checkTimesheetProtection(user, obj, null, OperationType.INSERT, throwException)
        if (result) {
            result = checkTaskBookable(obj, null, OperationType.INSERT, throwException)
        }
        return result
    }

    /**
     * Checks whether the time sheet is book-able or not. The checks are:
     *
     *  1. Only for update mode: If the time sheet is unmodified in start and stop time, kost2, task and user then return
     * true without further checking.
     *  1. Is the task or any of the ancestor tasks closed or deleted?
     *  1. Has the task or any of the ancestor tasks the TimesheetBookingStatus.TREE_CLOSED?
     *  1. Is the task not a leaf node and is its effective booking status ONLY_LEAFS? The effective status
     * is the one of the nearest explicitly configured node (walking up the ancestors while INHERIT), so an
     * intermediate node with children can be re-enabled for booking by setting it explicitly to OPENED.
     *  1. Does any of the descendant task node has an assigned order position?
     *
     *
     * @param timesheet    The time sheet to insert or update.
     * @param oldTimesheet The origin time sheet from the data base (could be null, if no update is done).
     * @return True if none of the rules above matches.
     */
    @JvmOverloads
    open fun checkTaskBookable(
        timesheet: TimesheetDO,
        oldTimesheet: TimesheetDO?,
        operationType: OperationType,
        throwException: Boolean,
        checkTaskTreeRefresh: Boolean = false,
    ): Boolean {
        if (operationType == OperationType.UPDATE) {
            if (timesheet.startTime!!.time == oldTimesheet!!.startTime!!.time && timesheet.stopTime!!.time == oldTimesheet.stopTime!!.time && timesheet.kost2Id == oldTimesheet.kost2Id && timesheet.taskId == oldTimesheet.taskId && timesheet.userId == oldTimesheet.userId) {
                // Only minor fields are modified (description, location etc.).
                return true
            }
        }
        return checkTaskBookable(taskTree.getTaskNodeById(timesheet.taskId, checkTaskTreeRefresh)!!, throwException)
    }

    /**
     * The task part of [checkTaskBookable] (without the update short-cut): may time sheets be booked on the given
     * task at all?
     */
    open fun checkTaskBookable(taskNode: TaskNode, throwException: Boolean): Boolean {
        // 1. Is the task or any of the ancestor tasks closed, deleted or has the booking status TREE_CLOSED?
        var node: TaskNode? = taskNode
        do {
            val task = node!!.task
            var errorMessage: String? = null
            if (task.deleted) {
                errorMessage = "timesheet.error.taskNotBookable.taskDeleted"
            } else if (!task.status.isIn(TaskStatus.O, TaskStatus.N)) {
                errorMessage = "timesheet.error.taskNotBookable.taskNotOpened"
            } else if (task.timesheetBookingStatus == TimesheetBookingStatus.TREE_CLOSED) {
                errorMessage = "timesheet.error.taskNotBookable.treeClosedForBooking"
            }
            if (errorMessage != null) {
                if (throwException) {
                    throw AccessException(errorMessage, task.title + " (#" + task.id + ")")
                }
                return false
            }
            node = node.parent
        } while (node != null)
        // 2. Determine the effective booking status: start with the task's own status and walk up the
        // ancestors as long as the status is INHERIT. The first explicitly set status wins, so an
        // explicit status on a nearer (descendant) node overrides the setting of a higher ancestor.
        var bookingStatus = taskNode.task.timesheetBookingStatus
        node = taskNode
        while (bookingStatus == TimesheetBookingStatus.INHERIT && node?.parent != null) {
            node = node.parent
            bookingStatus = node.task.timesheetBookingStatus
        }
        // 2a. Has the effective booking status NO_BOOKING?
        if (bookingStatus == TimesheetBookingStatus.NO_BOOKING) {
            if (throwException) {
                throw AccessException(
                    "timesheet.error.taskNotBookable.taskClosedForBooking",
                    taskNode.task.title + " (#" + taskNode.id + ")"
                )
            }
            return false
        }
        if (taskNode.hasChildren()) {
            // 3. Is the task not a leaf node and is its effective booking status ONLY_LEAFS?
            // Because the effective status is inherited from the nearest explicitly configured node
            // (see above), an intermediate node can be re-enabled for booking by explicitly setting it
            // (e.g. to OPENED), even if a higher ancestor is set to ONLY_LEAFS.
            if (bookingStatus == TimesheetBookingStatus.ONLY_LEAFS) {
                if (throwException) {
                    throw AccessException(
                        "timesheet.error.taskNotBookable.onlyLeafsAllowedForBooking",
                        taskNode.task.title + " (#" + taskNode.id + ")"
                    )
                }
                return false
            }
            // 4. Does any of the descendant task node has an assigned order position?
            for (child in taskNode.children) {
                if (taskTree.hasOrderPositions(child.id, true)) {
                    if (throwException) {
                        throw AccessException(
                            "timesheet.error.taskNotBookable.orderPositionsFoundInSubTasks",
                            taskNode.task.title + " (#" + taskNode.id + ")"
                        )
                    }
                    return false
                }
            }
        }
        return true
    }

    /**
     * Checks if there exists any time sheet protection on the corresponding task or one of the ancestor tasks. If the
     * times sheet is protected and the duration of this time sheet is modified, and AccessException will be thrown. <br></br>
     * Checks insert, update and delete operations. If an existing time sheet has to be modified, the check will only be
     * done, if any modifications of the time stamps is done (e. g. descriptions of the task are allowed if the start and
     * stop time is untouched).
     *
     * @param oldTimesheet   (null for delete and insert)
     * @param throwException If true and the time sheet protection is violated then an AccessException will be thrown.
     * @return true, if no time sheet protection is violated or if the logged in user is member of the finance group.
     * @see ProjectForgeGroup.FINANCE_GROUP
     */
    open fun checkTimesheetProtection(
        user: PFUserDO?,
        timesheet: TimesheetDO,
        oldTimesheet: TimesheetDO?,
        operationType: OperationType,
        throwException: Boolean
    ): Boolean {
        if (accessChecker.isUserMemberOfGroup(user, ProjectForgeGroup.FINANCE_GROUP) && !accessChecker.userEquals(
                user,
                timesheet.user
            )
        ) {
            // Member of financial group are able to book foreign time sheets.
            return true
        }
        if (operationType == OperationType.UPDATE) {
            if (timesheet.startTime!!.time == oldTimesheet!!.startTime!!.time && timesheet.stopTime!!.time == oldTimesheet.stopTime!!.time && timesheet.kost2Id == oldTimesheet.kost2Id) {
                return true
            }
        }
        val taskNode = taskTree.getTaskNodeById(timesheet.taskId)
        requireNotNull(taskNode)
        val list = taskNode.pathToRoot
        list.add(0, taskTree.rootTaskNode)
        for (node in list) {
            val date = node.task.protectTimesheetsUntil ?: continue
            val dateTime = from(date).endOfDay
            //New and existing startdate have to be checked for protection
            if (oldTimesheet != null && oldTimesheet.startTime!!.before(dateTime.utilDate) || timesheet.startTime!!.before(
                    dateTime.utilDate
                )
            ) {
                if (throwException) {
                    throw AccessException(
                        "timesheet.error.timesheetProtectionVioloation",
                        node.task.title + " (#" + node.taskId + ")",
                        DateHelper.formatIsoDate(dateTime.utilDate)
                    )
                }
                return false
            }
        }
        return true
    }

    /**
     * Get all locations of the user's time sheet (not deleted ones) with modification date within last year.
     */
    @Deprecated("Used by deprecated Wicket pages.")
    open fun getLocationAutocompletion(searchString: String?): List<String> {
        checkLoggedInUserSelectAccess()
        val oneYearAgo = now().minusDays(365)
        return persistenceService.executeNamedQuery(
            TimesheetDO.SELECT_USED_LOCATIONS_BY_USER_AND_LOCATION_SEARCHSTRING,
            String::class.java,
            Pair("lastUpdate", oneYearAgo.utilDate),
            Pair("locationSearch", "%${searchString?.lowercase() ?: ""}%"),
            Pair("userId", ThreadLocalUserContext.loggedInUserId),
        )
    }

    /**
     * Get all used references of time sheets with given task id or used in any sub task.
     */
    open fun getUsedReferences(taskId: Long): List<String> {
        checkLoggedInUserSelectAccess()
        return persistenceService.executeNamedQuery(
            TimesheetDO.SELECT_REFERENCES_BY_TASK_ID,
            String::class.java,
            Pair("taskIds", taskTree.getAncestorAndDescendantTaskIs(taskId, true)),
        )
    }

    open fun getUsedReferences(taskId: Long, search: String?): List<String> {
        return AutoCompletionUtils.filter(getUsedReferences(taskId), search)
    }

    /**
     * Get all locations of the user's time sheet (not deleted ones) with modification date within last year.
     *
     * @param sinceDate Limit the result to the recent locations of time sheet updated after sinceDate.
     * @return result as Json object.
     */
    open fun getRecentLocation(sinceDate: Date?): Collection<String> {
        checkLoggedInUserSelectAccess()
        log.debug { "Get recent locations from the database." }
        return persistenceService.executeNamedQuery(
            TimesheetDO.SELECT_RECENT_USED_LOCATIONS_BY_USER_AND_LAST_UPDATE,
            String::class.java,
            Pair("userId", ThreadLocalUserContext.requiredLoggedInUserId),
            Pair("lastUpdate", sinceDate),
        )
    }

    override fun newInstance(): TimesheetDO {
        return TimesheetDO()
    }

    companion object {
        /** The task ids per query of [forEachSheetOfTasks], well below PostgreSQL's bind-parameter limit. */
        private const val TASK_ID_CHUNK_SIZE = 1_000

        /**
         * Maximum allowed duration of time sheets is 14 hours.
         */
        const val MAXIMUM_DURATION = (1000 * 3600 * 14).toLong()
        const val HIDDEN_FIELD_MARKER = "[...]"

        private val DEFAULT_SORT_PROPERTIES = arrayOf(desc("startTime"))

        private val ADDITIONAL_SEARCH_FIELDS = arrayOf(
            "user.id",
            "user.username",
            "user.firstname",
            "user.lastname",
            "kost2.description",
            "kost2.projekt.name"
        )
    }
}
