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

package org.projectforge.rest

import jakarta.servlet.http.HttpServletRequest
import jakarta.validation.Valid
import org.projectforge.business.PfCaches
import org.projectforge.business.configuration.ConfigurationService
import org.projectforge.business.fibu.kost.KostCache
import org.projectforge.business.fibu.kost.ProjektCache
import org.projectforge.business.system.SystemInfoCache
import org.projectforge.business.task.TaskDao
import org.projectforge.business.task.TaskNode
import org.projectforge.business.task.TaskTree
import org.projectforge.business.task.bookinggrant.TaskBookingGrantDao
import org.projectforge.business.timesheet.*
import org.projectforge.business.user.service.UserService
import org.projectforge.framework.access.OperationType
import org.projectforge.framework.configuration.ApplicationContextProvider
import org.projectforge.framework.configuration.Configuration
import org.projectforge.framework.i18n.translate
import org.projectforge.framework.persistence.api.MagicFilter
import org.projectforge.framework.persistence.api.MagicFilterEntry
import org.projectforge.framework.persistence.api.QueryFilter
import org.projectforge.framework.persistence.api.SortProperty
import org.projectforge.framework.persistence.api.impl.CustomResultFilter
import org.projectforge.framework.persistence.user.api.ThreadLocalUserContext
import org.projectforge.framework.time.*
import org.projectforge.framework.utils.MarkdownBuilder
import org.projectforge.framework.utils.NumberHelper
import org.projectforge.jira.JiraUtils
import org.projectforge.model.rest.RestPaths
import org.projectforge.rest.calendar.CalendarServicesRest
import org.projectforge.rest.calendar.TeamEventEntityRest
import org.projectforge.rest.config.Rest
import org.projectforge.rest.core.AbstractDTOEntityRest
import org.projectforge.rest.core.AccessChecked
import org.projectforge.rest.core.RestButtonEvent
import org.projectforge.rest.core.RestHelper
import org.projectforge.rest.core.ResultSet
import org.projectforge.rest.core.aggrid.GridState
import org.projectforge.rest.core.getObjectList
import org.projectforge.rest.core.saveOrUpdate
import org.projectforge.rest.dto.*
import org.projectforge.rest.dto.datatable.DataTableStateRequest
import org.projectforge.rest.fibu.BusinessUnitChecklistFilter
import org.projectforge.rest.fibu.CustomerChecklistFilter
import org.projectforge.rest.fibu.CustomerRow
import org.projectforge.rest.fibu.ProjectChecklistFilter
import org.projectforge.rest.fibu.ViaProjectCriteria
import org.projectforge.rest.fibu.customerRowsOf
import org.projectforge.rest.fibu.projectCustomersOf
import org.projectforge.rest.fibu.removeTextFilters
import org.projectforge.rest.task.Consumption
import org.projectforge.rest.task.TaskServicesRest
import org.projectforge.rest.timesheet.TimesheetDashboard
import org.projectforge.rest.timesheet.TimesheetDashboardBuilder
import org.projectforge.ui.*
import org.projectforge.ui.filter.Kost2FilterUtils
import org.projectforge.ui.filter.UIFilterBooleanElement
import org.projectforge.ui.filter.UIFilterElement
import org.projectforge.ui.filter.UIFilterListValue
import org.projectforge.ui.filter.UIFilterObjectElement
import org.projectforge.ui.filter.addLeading
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.core.io.ByteArrayResource
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.*
import org.springframework.web.server.ResponseStatusException
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.*

/**
 * The time sheets, served to the hand built list and edit page of projectforge-next and its calendar (layout
 * free, see [AbstractDTOEntityRest]). A clone is saved right away ([CloneSupport.AUTOSAVE]).
 */
@RestController
@RequestMapping("${Rest.URL}/timesheet")
class TimesheetEntityRest : AbstractDTOEntityRest<TimesheetDO, Timesheet, TimesheetDao>(
    TimesheetDao::class.java, "timesheet.title",
    cloneSupport = CloneSupport.AUTOSAVE
) {
    private val dateTimeFormatter = DateTimeFormatter.instance()

    @Autowired
    private lateinit var caches: PfCaches

    @Autowired
    private lateinit var kostCache: KostCache

    @Autowired
    private lateinit var projektCache: ProjektCache

    @Autowired
    private lateinit var configurationService: ConfigurationService

    @Autowired
    private lateinit var userService: UserService

    @Autowired
    private lateinit var teamEventRest: TeamEventEntityRest

    @Autowired
    private lateinit var taskTree: TaskTree

    @Autowired
    private lateinit var timesheetRecentService: TimesheetRecentService

    @Autowired
    private lateinit var dayBookingService: TimesheetDayBookingService

    @Autowired
    private lateinit var taskBookingGrantDao: TaskBookingGrantDao

    @Autowired
    private lateinit var timesheetDao: TimesheetDao

    @Autowired
    private lateinit var taskDao: TaskDao

    @Autowired
    private lateinit var timesheetExport: TimesheetExport

    @Autowired
    private lateinit var timesheetListPdfExport: TimesheetListPdfExport

    /**
     * For exporting list of timesheets.
     */
    @Suppress("unused")
    private class Timesheet4ListExport(
        val timesheet: Timesheet,
        val id: Long, // Needed for history Service
        val weekOfYear: String,
        val dayName: String,
        val timePeriod: String,
        val duration: String,
        /** Duration in millis, used by the client only for sorting the [duration] column. */
        val durationMillis: Long,
        val aiTimeSavings: String,
        val deleted: Boolean? = null,
    )

    /**
     * For exporting recent timesheets for copying for new time sheets.
     */
    @Suppress("unused")
    class RecentTimesheets(
        val timesheets: List<Timesheet>,
        val cost2Visible: Boolean
    )

    /**
     * The aggregates of the whole timesheet list for a hand-built page that formats nothing itself: the summed
     * duration (already formatted in the user's locale, taken as-is), its raw millis for a client that wants to
     * add it up itself, — only where the installation tracks it — the share of time saved by AI, and the booked
     * time overlapping other sheets of the same user (shared costs actually used, see
     * [TimesheetDao.getOverlapDurations]) with its share of the total duration (both null if there is none). The typed counterpart of the [resultInfo] markdown the legacy React list reads (see
     * [ResultSet.statistics]).
     */
    @Suppress("unused")
    class TimesheetListStatistics(
        val totalDurationMillis: Long,
        val totalDuration: String,
        val aiEnabled: Boolean,
        val aiPercentage: String?,
        val sharedCostDurationMillis: Long = 0,
        val sharedCostDuration: String? = null,
        val sharedCostPercentage: String? = null,
    )

    /**
     * Returning a non-null DTO opts the next list into the lean row: [createListRow] then fills only the
     * list's columns via [Timesheet.copyFrom4ListRow] instead of the whole [transformFromDB] DTO (see
     * [org.projectforge.rest.core.AbstractDTOEntityRest.createListRow]). Any other client gets its own row
     * shape, see [postProcessResultSet].
     */
    override fun newDTO(): Timesheet {
        return Timesheet()
    }

    override fun transformFromDB(obj: TimesheetDO, editMode: Boolean): Timesheet {
        val timesheet = Timesheet()
        caches.initialize(obj)
        timesheet.copyFrom(obj)
        timesheet.timeSavingsByAIEnabled = baseDao.timeSavingsByAIEnabled
        timesheet.timeSavingsByAINote = timeSavingsByAINote()
        timesheet.tags = timesheetDao.getTags(timesheet.tag)
        if (editMode && obj.acceptancePending) {
            val user = ThreadLocalUserContext.requiredLoggedInUser
            val proposedBy = obj.bookingGrant?.id?.let { taskBookingGrantDao.selectGrantedByUserIds(listOf(it))[it] }
            timesheet.acceptance = Timesheet.Acceptance(
                proposedByName = caches.getUser(proposedBy)?.getFullname(),
                mayAccept = timesheetDao.hasForeignTimesheetWriteAccess(user, obj.taskId),
            )
        } else if (obj.acceptancePending) {
            timesheet.acceptance = Timesheet.Acceptance()
        }
        // PFDay.fromOrNull(timesheet.startTime)
        return timesheet
    }

    override fun transformForDB(dto: Timesheet): TimesheetDO {
        val timesheetDO = TimesheetDO()
        dto.copyTo(timesheetDO)
        if (timesheetDO.kost2 != null && baseDao.getKost2List(timesheetDO).isNullOrEmpty()) {
            // Work around: if kost 2 was selected in client before new task without kost2 assignments was chosen,
            // the former kost2 selection will be sent by the client.
            timesheetDO.kost2 = null
        }
        return timesheetDO
    }


    override fun newBaseDTO(request: HttpServletRequest?): Timesheet {
        val sheet = Timesheet()
        val startTimeEpochSeconds = RestHelper.parseLong(request, "start")
        val endTimeEpochSeconds = RestHelper.parseLong(request, "end")
        if (startTimeEpochSeconds != null) {
            val start = PFDateTime.fromOrNow(startTimeEpochSeconds)
            sheet.startTime = start.sqlTimestamp
        }
        if (endTimeEpochSeconds != null) {
            val stop = PFDateTime.fromOrNow(endTimeEpochSeconds)
            sheet.stopTime = stop.sqlTimestamp
        }
        val userId = RestHelper.parseLong(request, "userId") // Optional parameter given to edit page
        sheet.user = User.getUser(userId)
        // Optional: preset the task, as the task form's "add a time sheet" cross-link does (timesheetAddHref).
        // A chosen task wins over the most-recent-sheet task below, and its cost unit is left for the form to
        // resolve (task-kost2-section auto-selects the single matching one) — the recent kost2 may belong to
        // another task.
        val taskId = RestHelper.parseLong(request, "taskId")
        val recentEntry = timesheetRecentService.getRecentTimesheet()
        if (recentEntry != null) {
            if (taskId == null && recentEntry.taskId != null) {
                sheet.task = Task.getTask(recentEntry.taskId)
                if (recentEntry.kost2Id != null) {
                    sheet.kost2 = Kost2.getkost2(recentEntry.kost2Id)
                }
            }
            sheet.location = recentEntry.location
            sheet.reference = recentEntry.reference
            sheet.tag = recentEntry.tag
            sheet.description = recentEntry.description
            recentEntry.timeSavedByAIUnit?.let {
                sheet.timeSavedByAIUnit = it
            }
            if (sheet.user == null && recentEntry.userId != null) {
                sheet.user = User.getUser(recentEntry.userId)
            }
        }
        if (taskId != null) {
            sheet.task = Task.getTask(taskId)
            // The cost unit and the texts of a stopped timer (TimesheetTimerRest): they win over the recent sheet.
            RestHelper.parseLong(request, "kost2Id")?.let { sheet.kost2 = Kost2.getkost2(it) }
        }
        request?.let { req ->
            fun text(name: String, maxLength: Int) = req.getParameter(name)?.take(maxLength)
            text("description", 4000)?.let { sheet.description = it }
            text("location", 255)?.let { sheet.location = it }
            text("reference", 255)?.let { sheet.reference = it }
            text("tag", 255)?.let { sheet.tag = it }
        }
        if (sheet.user == null) {
            sheet.user = User.getUser(ThreadLocalUserContext.loggedInUserId) // Use current user.
        }
        sheet.timeSavingsByAIEnabled = baseDao.timeSavingsByAIEnabled
        sheet.timeSavingsByAINote = timeSavingsByAINote()
        sheet.tags = timesheetDao.getTags(sheet.tag)
        // A timesheet created from the calendar is snapped, defaulted to firstHour and rolled to the day's
        // last sheet (see presetStartStopTime).
        request?.let { presetStartStopTime(it, sheet) }
        return sheet
    }

    /**
     * The copy keeps the sheet's user if the logged-in user may book time sheets for them on its task (e.g. a
     * project manager or the finance group re-booking a member's time in the calendar); otherwise, as
     * Wicket's TimesheetEditPage.cloneData did, it falls back to the logged-in user.
     */
    override fun prepareClone(dto: Timesheet): Timesheet {
        super.prepareClone(dto)
        val loggedInUser = ThreadLocalUserContext.loggedInUser
        val keepUser = loggedInUser != null && dto.user?.id != null && dto.task?.id != null &&
                baseDao.hasAccess(loggedInUser, transformForDB(dto), null, OperationType.INSERT, false)
        if (!keepUser) {
            dto.user = User.getUser(ThreadLocalUserContext.loggedInUserId)
        }
        return dto
    }

    override fun validate(validationErrors: MutableList<ValidationError>, dto: Timesheet) {
        // The generic validation ignores required on references (@ManyToOne), and without a task
        // TimesheetDao.hasUpdateAccess fails with an IllegalArgumentException (500 instead of a field error).
        if (dto.task?.id == null) {
            validationErrors.add(ValidationError.createFieldRequired(TimesheetDO::class.java, "task"))
        } else if (dto.kost2?.id == null && Configuration.instance.isCostConfigured &&
            !taskTree.getKost2List(dto.task?.id).isNullOrEmpty()
        ) {
            // As TimesheetDao.validateKost2, but as field error and before the access check: a user booking by an ad
            // hoc grant restricted to cost units would otherwise get an access violation for the missing cost unit.
            validationErrors.add(ValidationError(translate("timesheet.error.kost2Required"), fieldId = "kost2"))
        }
        if (baseDao.timeSavingsByAIEnabled) {
            timesheetDao.validateTimeSavingsByAI(dto.timeSavedByAI, dto.timeSavedByAIUnit)?.let {
                validationErrors.add(ValidationError(translate(it), fieldId = "timeSavedByAI"))
            }
        }
    }

    override fun onAfterEdit(request: HttpServletRequest, obj: TimesheetDO, postData: PostData<Timesheet>, event: RestButtonEvent): ResponseAction {
        // Save time sheet as recent time sheet
        val timesheet = postData.data
        timesheetRecentService.addRecentTimesheet(transformForDB(timesheet))
        val responseAction = CalendarServicesRest.redirectToCalendarWithDate(obj.startTime, event)
        if ((event == RestButtonEvent.SAVE || event == RestButtonEvent.UPDATE)
            && obj.kost2 == null && Configuration.instance.isWarnMissingKost2
        ) {
            // Allowed (the task has no cost 2 units yet), but missing in the salary export: the user should get one.
            responseAction.message = ResponseAction.Message("timesheet.warning.kost2Missing", color = UIColor.WARNING)
        }
        return responseAction
    }

    override fun postProcessResultSet(
        resultSet: ResultSet<TimesheetDO>,
        request: HttpServletRequest,
        magicFilter: MagicFilter,
    ): ResultSet<*> {
        // Two clients, two row shapes: the hand-built next list reads a flat row (TimesheetListRow, with
        // top-level task/user/times/texts), while the legacy React list reads the nested Timesheet4ListExport
        // with its pre-formatted week/day/period/duration columns. useListRow is the framework's switch (next
        // client of a migrated entity vs. the rest, see AbstractEntityRest.useListRow).
        val leanRows = useListRow(request)
        val list: List<Any> = resultSet.resultSet.map {
            if (leanRows) {
                // The flat row the hand-built next list reads: its plain columns via the shared lean-row
                // path (newDTO + Timesheet.copyFrom4ListRow, task/user/kost2 from the caches, no N+1), plus
                // the same pre-formatted week/day/period/duration/AI columns the legacy export below builds —
                // here on the flat row instead of a nested one, formatted in the user's locale and working-day
                // config so the hand-built page renders them as-is.
                createListRow(it).also { row ->
                    val day = PFDay.fromOrNull(it.startTime)
                    row.weekOfYear = DateTimeFormatter.formatWeekOfYear(it.startTime)
                    row.dayName = day?.dayOfWeekAsShortString ?: "??"
                    row.formattedTimePeriod = dateTimeFormatter.getFormattedTimePeriodOfDay(it.timePeriod)
                    row.formattedDuration = dateTimeFormatter.getFormattedDuration(it.timePeriod)
                    row.durationMillis = it.duration
                    if (baseDao.timeSavingsByAIEnabled) {
                        row.aiTimeSavings = AITimeSavings.getFormattedTimeSavedByAI(it)
                    }
                }
            } else {
                // Populate task, user and kost2 from the in-memory caches by their FK ids (as transformFromDB
                // does for the single entity) before copyFrom dereferences them: otherwise each row would lazy
                // load its task from the DB, an N+1 over the page (getListByIds loads by IN(...), see getListPage).
                caches.initialize(it)
                val timesheet = Timesheet()
                timesheet.copyFrom(it)
                val day = PFDay.fromOrNull(it.startTime)
                Timesheet4ListExport(
                    timesheet,
                    id = it.id!!,
                    weekOfYear = DateTimeFormatter.formatWeekOfYear(it.startTime),
                    dayName = day?.dayOfWeekAsShortString ?: "??",
                    timePeriod = dateTimeFormatter.getFormattedTimePeriodOfDay(it.timePeriod),
                    duration = dateTimeFormatter.getFormattedDuration(it.timePeriod),
                    durationMillis = it.duration,
                    aiTimeSavings = if (baseDao.timeSavingsByAIEnabled) {
                        AITimeSavings.getFormattedTimeSavedByAI(it)
                    } else "",
                    deleted = timesheet.deleted,
                )
            }
        }
        // Carry the paging fields through: for a server-side paged result (POST listPage) totalSize is the
        // size of the whole result, not of this page, and offset being set is what tells the client it holds
        // one page (see ResultSet, AbstractDTOEntityRest.postProcessResultSet). For the non-paged POST list
        // offset stays null and totalSize is this page, which is the whole result.
        val myResultSet = ResultSet(
            list,
            resultSet,
            totalSize = resultSet.totalSize ?: list.size,
            magicFilter = magicFilter,
            offset = resultSet.offset,
            limit = resultSet.limit,
            totalSizeExact = resultSet.totalSizeExact,
        )
        if (needsMoreFilter(magicFilter)) {
            // Why the list is empty (see needsMoreFilter), shown prominently above the table.
            myResultSet.resultWarning = translate("timesheet.error.filter.needMore")
        }
        if (resultSet.offset == null) {
            // Non-paged POST list (the legacy React list and the exports): the result set is the whole result,
            // so its statistics are the whole result's, computed here in one pass.
            val stats = buildStatistics(resultSet.resultSet)
            myResultSet.statistics = stats
            // The markdown footer the legacy React list reads, beside the typed statistics the next page reads.
            myResultSet.addResultInfo(buildStatisticsMarkdown(stats))
        } else {
            // Server-side paged (the next client only): resultSet.resultSet is one page, so the whole-result
            // statistics were computed over the full id list in aggregate() and are carried through here.
            myResultSet.statistics = resultSet.statistics
        }
        return myResultSet
    }

    /**
     * The whole-result statistics of a server-side paged list (see [getListPage]): the summed duration and the
     * AI share over the full id list, not over the single page [postProcessResultSet] returns. The paging
     * counterpart of computing them there over the whole non-paged result.
     */
    override fun aggregate(ids: LongArray, filter: MagicFilter): Any {
        // A lean six-column projection, not getListByIds: the whole id list can be thousands of sheets, and
        // buildStatistics reads only id, user, the duration and the AI fields, so hydrating the entities (all columns, in
        // IN batches) just to sum them is pure waste (see TimesheetDao.selectStatisticsData). The result is
        // cached with the id list, so this runs once per filter, not per page (see getListPage).
        return buildStatistics(timesheetDao.selectStatisticsData(ids.toList()))
    }

    /**
     * The statistics view of the list: the sheets the list shows for [filter] (the same cached id list, see
     * [getListPageIdList], each row checked again as the list's pages are) aggregated by person, period, sub task,
     * cost type, tag and location, plus the budget of a filtered task. The aggregation depends on the time sheets only
     * and is cached with the id list; the budget (task, orders, today's forecast window) is computed on every request.
     * The filter is not stored as the user's (the list does that).
     */
    @AccessChecked("DAO: select access per row (hasUserSelectAccess) + task select access for the budget")
    @PostMapping("dashboard")
    fun dashboard(request: HttpServletRequest, @RequestBody filter: MagicFilter): TimesheetDashboard {
        // The same reading of the task entry as the list's query (see preProcessMagicFilter).
        val taskEntry = filter.entries.find { it.field == "task" }
        val taskId = taskEntry?.value?.id ?: taskEntry?.value?.value?.toLongOrNull()
        val idList = getListPageIdList(request, filter)
        val withSubTasks = searchSubTasks(filter)
        // The filtered task, if the user may see it at all (its name and budget are shown).
        val taskNode = taskId?.let { taskTree.getTaskNodeById(it) }
            ?.takeIf { taskDao.hasLoggedInUserSelectAccess(it.task, false) }
        val base = idList.extras[DASHBOARD_EXTRA] as? DashboardBase
            ?: buildDashboard(idList.ids, idList.truncated, taskNode, withSubTasks).also {
                idList.extras[DASHBOARD_EXTRA] = it
            }
        return base.dashboard.copy(budget = taskNode?.let { buildBudget(it, withSubTasks, base) })
    }

    /** What [dashboard] caches with the id list: everything that depends on the time sheets only. */
    internal class DashboardBase(
        val dashboard: TimesheetDashboard,
        /** The booked time per day, for the forecast's booking rate. */
        val millisByDay: Map<LocalDate, Long>,
    )

    /**
     * The budget of the filtered task, as the task tree shows it. The burn-up and the forecast only if the filtered
     * sheets are (nearly) all of the task and its sub tasks: not with "without sub tasks", whose sheets are only a part
     * of what the budget covers.
     */
    private fun buildBudget(node: TaskNode, withSubTasks: Boolean, base: DashboardBase): TimesheetDashboard.Budget {
        val taskMillis = node.getDuration(taskTree, true) * 1000
        val budgetMillis = if (node.task.maxHours == 0) null else taskTree.getPersonDays(node)
            ?.multiply(DateHelper.MILLIS_PER_WORKING_DAY)?.toLong()
        val complete = withSubTasks && TimesheetDashboardBuilder.isComplete(base.dashboard.totalMillis, taskMillis)
        return TimesheetDashboard.Budget(
            consumption = Consumption.create(node),
            budgetMillis = budgetMillis,
            taskMillis = taskMillis,
            complete = complete,
            forecastDay = if (complete && budgetMillis != null) {
                TimesheetDashboardBuilder.forecastDay(base.millisByDay, budgetMillis - taskMillis, PFDay.now().localDate)
            } else null,
        )
    }

    internal fun buildDashboard(
        ids: LongArray,
        truncated: Boolean,
        taskNode: TaskNode?,
        withSubTasks: Boolean,
    ): DashboardBase {
        val user = ThreadLocalUserContext.loggedInUser!!
        // Each row checked again, as the list's pages are: the id list is cached, and an access change since doesn't
        // invalidate it. Hides the location where the list hides it (a project manager's view of others' sheets).
        val sheets = timesheetDao.selectDashboardData(ids.toList())
            .filter { timesheetDao.hasUserSelectAccess(user, it, false) }
        val entries = sheets.mapNotNull { sheet ->
            val userId = sheet.user?.id ?: return@mapNotNull null
            val start = sheet.startTime ?: return@mapNotNull null
            TimesheetDashboardBuilder.Entry(
                userId = userId,
                taskId = sheet.task?.id,
                kost2Id = sheet.kost2?.id,
                day = PFDay.from(start).localDate,
                millis = sheet.duration,
                tag = sheet.tag,
                location = sheet.location,
            )
        }
        val costConfigured = Configuration.instance.isCostConfigured
        val grouping = when {
            taskNode != null && withSubTasks -> TimesheetDashboard.SubTaskGrouping.SUB_TASKS
            taskNode == null && costConfigured && entries.any { it.kost2Id != null } ->
                TimesheetDashboard.SubTaskGrouping.PROJECTS
            else -> TimesheetDashboard.SubTaskGrouping.TASKS
        }
        val resolver = object : TimesheetDashboardBuilder.Resolver {
            override fun userName(userId: Long): String {
                return caches.getUser(userId)?.getFullname() ?: "#$userId"
            }

            override fun group(
                entry: TimesheetDashboardBuilder.Entry,
                grouping: TimesheetDashboard.SubTaskGrouping,
            ): TimesheetDashboardBuilder.GroupKey {
                return when (grouping) {
                    TimesheetDashboard.SubTaskGrouping.SUB_TASKS -> {
                        val node = taskTree.getTaskNodeById(entry.taskId)
                        // The child of the filtered task the sheet's task is (or lies under); none: booked on it.
                        val child = node?.getPathToAncestor(taskNode!!.id)?.firstOrNull()
                        if (node == null || child == null || node.id == taskNode!!.id) {
                            TimesheetDashboardBuilder.GroupKey(
                                taskNode!!.id, taskNode.task.title ?: "", direct = true, taskId = taskNode.id,
                            )
                        } else {
                            TimesheetDashboardBuilder.GroupKey(child.id, child.task.title ?: "", taskId = child.id)
                        }
                    }

                    TimesheetDashboard.SubTaskGrouping.PROJECTS -> {
                        val projekt = kostCache.getKost2(entry.kost2Id)?.projekt?.let { projektCache.getProjekt(it.id) }
                        TimesheetDashboardBuilder.GroupKey(projekt?.id, projekt?.displayName ?: "")
                    }

                    TimesheetDashboard.SubTaskGrouping.TASKS -> {
                        val task = taskTree.getTaskById(entry.taskId)
                        TimesheetDashboardBuilder.GroupKey(task?.id, task?.title ?: "", taskId = task?.id)
                    }
                }
            }

            override fun costType(kost2Id: Long?): String? {
                if (!costConfigured) {
                    return null
                }
                val kost2 = kostCache.getKost2(kost2Id) ?: return ""
                val art = kostCache.getKost2Art(kost2.kost2Art?.id) ?: return ""
                return "%02d %s".format(art.id ?: 0, art.name ?: "").trim()
            }

            override fun weekStart(day: LocalDate): LocalDate = PFDay.from(day).beginOfWeek.localDate

            override fun weekLabel(start: LocalDate): String {
                return "${translate("calendar.weekOfYearShortLabel")} ${PFDay.from(start).weekOfYear}"
            }
        }
        val dashboard = TimesheetDashboardBuilder(resolver).build(entries, grouping, truncated = truncated)
        val millisByDay = entries.groupingBy { it.day }.fold(0L) { sum, entry -> sum + entry.millis }
        return DashboardBase(dashboard, millisByDay)
    }

    /**
     * The summed duration, — where the installation tracks it — the AI share (in one pass, so these two numbers
     * can never disagree, see [AITimeSavings.buildStats]) and the booked time overlapping other sheets (shared
     * costs) over the given time sheets. Reads only id, user, the duration and the AI fields of each sheet (see
     * [TimesheetDao.selectStatisticsData]); the overlap partners are loaded by [TimesheetDao.getOverlapDurations].
     */
    internal fun buildStatistics(list: List<TimesheetDO>): TimesheetListStatistics {
        val stats = AITimeSavings.buildStats(list)
        val aiEnabled = baseDao.timeSavingsByAIEnabled
        val sharedCostMillis = timesheetDao.getOverlapDurations(list).values.sum()
        return TimesheetListStatistics(
            totalDurationMillis = stats.totalDurationMillis,
            totalDuration = dateTimeFormatter.getPrettyFormattedDuration(stats.totalDurationMillis),
            aiEnabled = aiEnabled,
            aiPercentage = if (aiEnabled) stats.percentageString else null,
            sharedCostDurationMillis = sharedCostMillis,
            sharedCostDuration = if (sharedCostMillis > 0) {
                dateTimeFormatter.getPrettyFormattedDuration(sharedCostMillis)
            } else null,
            sharedCostPercentage = if (sharedCostMillis > 0) {
                AITimeSavings.getFormattedPercentage(
                    NumberHelper.getPercent(part = sharedCostMillis, total = stats.totalDurationMillis)
                )
            } else null,
        )
    }

    /**
     * The footer markdown for a client that renders no typed statistics itself: the summed duration, — where
     * the installation tracks it — the AI share and, if any, the overlapping (shared cost) part of the given [stats], in the
     * same two-column layout the legacy React list reads.
     */
    private fun buildStatisticsMarkdown(stats: TimesheetListStatistics): String {
        val md = MarkdownBuilder()
        md.appendPipedValue("timesheet.totalDuration", stats.totalDuration, MarkdownBuilder.Color.BLUE)
        if (stats.aiEnabled) {
            md.appendPipedValue("timesheet.ai.timeSavedByAI", stats.aiPercentage ?: "", MarkdownBuilder.Color.BLUE)
        }
        stats.sharedCostDuration?.let {
            md.appendPipedValue(
                "fibu.kost2.sharedCost",
                "$it (${stats.sharedCostPercentage})",
                MarkdownBuilder.Color.BLUE,
            )
        }
        return md.toString()
    }

    override fun isAutocompletionPropertyEnabled(property: String): Boolean {
        return property == "location"
    }

    override fun getAutoCompletionForProperty(
        @RequestParam("property") property: String,
        @RequestParam("search") searchString: String?
    )
            : List<String> {
        if (property == "location") {
            val toLowerSearch = searchString?.lowercase()?.trim()
            val recentLocations = timesheetRecentService.getRecentLocations()
            if (toLowerSearch.isNullOrBlank()) {
                // No search string given, so show all recent entries, or:
                return recentLocations
            }
            val exactMatch = recentLocations.find { it.trim().equals(toLowerSearch, ignoreCase = true) }
            if (!exactMatch.isNullOrEmpty()) {
                // Exact match (so show also other recent locations as well for showing recent if location is prefilled, work-around
                // for convenience):
                val result = recentLocations.toMutableList()
                if (!exactMatch.trim()
                        .equals(searchString.trim(), ignoreCase = false)
                ) { // ignoreCase = false: Strings differs.
                    result.add(0, exactMatch) // Prepend exact match
                }
                return result
            }
            return recentLocations.filter { it.lowercase().contains(toLowerSearch) }
        }
        return super.getAutoCompletionForProperty(property, searchString)
    }

    @GetMapping("acReference")
    fun getReferences(@RequestParam("search") search: String?, @RequestParam("taskId") taskId: Long?): List<String> {
        taskId ?: return emptyList()
        return timesheetDao.getUsedReferences(taskId, search)
    }


    /**
     * The gates of the hand-built next list's optional columns, read by their `visible` callbacks (see
     * `timesheet.page.tsx`): the cost unit only where cost accounting is configured, the AI time-savings
     * only where the installation tracks it, the tag only where any tag is configured.
     */
    override fun addVariablesForListPage(): Map<String, Any> {
        return mapOf(
            "kost2Configured" to Configuration.instance.isCostConfigured,
            "timeSavingsByAIEnabled" to baseDao.timeSavingsByAIEnabled,
            "tagsConfigured" to !baseDao.getTags().isNullOrEmpty(),
        )
    }

    /**
     * The configured note to show below the edit form, or null when AI time-savings tracking is off or
     * no note is configured. Sent to the form via [Timesheet.timeSavingsByAINote].
     */
    private fun timeSavingsByAINote(): String? {
        if (!baseDao.timeSavingsByAIEnabled) {
            return null
        }
        return configurationService.timesheetNoteSavingsByAI?.takeIf { it.isNotBlank() }
    }

    /**
     * The own time sheets of a period for the app, with the tags to choose from.
     *
     * @param timesheets Ordered by start, in the shape of a row of the next list (task with its path, cost unit with
     * project and customer, no AI fields). To edit one, the app loads the whole sheet (`GET {id}`).
     * @param tags The configured tags, null where none is configured.
     * @param targetMinutes The daily target of each day of the period (key `yyyy-MM-dd`, the user's time zone): a fifth
     * of the weekly working hours valid on that day, 8 hours without (see [TimesheetDayBookingService.hoursPerDay]).
     */
    class AppTimesheetList(
        val timesheets: List<Timesheet>,
        val tags: List<String>?,
        val targetMinutes: Map<String, Int>? = null,
    )

    /**
     * The own, not deleted time sheets of the logged-in user that overlap [from, to) (epoch millis), for the
     * day and week view of the app. At most [APP_LIST_MAX_DAYS] days at once.
     */
    @AccessChecked("DAO: select access (TimesheetDao.select with checkAccess), own time sheets only")
    @GetMapping("appList")
    fun getAppList(@RequestParam("from") from: Long, @RequestParam("to") to: Long): AppTimesheetList {
        if (to <= from || to - from > APP_LIST_MAX_DAYS * 24 * 3600 * 1000L) {
            throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid period.")
        }
        val filter = TimesheetFilter()
        filter.userId = ThreadLocalUserContext.loggedInUserId
        filter.startTime = Date(from)
        filter.stopTime = Date(to)
        // The query takes the whole last day of the period (TimesheetDao.internalGetList): cut it again.
        val list = baseDao.select(filter).filter {
            val start = it.startTime?.time ?: return@filter false
            val stop = it.stopTime?.time ?: return@filter false
            start < to && stop > from
        }.sortedBy { it.startTime }
        val targetMinutes = dayBookingService.hoursPerDay(
            null,
            PFDateTime.from(from).localDate,
            PFDateTime.from(to - 1).localDate,
        ).entries.associate { (day, hours) ->
            day.toString() to hours.multiply(BigDecimal(60)).setScale(0, RoundingMode.HALF_UP).toInt()
        }
        return AppTimesheetList(list.map { createListRow(it) }, timesheetDao.getTags(), targetMinutes)
    }

    /**
     * @return The list of recent edited time sheets of the current logged-in user.
     */
    @GetMapping("recentList")
    fun getRecentList(): RecentTimesheets {
        val recentTimesheets = timesheetRecentService.getRecentTimesheets()
        var counter = 1
        val timesheets = recentTimesheets.map {
            val ts = Timesheet()
            ts.location = it.location
            ts.tag = it.tag
            ts.reference = it.reference
            ts.description = it.description
            val task = taskTree.getTaskById(it.taskId)
            if (task != null) {
                ts.task = Task()
                ts.task!!.copyFromMinimal(task)
                // The bar the form shows once the entry is picked (selectRecent): a work package without a
                // budget of its own is booked against its parent's, see TaskServicesRest.createTask.
                taskTree.getTaskNodeById(it.taskId)?.let { node ->
                    ts.task!!.consumption = Consumption.create(taskTree.getPersonDaysNode(node) ?: node)
                }
            }
            it.timeSavedByAIUnit?.let {
                ts.timeSavedByAIUnit = it
            }
            // Don't copy these values to the timesheet. The user should enter them manually.
            // ts.timeSavedByAI = it.timeSavedByAI
            // ts.timeSavedByAIDescription = it.timeSavedByAIDescription
            val user = userService.getUser(it.userId)
            if (user != null) {
                ts.user = User()
                ts.user!!.copyFromMinimal(user)
            }
            if (it.kost2Id != null) {
                val kost2DO = caches.getAndPopulateKost2(it.kost2Id)
                if (kost2DO != null) {
                    val kost2 = Kost2()
                    ts.kost2 = kost2
                    kost2.copyFromMinimal(kost2DO)
                    kost2.formattedNumber = kost2DO.formattedNumber
                    kost2DO.projekt?.let { projektDO ->
                        val projekt = Project(projektDO.id, name = projektDO.name)
                        kost2.project = projekt
                        projektDO.kunde?.let { kundeDO ->
                            val kunde = Customer(kundeDO.id, name = kundeDO.name)
                            projekt.customer = kunde
                        }
                    }
                }
            }
            ts.counter = counter++
            ts
        }
        return RecentTimesheets(timesheets, SystemInfoCache.instance().isCost2EntriesExists())
    }

    /**
     * The save of the edit form accepting a time sheet booked by a grant an employee proposed (see
     * [TimesheetDao.runAccepting]), with the changes of the form (e.g. another task or cost unit). By who may edit the
     * time sheets of others on its stored task.
     */
    @AccessChecked("TimesheetDao.runAccepting/onUpdate: hasForeignTimesheetWriteAccess on the stored task, update access")
    @PostMapping("accept")
    fun accept(
        request: HttpServletRequest,
        @Valid @RequestBody postData: PostData<Timesheet>,
    ): ResponseEntity<ResponseAction> {
        sessionCsrfService.validateCsrfToken(request, postData, "Accept time sheet")?.let { return it }
        val obj = transformForDB(postData.data)
        return timesheetDao.runAccepting {
            saveOrUpdate(request, baseDao, obj, postData, this, validate(obj, postData), OperationType.UPDATE)
        }
    }

    /**
     * Stores the column state of the recent entries' table (order, width, visibility, pinning, sorting) in the
     * user's prefs — in a slot of its own, apart from the time sheet list's ([updateColumnStates]).
     */
    @AccessChecked("Own user prefs of the logged-in user only")
    @PostMapping("recentList/${RestPaths.SET_COLUMN_STATES}")
    fun updateRecentColumnStates(@Valid @RequestBody request: DataTableStateRequest): String {
        agGridSupport.storeGridState(USER_PREF_AREA_RECENT_GRID, request)
        return "OK"
    }

    /** The user's stored column state of the recent entries' table, or an empty one if there is none yet. */
    @AccessChecked("Own user prefs of the logged-in user only")
    @GetMapping("recentList/${RestPaths.COLUMN_STATES}")
    fun getRecentColumnStates(): GridState {
        return agGridSupport.getGridState(USER_PREF_AREA_RECENT_GRID) ?: GridState()
    }

    @PostMapping("selectRecent")
    fun selectRecent(@RequestBody timesheet: Timesheet): ResponseAction {
        val task = TaskServicesRest.createTask(timesheet.task?.id, budgetConsumption = true)
        timesheet.tag = timesheet.tag ?: "" // "" Needed for overwriting clients data.tag if already defined.
        return ResponseAction(targetType = TargetType.UPDATE)
            .addVariable("task", task)
            .addVariable("data", timesheet)
    }

    /**
     * Turns the posted (unsaved) time sheet into a new calendar event, see
     * [org.projectforge.rest.calendar.TeamEventEntityRest.cloneFromTimesheet].
     */
    @PostMapping("switch2CalendarEvent")
    fun switch2CalendarEvent(request: HttpServletRequest, @Valid @RequestBody postData: PostData<Timesheet>)
            : ResponseAction {
        return teamEventRest.cloneFromTimesheet(request, postData.data)
    }

    /**
     * A new time sheet prepared from a calendar event (the switch from the event's form, see
     * [org.projectforge.rest.calendar.TeamEventEntityRest.switch2Timesheet]): its period, location and subject
     * and note as description. Nothing is saved; the prepared sheet travels under `variables.data`, where the
     * client (`convertEntity` in projectforge-next) reads it.
     */
    fun cloneFromCalendarEvent(request: HttpServletRequest, calendarEvent: TeamEvent): ResponseAction {
        val timesheet = newBaseDTO(request)
        timesheet.startTime = calendarEvent.startDate
        timesheet.stopTime = stopTimeOnStartDay(calendarEvent.startDate, calendarEvent.endDate)
        if (!calendarEvent.location.isNullOrBlank())
            timesheet.location = calendarEvent.location
        if (!calendarEvent.subject.isNullOrBlank() || !calendarEvent.note.isNullOrBlank())
            timesheet.description = "${calendarEvent.subject ?: ""} ${calendarEvent.note ?: ""}"
        return ResponseAction(targetType = TargetType.UPDATE).addVariable("data", timesheet)
    }

    /**
     * The stop time of a sheet converted from an event: a time sheet lies within one day and its form shows
     * the stop as time only, so an event ending on another day (multi-day event, series) would silently
     * produce a sheet of days. Its end time is moved onto the start's day instead; if that doesn't lie after
     * the start, the stop is the start (a zero-length sheet to be completed by the user).
     */
    private fun stopTimeOnStartDay(startDate: Date?, endDate: Date?): Date? {
        val start = PFDateTime.fromOrNull(startDate) ?: return endDate
        val end = PFDateTime.fromOrNull(endDate) ?: return null
        if (start.isSameDay(end)) {
            return endDate
        }
        val stop = PFDateTime.from(LocalDateTime.of(start.localDate, end.localTime))
        return if (stop.isAfter(start)) stop.utilDate else startDate
    }

    /**
     * Presets [Timesheet.startTime]/[Timesheet.stopTime] of a new entry ([newBaseDTO]) from the request
     * parameters `startDate`/`endDate`.
     *
     * Both parameters accept an epoch-seconds number or an ISO date-time including any zone offset
     * (see [PFDateTimeUtils.parse]). When both fall on the begin of a day — a length-less sheet dropped
     * from a month/agenda grid — the start rolls to `firstHour` (default 8) and, if the user already has
     * sheets that day, to the end of the day's last one. Both ends are then snapped to five minutes. Does
     * nothing when neither parameter is present, so a plain add is untouched.
     */
    private fun presetStartStopTime(request: HttpServletRequest, dto: Timesheet) {
        var startTime = PFDateTimeUtils.parseAndCreateDateTime(
            request.getParameter("startDate"),
            numberFormat = PFDateTime.NumberFormat.EPOCH_SECONDS
        )
        var stopTime = PFDateTimeUtils.parseAndCreateDateTime(
            request.getParameter("endDate"),
            numberFormat = PFDateTime.NumberFormat.EPOCH_SECONDS
        )
        if (startTime == null && stopTime == null) {
            return
        }
        if (startTime != null && startTime.isBeginOfDay && stopTime != null && stopTime.isBeginOfDay) {
            // Time sheet has no length (generated from grid view like month, agenda or overview).
            // Try to find a better startTime
            val firstHour = request.getParameter("firstHour")?.toIntOrNull() ?: 8
            startTime = startTime.withHour(firstHour)
            stopTime = stopTime.withHour(firstHour)
            val userId = dto.user?.id
            if (userId != null) {
                val filter = TimesheetFilter()
                filter.userId = userId
                filter.startTime = startTime.utilDate
                filter.stopTime = startTime.endOfDay.utilDate
                val timesheetsOfDay = timesheetDao.select(filter)
                var maxStopDate: Date? = null
                timesheetsOfDay.forEach {
                    if (maxStopDate == null ||
                        (it.stopTime != null && it.stopTime!!.after(maxStopDate))
                    ) {
                        maxStopDate = it.stopTime
                    }
                }
                maxStopDate?.let {
                    startTime = PFDateTime.from(maxStopDate)
                    stopTime = startTime
                }
            }
        }
        startTime?.let {
            dto.startTime = it.withPrecision(DatePrecision.MINUTE_5).sqlTimestamp
        }
        stopTime?.let {
            dto.stopTime = it.withPrecision(DatePrecision.MINUTE_5).sqlTimestamp
        }
    }

    override fun addMagicFilterElements(elements: MutableList<UILabelledElement>) {
        // The cost unit filter: a STRING field whose free text filters the time sheets, enriched with a
        // type-ahead against `cost2/autosearch`. Shared by every list that embeds a `kost2` — see
        // Kost2FilterUtils, which also consumes it in preProcessMagicFilter below.
        elements.add(Kost2FilterUtils.createFilterElement())
        // The cost unit type filter (Kost2Art): a multi-select LIST of the configured cost 2 types, each shown
        // as "<number>: <name>", so the user can narrow the sheets to one or more types. Only where cost
        // accounting is configured and any type exists — an empty list would offer nothing to pick.
        if (Configuration.instance.isCostConfigured) {
            val kost2Arts = kostCache.getKost2Arts()
            if (kost2Arts.isNotEmpty()) {
                elements.add(Kost2FilterUtils.createKost2ArtFilterElement(kost2Arts))
            }
        }
        // The three settings the legacy list form keeps always open (TimesheetListForm): the period the
        // sheets fall into, the user they belong to and the task they were booked on. All `defaultFilter`,
        // so they show without being added — the pills the user narrows a time sheet list by first.
        //
        // `startTime` and `stopTime` are both `@GenericField`, so each is auto-generated above as a
        // TIMESTAMP filter ("Beginn"/"Stopp", down to the time of day) — the two literal-bound filters a
        // user can add to pin an exact start or end. The list's own default period is a *third*, distinct
        // filter: a sticky date range whose overlap semantics differ from either bound (it catches a sheet
        // that began before the window but runs into it, see preProcessMagicFilter). It gets its own id so
        // it never collides with the `startTime`/`stopTime` pills — a shared id would open two at once.
        elements.add(
            // A synthetic field (no `period` property on TimesheetDO): consumed in preProcessMagicFilter,
            // where its DATE from/to become the overlap predicate. DATE, so the picker sends day-only bounds.
            UIFilterElement("period", filterType = UIFilterElement.FilterType.DATE, label = translate("timePeriod"))
                .also { it.defaultFilter = true }
        )
        elements.add(
            // Consumed in preProcessMagicFilter, because the object picker sends the picked user as `value.id`
            // and the generic BaseDO predicate reads `value.value` instead (see there).
            UIFilterObjectElement(
                "user",
                label = translate("timesheet.user"),
                autoCompletion = AutoCompletion.getAutoCompletion4Users(),
            ).also { it.defaultFilter = true }
        )
        elements.add(
            // The task's own type-ahead — `TaskServicesRest.autosearch` under `task/tree`, not the inherited
            // `task/autosearch` of this class (which has no search fields and would error). Consumed in
            // preProcessMagicFilter, both for the recursive toggle and for the `value.id` the picker sends.
            UIFilterObjectElement(
                "task",
                label = translate("task"),
                // Marked TASK so the next frontend swaps the plain type-ahead for the structure-tree
                // picker and shows the task's path in the filter pill (FilterTaskField).
                autoCompletion = AutoCompletion<Long>(
                    url = AutoCompletion.getAutoCompletionUrl("task/tree"),
                    type = AutoCompletion.Type.TASK.name,
                ),
            ).also { it.defaultFilter = true }
        )
        // The two options of the legacy list form (TimesheetListForm): search the picked task without its
        // sub-tasks (off by default, consumed in preProcessMagicFilter, see searchSubTasks), and keep only
        // sheets booked on a billable cost unit.
        elements.add(
            UIFilterBooleanElement(WITHOUT_SUB_TASKS_FILTER, label = translate("task.withoutSubTasks"), defaultFilter = true)
        )
        elements.add(UIFilterBooleanElement("onlyBillable", label = translate("task.onlyBillable")))
        // The sheets booked by a grant an employee proposed, still to be accepted by the project management.
        elements.add(UIFilterBooleanElement(ACCEPTANCE_PENDING_FILTER, label = translate("timesheet.filter.acceptancePending")))
        // The legacy form's "only collisions" option: the sheets that overlap in time with another sheet of the
        // same user (see TimesheetCollisionFilter).
        elements.add(
            UIFilterBooleanElement("marked", label = translate("timesheet.filter.withTimeperiodCollision"))
                .also { it.tooltip = translate("timesheet.filter.withTimeperiodCollision.tooltip") }
        )
        // Keep only sheets whose description or reference names a JIRA issue — the fields the next list
        // renders as JIRA links. Offered only where JIRA is configured (as IncompleteInvoiceFilter.isOffered
        // gates its pill), so the option doesn't appear on an instance that has no JIRA to link to.
        if (JiraUtils.isJiraConfigured) {
            elements.add(UIFilterBooleanElement("hasJiraIssues", label = translate("timesheet.filter.hasJiraIssues")))
        }
        // Business unit, customer and project as the order list offers them, picked from those of the sheets (see
        // projectFilterValues), replacing the free-text pills on the fields of the cost 2's project.
        elements.removeTextFilters("kost2.projekt")
        elements.addLeading(businessUnitFilter.element(), customerFilter.element(), projectFilter.element())
    }

    /**
     * A sheet reaches its project via its cost 2, so the picked projects match by the ids of all their cost 2
     * — `kost2.id`, not the nested `kost2.projekt.id`, which a search matched in memory would resolve by
     * loading each sheet's cost 2.
     */
    private val projectFilter = ProjectChecklistFilter("timesheet/projectFilterValues", path = "kost2.id") { ids ->
        kost2IdsOf(ids)
    }

    private fun kost2IdsOf(projektIds: List<Long>): List<Long> =
        projektIds.flatMap { id -> kostCache.getKost2ForProjekt(id, includeDeleted = true).mapNotNull { it.id } }

    /**
     * A sheet has no customer of its own: it is its project's, else that of the project's orders, free texts
     * included (see [viaProject]).
     */
    private val customerFilter =
        CustomerChecklistFilter("timesheet/customerFilterValues", kundePath = "kost2.projekt.kunde", kundeTextPath = null)

    private val businessUnitFilter = BusinessUnitChecklistFilter(
        "timesheet/businessUnitFilterValues",
        kundePath = "kost2.projekt.kunde",
        kundeTextPath = null,
        projektIdPath = "kost2.projekt.id",
    )

    /**
     * Customers and business units match by the cost 2 of their projects, as the projects do (see
     * [projectFilter]), not by the nested `kost2.projekt.kunde`.
     */
    private val viaProject by lazy {
        ViaProjectCriteria(
            path = "kost2.id",
            nullPath = "kost2",
            projects = { projectCustomersOf(projektCache.all, caches) },
            idsOf = ::kost2IdsOf,
            idsWithoutProject = {
                kostCache.getAllKost2(includeDeleted = true).filter { it.projekt == null }.mapNotNull { it.id }
            },
        )
    }

    /**
     * The customers to choose from in the customer filter ([CustomerChecklistFilter]): those of the sheets' projects
     * the list's *other* criteria in [filter] match (see [checklistFilter]).
     */
    @AccessChecked("DAO: select access (checklistFilter + getResultList)")
    @PostMapping("customerFilterValues")
    fun customerFilterValues(@RequestBody(required = false) filter: MagicFilter?): List<UIFilterListValue> {
        return CustomerChecklistFilter.valuesOf(customerRefs(filter, CustomerChecklistFilter.FIELD))
    }

    /** The business units to choose from ([BusinessUnitChecklistFilter]), as [customerFilterValues]. */
    @AccessChecked("DAO: select access (checklistFilter + getResultList)")
    @PostMapping("businessUnitFilterValues")
    fun businessUnitFilterValues(@RequestBody(required = false) filter: MagicFilter?): List<UIFilterListValue> {
        return businessUnitFilter.valuesOfProjects(projektIdsOf(filter, BusinessUnitChecklistFilter.FIELD))
    }

    /** The customers of the sheets' projects (see [projectCustomersOf]); a sheet of no project has none. */
    private fun customerRefs(filter: MagicFilter?, ownField: String): Sequence<CustomerRow> {
        val projectCustomers = projectCustomersOf(projektCache.all, caches)
        return projektIdsOf(filter, ownField).flatMap { customerRowsOf(it, projectCustomers) }
    }

    /**
     * The projects of the sheets, via the caches, once each; null for the sheets of none. Only the sheets' cost 2
     * ids are selected, not the sheets.
     *
     * Without any other criterion (the checklist's "choose from all", and the naming of the picks) these are the
     * projects of every sheet the user may read: queried past [preProcessMagicFilter], whose [needsMoreFilter]
     * guard would otherwise answer nothing at all.
     */
    private fun projektIdsOf(filter: MagicFilter?, ownField: String): Sequence<Long?> {
        val others = checklistFilter(filter, ownField)
        val kost2Ids = if (others.entries.isEmpty() && others.searchString.isNullOrBlank()) {
            baseDao.selectDistinct(QueryFilter().also { it.deleted = false }, null, "kost2.id")
        } else {
            getResultDistinct(others, "kost2.id")
        }
        return kost2Ids.asSequence().map { caches.getKost2(it as Long?)?.projekt?.id }.distinct()
    }

    /**
     * The projects to choose from in the project filter ([ProjectChecklistFilter]): those of the sheets the
     * list's *other* criteria in [filter] match (see [checklistFilter]).
     */
    @AccessChecked("DAO: select access (checklistFilter + getResultList)")
    @PostMapping("projectFilterValues")
    fun projectFilterValues(@RequestBody(required = false) filter: MagicFilter?): List<UIFilterListValue> {
        return ProjectChecklistFilter.valuesOf(projektIdsOf(filter, ProjectChecklistFilter.FIELD))
    }

    /**
     * Consumes the list's sticky settings ([addMagicFilterElements]) before the generic processor turns the
     * remaining entries into the query:
     * - `period` (a `defaultFilter` date range): a synthetic field, turned into the overlap predicate
     *   `stopTime >= from AND startTime <= to` — so a sheet that began before the window but runs into it is
     *   kept (as `TimesheetDao.buildQueryFilter` does). The literal `startTime`/`stopTime` pills a user may
     *   add stay with the generic processor as plain bounds on their columns.
     * - `task` (a `defaultFilter` object picker): taken over here rather than left to the generic processor,
     *   because the picker sends the task as `value.id` while the generic `TaskDO` predicate reads
     *   `value.value` (null then, which would match sheets *without* a task). The sub-tasks are searched too,
     *   unless `withoutSubTasks` is ticked (see [searchSubTasks]).
     * - `withoutSubTasks` (default off) and the legacy `recursive` of saved filters: see above.
     * - `user` (a `defaultFilter` object picker): same `value.id` reason, filtered by `user.id` as
     *   `TimesheetDao.getList` does it.
     * - `onlyBillable`: a post filter over the result, as `TimesheetDao.internalGetList` does it.
     */
    override fun preProcessMagicFilter(target: QueryFilter, source: MagicFilter): List<CustomResultFilter<TimesheetDO>> {
        val filters = mutableListOf<CustomResultFilter<TimesheetDO>>()
        projectFilter.addCriterion(target, source)
        viaProject.addCriterion(target, source, CustomerChecklistFilter.FIELD, customerFilter::projectMatch)
        viaProject.addCriterion(target, source, BusinessUnitChecklistFilter.FIELD, businessUnitFilter::projectMatch)
        var periodStart: Date? = null
        var periodEnd: Date? = null
        source.entries.find { it.field == "period" }?.let { periodEntry ->
            periodEntry.synthetic = true
            // Overlap, not containment: a sheet counts as inside the window if it *touches* it, so one that
            // began before the window but runs into it is kept — the same predicate TimesheetDao.buildQueryFilter
            // builds. The DATE picker sends day-only bounds (`yyyy-MM-dd`, no time of day); widen them to the whole
            // day in the user's zone (begin of the from-day, end of the to-day) so both edges are inclusive.
            // Parsed via PFDayUtils.parseDate, not parseAndCreateDateTime: the latter parses to null for a string
            // without a time of day (DateParser with parseLocalDateIfNoTimeOfDayGiven=false), which would drop both
            // bounds and show every sheet.
            periodStart = PFDayUtils.parseDate(periodEntry.value.fromValue)?.let { PFDateTime.from(it).beginOfDay.utilDate }
            periodEnd = PFDayUtils.parseDate(periodEntry.value.toValue)?.let { PFDateTime.from(it).endOfDay.utilDate }
            periodStart?.let { target.add(QueryFilter.ge("stopTime", it)) }
            periodEnd?.let { target.add(QueryFilter.le("startTime", it)) }
        }
        val recursive = searchSubTasks(source)
        source.entries.find { it.field == "task" }?.let { taskEntry ->
            taskEntry.synthetic = true
            val taskId = taskEntry.value.id ?: taskEntry.value.value?.toLongOrNull()
            if (taskId != null) {
                // On `task.id`, not the `task` association: the recursive case is an `isIn` of the descendant
                // ids, and comparing the TaskDO association to a list of Longs is a type error (as TimesheetDao
                // does it too).
                target.add(QueryFilter.taskSearch("task.id", taskId, recursive))
            }
        }
        source.entries.find { it.field == "user" }?.let { userEntry ->
            userEntry.synthetic = true
            val userId = userEntry.value.id ?: userEntry.value.value?.toLongOrNull()
            if (userId != null) {
                target.add(QueryFilter.eq("user.id", userId))
            }
        }
        // Exact cost unit drill-down (monthly employee report row → timesheet list): an equality on `kost2.id`,
        // not the `kost2.nummer` full-text search below. Matches the legacy report's drill-down, which queries by
        // the cost center's exact id so the list runs the same DB query the report total does — a number search
        // would miss bookings whose Kost2 number was recomposed (its search index is not refreshed then).
        source.entries.find { it.field == "kost2.id" }?.let { kost2Entry ->
            kost2Entry.synthetic = true
            val kost2Id = kost2Entry.value.id ?: kost2Entry.value.value?.toLongOrNull()
            if (kost2Id != null) {
                target.add(QueryFilter.eq("kost2.id", kost2Id))
            }
        }
        // The cost unit filter (see addMagicFilterElements): consumed here rather than left to the generic
        // processor, which would send the free text as a leading-wildcard full-text term on the keyword number
        // field — expensive and unreliable. Shared logic in Kost2FilterUtils (prefix / multi-field search).
        Kost2FilterUtils.preProcess(target, source)
        // The cost unit type filter (see addMagicFilterElements): an IN on kost2.kost2Art.id over the picked
        // type numbers. Shared logic in Kost2FilterUtils.
        Kost2FilterUtils.preProcessKost2Art(target, source)
        source.entries.find { it.field == "onlyBillable" }?.let { entry ->
            entry.synthetic = true
            if (entry.value.value == "true") {
                filters.add(TimesheetBillableFilter())
            }
        }
        source.entries.find { it.field == ACCEPTANCE_PENDING_FILTER }?.let { entry ->
            entry.synthetic = true
            if (entry.value.value == "true") {
                target.add(QueryFilter.eq("acceptancePending", true))
            }
        }
        source.entries.find { it.field == "hasJiraIssues" }?.let { entry ->
            entry.synthetic = true
            if (entry.value.value == "true") {
                filters.add(TimesheetJiraFilter())
            }
        }
        if (needsMoreFilter(source)) {
            // Nothing at all rather than every sheet of every user (see needsMoreFilter): id is never null.
            target.add(QueryFilter.isNull("id"))
        }
        source.entries.find { it.field == "marked" }?.let { entry ->
            entry.synthetic = true
            if (entry.value.value == "true") {
                filters.add(TimesheetCollisionFilter(timesheetDao, periodStart, periodEnd))
            }
        }
        return filters
    }

    /**
     * The week and day-of-week columns show the start pre-formatted, so they sort by it in the database, as
     * Wicket's day column did (`getSortable("startTime")`).
     */
    override fun postProcessMagicFilter(target: QueryFilter, source: MagicFilter) {
        target.sortProperties = target.sortProperties.map {
            if (it.property in START_TIME_SORT_ALIASES) SortProperty("startTime", it.sortOrder) else it
        }.distinctBy { it.property }.toMutableList()
    }

    /**
     * The duration is computed (stop minus start), so no `ORDER BY` can express it: sorted after loading, as
     * Wicket's list sorted it in memory.
     */
    override val computedSortProperties: Map<String, (TimesheetDO) -> Comparable<*>?>
        get() = mapOf("duration" to { it.duration })

    /**
     * The legacy list's start: the logged-in user's sheets of the current week (`TimesheetListFilter.reset`).
     */
    override fun newMagicFilter(): MagicFilter {
        val filter = super.newMagicFilter()
        val today = PFDay.now()
        filter.entries.add(MagicFilterEntry("period").also {
            it.value.fromValue = today.beginOfWeek.isoString
            it.value.toValue = today.endOfWeek.isoString
            it.value.periodKind = "week"
        })
        ThreadLocalUserContext.loggedInUser?.let { user ->
            filter.entries.add(MagicFilterEntry("user").also {
                it.value.id = user.id
                it.value.displayName = user.displayName
            })
        }
        return filter
    }

    /**
     * Exports the filtered timesheets as an Excel file, the "Excel export" of the legacy list
     * (`TimesheetListPage.exportExcel` → [TimesheetExport]).
     */
    @AccessChecked("DAO: select access (list result filtered by baseDao)")
    @PostMapping(RestPaths.REST_EXCEL_SUB_PATH)
    fun exportAsExcel(@RequestBody filter: MagicFilter): ResponseEntity<*> {
        // The list endpoints (getList/listPage) normalize the client filter before querying; the export has to
        // do the same, or its full-text search behaves differently and returns nothing where the list showed rows.
        filter.autoWildcardSearch = true
        fixMagicFilterFromClient(filter)
        // Always a workbook, header row included even for an empty result (TimesheetExport.export) — so the
        // download never yields an empty file that would read as a broken export.
        val xls = timesheetExport.export(getObjectList(this, baseDao, filter))
        val filename = "ProjectForge-TimesheetExport_${DateHelper.getDateAsFilenameSuffix(Date())}.xlsx"
        return ResponseEntity.ok()
            .contentType(MediaType.parseMediaType("application/octet-stream"))
            .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=$filename")
            .body(ByteArrayResource(xls))
    }

    /**
     * The PDF-export options the user last chose (or the all-on defaults for a user who never opened the
     * dialog), so the Next dialog can prefill itself. Persisted per user by [exportAsPdf].
     */
    @AccessChecked("DAO: select access (hasLoggedInUserSelectAccess)")
    @GetMapping("pdfExportSettings")
    fun getPdfExportSettings(): TimesheetPdfExportSettings {
        baseDao.hasLoggedInUserSelectAccess(throwException = true)
        val stored = userPrefService.getEntry(category, USER_PREF_PARAM_PDF_EXPORT, TimesheetPdfExportSettings::class.java)
        // Read every flag as on unless explicitly turned off — a fresh user gets today's full export.
        return TimesheetPdfExportSettings(
            showFilterSettings = stored?.showFilterSettings ?: true,
            task = stored?.task ?: true,
            startTime = stored?.startTime ?: true,
            stopTime = stored?.stopTime ?: true,
            duration = stored?.duration ?: true,
            location = stored?.location ?: true,
            reference = stored?.reference ?: true,
            description = stored?.description ?: true,
        )
    }

    /**
     * Exports the filtered timesheets as a PDF, the "PDF export" of the legacy list — now built with iText 2 (com.lowagie)
     * in the business layer ([TimesheetListPdfExport]) rather than the wicket-bound FOP path.
     *
     * The Next dialog sends the filter and the chosen [TimesheetPdfExportSettings] separately (so the filter
     * never lands in the stored prefs); the settings are remembered per user and shape which columns and
     * whether the filter-summary block are printed.
     */
    @AccessChecked("DAO: select access (list result filtered by baseDao)")
    @PostMapping(RestPaths.REST_PDF_SUB_PATH)
    fun exportAsPdf(@RequestBody request: TimesheetPdfExportRequest): ResponseEntity<*> {
        val settings = request.settings ?: TimesheetPdfExportSettings()
        userPrefService.putEntry(category, USER_PREF_PARAM_PDF_EXPORT, settings, true)
        val filter = request.filter ?: MagicFilter()
        // The list endpoints (getList/listPage) normalize the client filter before querying; the export has to
        // do the same, or its full-text search behaves differently and returns nothing where the list showed rows.
        filter.autoWildcardSearch = true
        fixMagicFilterFromClient(filter)
        // The filter summary shown on the PDF's first page: the sticky pills the list was narrowed by
        // (see addMagicFilterElements) — the period, the free-text search and the picked user.
        val periodEntry = filter.entries.find { it.field == "period" }
        val userEntry = filter.entries.find { it.field == "user" }
        val taskEntry = filter.entries.find { it.field == "task" }
        val context = TimesheetListPdfExport.Context(
            periodFrom = periodEntry?.value?.fromValue,
            periodTo = periodEntry?.value?.toValue,
            searchString = filter.searchString,
            userName = userEntry?.value?.displayName,
            userId = userEntry?.value?.let { it.id ?: it.value?.toLongOrNull() },
            taskId = taskEntry?.value?.let { it.id ?: it.value?.toLongOrNull() },
            deleted = filter.deleted == true,
        )
        val options = TimesheetListPdfExport.Options(
            showFilterSettings = settings.showFilterSettings ?: true,
            task = settings.task ?: true,
            startTime = settings.startTime ?: true,
            stopTime = settings.stopTime ?: true,
            duration = settings.duration ?: true,
            location = settings.location ?: true,
            reference = settings.reference ?: true,
            description = settings.description ?: true,
        )
        // Always a valid PDF, header row included even for an empty result (TimesheetListPdfExport.export).
        val pdf = timesheetListPdfExport.export(getObjectList(this, baseDao, filter), context, options)
        val filename = timesheetListPdfExport.filename(context)
        return ResponseEntity.ok()
            .contentType(MediaType.APPLICATION_PDF)
            .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=$filename")
            .body(ByteArrayResource(pdf))
    }

    /**
     * The PDF-export options remembered per user. Every flag is nullable so Jackson (NON_DEFAULT) keeps the
     * stored JSON compact and an added flag reads as its default for older stored values; callers read each
     * with `?: true`. [showFilterSettings] toggles the first-page filter-summary block, the rest the optional
     * table columns (the User column is always printed and has no flag).
     */
    class TimesheetPdfExportSettings(
        var showFilterSettings: Boolean? = null,
        var task: Boolean? = null,
        var startTime: Boolean? = null,
        var stopTime: Boolean? = null,
        var duration: Boolean? = null,
        var location: Boolean? = null,
        var reference: Boolean? = null,
        var description: Boolean? = null,
    )

    /** The body of [exportAsPdf]: the list filter and the chosen settings, kept apart so the filter is never stored. */
    class TimesheetPdfExportRequest(
        var filter: MagicFilter? = null,
        var settings: TimesheetPdfExportSettings? = null,
    )

    /**
     * Keeps only time sheets booked on a billable cost unit, the `onlyBillable` option of the legacy list
     * (`TimesheetDao.internalGetList`). The cost unit and its type come from the cache, not from a lazy
     * association on the detached result row.
     */
    private class TimesheetBillableFilter : CustomResultFilter<TimesheetDO> {
        override fun match(list: MutableList<TimesheetDO>, element: TimesheetDO): Boolean {
            val kost2Id = element.kost2?.id ?: return false
            return caches.getKost2(kost2Id)?.kost2Art?.fakturiert == true
        }

        companion object {
            private val caches =
                ApplicationContextProvider.getApplicationContext().getBean(PfCaches::class.java)
        }
    }

    /**
     * Keeps only time sheets whose own text names a JIRA issue — its description or reference, the two
     * fields the next list renders as JIRA links. The task's fields (title, short description, description)
     * are deliberately not scanned: a key in a task title would otherwise match every sheet booked on it,
     * which is not what „time sheets with JIRA issues" means. A pure text check (`JiraUtils.hasJiraIssues`)
     * needs no cache and no DB — the availability of JIRA is already gated at the filter's registration.
     */
    internal class TimesheetJiraFilter : CustomResultFilter<TimesheetDO> {
        override fun match(list: MutableList<TimesheetDO>, element: TimesheetDO): Boolean =
            JiraUtils.hasJiraIssues(element.description) || JiraUtils.hasJiraIssues(element.reference)
    }

    /**
     * Keeps only time sheets colliding in time with another (non-deleted) sheet of the same user, the "only
     * collisions" option of the legacy list (`TimesheetFilter.marked`) — which Wicket still offered but no longer
     * applied since the JPA migration. The collisions are those [TimesheetDao.hasTimeOverlap] refuses on save,
     * searched per user once ([TimesheetDao.getCollidingTimesheetIds]) and only around the list's period, if any:
     * a partner outside the result (another task, outside the window) still makes a sheet a collision.
     */
    internal class TimesheetCollisionFilter(
        private val timesheetDao: TimesheetDao,
        private val periodStart: Date?,
        private val periodEnd: Date?,
    ) : CustomResultFilter<TimesheetDO> {
        private val collidingIdsByUser = mutableMapOf<Long, Set<Long>>()

        override fun match(list: MutableList<TimesheetDO>, element: TimesheetDO): Boolean {
            val userId = element.userId ?: return false
            val ids = collidingIdsByUser.getOrPut(userId) {
                timesheetDao.getCollidingTimesheetIds(userId, periodStart, periodEnd)
            }
            return element.id in ids
        }
    }

    companion object {
        /** The longest period [getAppList] answers. */
        const val APP_LIST_MAX_DAYS = 62

        /** The list columns showing the start pre-formatted (see [postProcessMagicFilter]). */
        private val START_TIME_SORT_ALIASES = setOf("weekOfYear", "dayName")

        /** The list filter of the time sheets to be accepted ([TimesheetDO.acceptancePending]). */
        const val ACCEPTANCE_PENDING_FILTER = "acceptancePending"

        /** The list filter searching the picked task only, without its sub-tasks (see [searchSubTasks]). */
        const val WITHOUT_SUB_TASKS_FILTER = "withoutSubTasks"

        /**
         * Whether the `task` filter searches the sub-tasks too: yes, unless [WITHOUT_SUB_TASKS_FILTER] is ticked.
         * The option is negated on purpose: a boolean filter of the list is either ticked (`"true"`) or absent,
         * unticking it never sends `"false"`, so a filter on by default (the former `recursive`) couldn't be
         * switched off. A `recursive` entry of a saved filter is ignored. Both entries are consumed (synthetic),
         * so they don't fall through as unknown fields.
         */
        internal fun searchSubTasks(source: MagicFilter): Boolean {
            source.entries.filter { it.field == "recursive" }.forEach { it.synthetic = true }
            val withoutSubTasks = source.entries.find { it.field == WITHOUT_SUB_TASKS_FILTER }
            withoutSubTasks?.synthetic = true
            return withoutSubTasks?.value?.value != "true"
        }

        /** Key of the statistics view in the extras of the cached id list, see [dashboard]. */
        private const val DASHBOARD_EXTRA = "dashboard"

        /** User-pref name the chosen PDF-export options are stored under, in this entity's category. */
        private const val USER_PREF_PARAM_PDF_EXPORT = "pdfExport"

        /** User-pref area of the recent entries' table layout, see [updateRecentColumnStates]. */
        private const val USER_PREF_AREA_RECENT_GRID = "timesheetRecent"

        /**
         * The legacy list's guard (`TimesheetListForm`'s validator, `TimesheetListPage.buildList`): without a period
         * and without a task it lists nothing and asks for more ("timesheet.error.filter.needMore") instead of every
         * time sheet ever booked. A period is the list's own `period` or one of the literal `startTime`/`stopTime`
         * pills; the user alone (or a search string) is not enough, as in Wicket. The start filter ([TimesheetEntityRest.newMagicFilter])
         * and every drill-down into the list carry a period or a task.
         */
        internal fun needsMoreFilter(filter: MagicFilter): Boolean {
            fun hasValue(field: String) = filter.entries.any { entry ->
                entry.field == field && entry.value.let {
                    !it.fromValue.isNullOrBlank() || !it.toValue.isNullOrBlank() || !it.value.isNullOrBlank() || it.id != null
                }
            }
            // The sheets to accept are few: no period needed.
            val toAccept = filter.entries.any { it.field == ACCEPTANCE_PENDING_FILTER && it.value.value == "true" }
            return !toAccept && listOf("period", "startTime", "stopTime", "task").none { hasValue(it) }
        }
    }
}
