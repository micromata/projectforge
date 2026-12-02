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

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.projectforge.business.availability.AbsenceKind
import org.projectforge.business.availability.AvailabilityDO
import org.projectforge.business.availability.AvailabilityDao
import org.projectforge.business.availability.AvailabilityStatus
import org.projectforge.business.fibu.EmployeeDO
import org.projectforge.business.fibu.EmployeeDao
import org.projectforge.business.test.AbstractTestBase
import org.projectforge.business.user.GroupDao
import org.projectforge.business.user.UserPrefDao
import org.projectforge.business.user.ProjectForgeGroup
import org.projectforge.business.user.UserRightId
import org.projectforge.business.user.UserRightValue
import org.projectforge.business.vacation.model.VacationDO
import org.projectforge.business.vacation.model.VacationStatus
import org.projectforge.business.vacation.repository.VacationDao
import org.projectforge.framework.i18n.translate
import org.projectforge.framework.persistence.user.api.ThreadLocalUserContext
import org.projectforge.framework.persistence.user.entities.PFUserDO
import org.projectforge.framework.persistence.user.entities.UserRightDO
import org.projectforge.framework.time.PFDay
import org.projectforge.rest.dto.VacationExportRequest
import org.springframework.beans.factory.annotation.Autowired
import java.time.LocalDate

class VacationExportRestTest : AbstractTestBase() {
    @Autowired
    private lateinit var vacationExportRest: VacationExportRest

    @Autowired
    private lateinit var availabilityDao: AvailabilityDao

    @Autowired
    private lateinit var employeeDao: EmployeeDao

    @Autowired
    private lateinit var groupDao: GroupDao

    @Autowired
    private lateinit var vacationDao: VacationDao

    @Test
    fun `a normal user picks only from their own groups, HR and finance staff from everybody`() {
        val own = createEmployee("own")
        val colleague = createEmployee("colleague")
        val stranger = createEmployee("stranger")
        val finance = createEmployee("finance", finance = true)
        logon(TEST_ADMIN_USER)
        val team = initTestDB.addGroup("$PREFIX.team", own.user!!.username!!, colleague.user!!.username!!)
        val other = initTestDB.addGroup("$PREFIX.other", stranger.user!!.username!!)

        logon(own.user!!)
        val pickable = vacationExportRest.users(PREFIX, null).map { it.id }
        assertTrue(pickable.containsAll(listOf(own.user!!.id, colleague.user!!.id)), "Own group.")
        assertFalse(pickable.contains(stranger.user!!.id), "Not of an own group.")
        assertEquals(listOf(team.id), vacationExportRest.groups(PREFIX, null).map { it.id })
        // Asked for anyway: dropped.
        assertEquals(
            setOf(colleague.user!!.id),
            ids(VacationExportRequest(userIds = listOf(colleague.user!!.id!!, stranger.user!!.id!!), groupIds = listOf(other.id!!))),
        )
        assertEquals(setOf(own.user!!.id, colleague.user!!.id), ids(VacationExportRequest(groupIds = listOf(team.id!!))))

        logon(finance.user!!)
        assertTrue(vacationExportRest.users(PREFIX, null).map { it.id }.contains(stranger.user!!.id))
        assertTrue(vacationExportRest.groups(PREFIX, null).map { it.id }.containsAll(listOf(team.id, other.id)))
        assertEquals(
            setOf(own.user!!.id, colleague.user!!.id, stranger.user!!.id),
            ids(VacationExportRequest(userIds = listOf(stranger.user!!.id!!), groupIds = listOf(team.id!!))),
        )
    }

    @Test
    fun `the view shows the vacations of the period and stores the choice`() {
        val own = createEmployee("view-own")
        val colleague = createEmployee("view-colleague")
        logon(TEST_ADMIN_USER)
        initTestDB.addGroup("$PREFIX.view", own.user!!.username!!, colleague.user!!.username!!)
        val year = LocalDate.now().year + 2
        insertVacation(colleague, own, LocalDate.of(year, 3, 30), LocalDate.of(year, 4, 3), VacationStatus.IN_PROGRESS)
        insertVacation(colleague, own, LocalDate.of(year, 8, 3), LocalDate.of(year, 8, 4), VacationStatus.APPROVED)
        insertVacation(colleague, own, LocalDate.of(year, 4, 6), LocalDate.of(year, 4, 7), VacationStatus.REJECTED)

        logon(own.user!!)
        val request = VacationExportRequest(
            userIds = listOf(colleague.user!!.id!!), periodKind = "quarter",
            from = LocalDate.of(year, 4, 1), until = LocalDate.of(year, 6, 30),
        )
        val view = vacationExportRest.view(request)
        assertEquals(91, view.days.size)
        assertEquals(1, view.rows.size)
        // Only the one overlapping the quarter and neither rejected nor outside of it, cut to the quarter.
        val vacations = view.rows[0].vacations
        assertEquals(listOf(LocalDate.of(year, 4, 1)), vacations.map { it.startDate })
        assertEquals(listOf(LocalDate.of(year, 4, 3)), vacations.map { it.endDate })
        assertEquals(VacationStatus.IN_PROGRESS, vacations[0].status)
        request.absenceKinds = listOf(AbsenceKind.REMOTE_REACHABLE)
        assertTrue(vacationExportRest.view(request).rows.single().vacations.isEmpty(), "Vacations not asked for.")
        assertEquals(listOf(AbsenceKind.REMOTE_REACHABLE), vacationExportRest.getInitial().absenceKinds)
        request.absenceKinds = null
        request.onlyWithEntries = true
        vacationExportRest.view(request)
        assertTrue(vacationExportRest.getInitial().onlyWithEntries, "Stored for next time.")
        request.onlyWithEntries = null
        vacationExportRest.view(request)

        val initial = vacationExportRest.getInitial()
        assertFalse(initial.onlyWithEntries)
        assertEquals(listOf(colleague.user!!.id), initial.users.map { it.id })
        assertEquals("quarter", initial.periodKind)
        assertFalse(initial.unrestricted)
    }

    @Test
    fun `a free period over the turn of the year is shown whole and cut to 400 days`() {
        val own = createEmployee("custom-own")
        val colleague = createEmployee("custom-colleague")
        logon(TEST_ADMIN_USER)
        initTestDB.addGroup("$PREFIX.custom", own.user!!.username!!, colleague.user!!.username!!)
        val year = LocalDate.now().year + 2
        insertVacation(colleague, own, LocalDate.of(year, 12, 29), LocalDate.of(year + 1, 1, 2), VacationStatus.APPROVED)

        logon(own.user!!)
        val request = VacationExportRequest(
            userIds = listOf(colleague.user!!.id!!), periodKind = "custom",
            from = LocalDate.of(year, 11, 1), until = LocalDate.of(year + 1, 1, 31),
        )
        val view = vacationExportRest.view(request)
        assertEquals(92, view.days.size)
        val vacations = view.rows.single().vacations
        assertEquals(listOf(LocalDate.of(year, 12, 29)), vacations.map { it.startDate })
        assertEquals(listOf(LocalDate.of(year + 1, 1, 2)), vacations.map { it.endDate })
        assertEquals("custom", vacationExportRest.getInitial().periodKind)

        request.until = LocalDate.of(year + 3, 1, 1)
        assertEquals(401, vacationExportRest.view(request).days.size, "From plus 400 days at most.")
    }

    @Test
    fun `availabilities are shown only if asked for, as the vacations of the same users`() {
        val own = createEmployee("avail-own")
        val colleague = createEmployee("avail-colleague")
        val finance = createEmployee("avail-finance", finance = true)
        logon(TEST_ADMIN_USER)
        initTestDB.addGroup("$PREFIX.avail", own.user!!.username!!, colleague.user!!.username!!)
        val year = LocalDate.now().year + 2
        logon(TEST_HR_USER)
        availabilityDao.insert(AvailabilityDO().also {
            it.user = colleague.user
            it.startDate = LocalDate.of(year, 3, 25)
            it.endDate = LocalDate.of(year, 4, 10)
            it.type = "Workation"
            it.status = AvailabilityStatus.REACHABLE_IF_NEEDED
            it.comment = "public"
            it.internalComment = "internal"
        })
        val request = VacationExportRequest(
            userIds = listOf(colleague.user!!.id!!), from = LocalDate.of(year, 4, 1), until = LocalDate.of(year, 6, 30),
        )

        logon(own.user!!)
        assertTrue(vacationExportRest.view(request).rows.single().availabilities.isEmpty(), "Not asked for.")
        request.absenceKinds = listOf(AbsenceKind.VACATION, AbsenceKind.NOT_AVAILABLE)
        assertTrue(vacationExportRest.view(request).rows.single().availabilities.isEmpty(), "Not of this state.")
        request.absenceKinds = AbsenceKind.entries
        val availability = vacationExportRest.view(request).rows.single().availabilities.single()
        // Cut to the quarter, with the public comment only (the dto has no internal one).
        assertEquals(LocalDate.of(year, 4, 1), availability.startDate)
        assertEquals(LocalDate.of(year, 4, 10), availability.endDate)
        assertEquals("public", availability.comment)
        // A colleague is told the status only, the type may be personal (AvailabilityDao.labelFor).
        assertEquals(translate("availability.status.reachableIfNeeded"), availability.label)
        assertFalse(availability.absent)
        assertEquals(AbsenceKind.entries, vacationExportRest.getInitial().absenceKinds, "Stored for next time.")
        assertEquals(AvailabilityStatus.REACHABLE_IF_NEEDED, availability.status)
        logon(colleague.user!!)
        assertTrue(vacationExportRest.view(request).rows.single().availabilities.single().label.startsWith("Workation ("))
        logon(own.user!!)

        // Finance staff may pick everybody and see their vacations, but the availability entries only as anybody else
        // (AbsenceVisibility): not of people sharing no group with them.
        logon(finance.user!!)
        assertTrue(vacationExportRest.view(request).rows.single().availabilities.isEmpty())
    }

    @Test
    fun `a normal user sees nothing of previous years, HR and finance staff do`() {
        val own = createEmployee("past-own")
        val colleague = createEmployee("past-colleague")
        val finance = createEmployee("past-finance", finance = true)
        // Only HR staff may enter a vacation beginning in the past.
        val hr = createEmployee("past-hr", hrAccess = true)
        logon(TEST_ADMIN_USER)
        initTestDB.addGroup("$PREFIX.past", own.user!!.username!!, colleague.user!!.username!!)
        val year = LocalDate.now().year
        insertVacation(
            colleague, own, LocalDate.of(year - 1, 12, 28), LocalDate.of(year, 1, 2), VacationStatus.APPROVED, hr.user!!,
        )
        fun request(from: LocalDate, until: LocalDate) =
            VacationExportRequest(userIds = listOf(colleague.user!!.id!!), dayWidth = "fit", from = from, until = until)

        logon(own.user!!)
        val previousQuarter = vacationExportRest.view(request(LocalDate.of(year - 1, 10, 1), LocalDate.of(year - 1, 12, 31)))
        assertTrue(previousQuarter.days.isEmpty() && previousQuarter.rows.isEmpty(), "Previous year: nothing.")
        // Across the turn of the year: from 1 January on, the vacation cut off there.
        val turn = vacationExportRest.view(request(LocalDate.of(year - 1, 12, 1), LocalDate.of(year, 1, 31)))
        assertEquals(LocalDate.of(year, 1, 1), turn.days.first().date)
        assertEquals(31, turn.days.size)
        // Its days of the previous year aren't told.
        assertEquals(LocalDate.of(year, 1, 1), turn.rows.single().vacations.single().startDate)
        val initial = vacationExportRest.getInitial()
        assertEquals(LocalDate.of(year, 1, 1), initial.earliestDate)
        assertEquals("fit", initial.dayWidth)

        logon(finance.user!!)
        val financeView = vacationExportRest.view(request(LocalDate.of(year - 1, 10, 1), LocalDate.of(year - 1, 12, 31)))
        assertEquals(LocalDate.of(year - 1, 10, 1), financeView.days.first().date)
        assertEquals(1, financeView.rows.single().vacations.size)
        assertNull(vacationExportRest.getInitial().earliestDate)
    }

    @Test
    fun `favorites store a choice of users and groups, applied as far as the user may pick it`() {
        val own = createEmployee("fav-own")
        val colleague = createEmployee("fav-colleague")
        val stranger = createEmployee("fav-stranger")
        logon(TEST_ADMIN_USER)
        val team = initTestDB.addGroup("$PREFIX.fav", own.user!!.username!!, colleague.user!!.username!!)

        logon(own.user!!)
        var favorites = vacationExportRest.createFavorite(
            "Team",
            VacationExportRequest(userIds = listOf(colleague.user!!.id!!, stranger.user!!.id!!), groupIds = listOf(team.id!!)),
        )
        favorites = vacationExportRest.createFavorite("Team", VacationExportRequest(userIds = listOf(own.user!!.id!!)))
        assertEquals(2, favorites.size)
        assertEquals(2, favorites.map { it.name }.toSet().size, "Names are unique.")
        val first = favorites.first { it.userIds.contains(colleague.user!!.id) }
        assertEquals(listOf(team.id), first.groupIds)
        // As selectFavorite applies it: without the stranger, so the page's choice reads as the favorite.
        assertEquals(listOf(colleague.user!!.id), first.userIds)
        assertEquals(favorites.map { it.id }, vacationExportRest.getInitial().favorites.map { it.id })

        // The stranger isn't of an own group: not applied.
        val selection = vacationExportRest.selectFavorite(first.id)
        assertEquals(listOf(colleague.user!!.id), selection.users.map { it.id })
        assertEquals(listOf(team.id), selection.groups.map { it.id })

        favorites = vacationExportRest.updateFavorite(first.id, VacationExportRequest(groupIds = listOf(team.id!!)))
        assertTrue(favorites.first { it.id == first.id }.userIds.isEmpty())
        favorites = vacationExportRest.renameFavorite(first.id, "Renamed")
        assertEquals("Renamed", favorites.first { it.id == first.id }.name)
        favorites = vacationExportRest.deleteFavorite(first.id)
        assertEquals(1, favorites.size)

        // As the user pref is stored (JSON of the fields) and read again.
        val pref = VacationExportRest.VacationExportUserPref(
            favorites = listOf(VacationExportRest.VacationExportFavorite("Team", listOf(1L), listOf(2L)).also { it.id = 3 }),
        )
        val json = UserPrefDao.objectMapper.writeValueAsString(pref)
        val read = UserPrefDao.objectMapper.readValue(json, VacationExportRest.VacationExportUserPref::class.java)
        val favorite = read.favorites!!.single()
        assertEquals(listOf("Team", 3L, listOf(1L), listOf(2L)), listOf(favorite.name, favorite.id, favorite.userIds, favorite.groupIds))
    }

    @Test
    fun `the quick view picks users of the own groups, freelancers included, and stores nothing`() {
        val own = createEmployee("quick-own")
        val colleague = createEmployee("quick-colleague")
        val stranger = createEmployee("quick-stranger")
        val freelancer = createUser("quick-freelancer")
        val finance = createEmployee("quick-finance", finance = true)
        logon(TEST_ADMIN_USER)
        val quick =
            initTestDB.addGroup("$PREFIX.quick", own.user!!.username!!, colleague.user!!.username!!, freelancer.username!!)
        initTestDB.addGroup("$PREFIX.quickOther", stranger.user!!.username!!)
        val monday = PFDay.now().beginOfWeek.date
        insertVacation(colleague, own, monday.plusDays(14), monday.plusDays(18), VacationStatus.APPROVED)
        logon(TEST_HR_USER)
        availabilityDao.insert(AvailabilityDO().also {
            it.user = freelancer
            it.startDate = monday.plusDays(7)
            it.endDate = monday.plusDays(9)
            it.status = AvailabilityStatus.NOT_AVAILABLE
        })

        logon(own.user!!)
        val pickable = vacationExportRest.users("$PREFIX.quick", null).map { it.id }
        assertTrue(pickable.containsAll(listOf(own.user!!.id, colleague.user!!.id, freelancer.id)), "Own group.")
        assertFalse(pickable.contains(stranger.user!!.id), "Not of an own group.")
        assertEquals(listOf(freelancer.id), vacationExportRest.users("quick-freelancer lastname", null).map { it.id })

        val view = vacationExportRest.userView(listOf(colleague.user!!.id!!), groupIds = null, weeks = null)
        assertEquals(monday, view.days.first().date)
        assertEquals(8 * 7, view.days.size)
        assertEquals(listOf(monday.plusDays(14)), view.rows.single().vacations.map { it.startDate })
        assertEquals(colleague.user!!.id, view.rows.single().user.id, "The row is keyed by the user.")
        // A freelancer has no employee: their availability entries only.
        val freelancerRow = vacationExportRest.userView(listOf(freelancer.id!!), groupIds = null, weeks = 4).rows.single()
        assertTrue(freelancerRow.vacations.isEmpty())
        assertTrue(freelancerRow.availabilities.single().absent)
        assertEquals(12 * 7, vacationExportRest.userView(listOf(freelancer.id!!), groupIds = null, weeks = 99).days.size, "At most 12 weeks.")
        assertTrue(vacationExportRest.userView(listOf(stranger.user!!.id!!), groupIds = null, weeks = null).rows.isEmpty(), "Not to be picked.")
        // Several at once: a row each, in the order asked for, each with their own absences.
        val rows = vacationExportRest.userView(
            listOf(freelancer.id!!, stranger.user!!.id!!, colleague.user!!.id!!, freelancer.id!!), groupIds = null, weeks = null,
        ).rows
        assertEquals(listOf(freelancer.id, colleague.user!!.id), rows.map { it.user.id }, "Stranger and duplicate dropped.")
        assertEquals(listOf(1, 0), rows.map { it.availabilities.size })
        assertEquals(listOf(0, 1), rows.map { it.vacations.size })
        assertTrue(vacationExportRest.getInitial().users.isEmpty(), "The team calendar's choice isn't touched.")
        // The team calendar, too, shows the members of a group without an employee: their availability entries.
        assertEquals(
            setOf(own.user!!.id, colleague.user!!.id, freelancer.id),
            ids(VacationExportRequest(groupIds = listOf(quick.id!!))),
        )
        val calendar = vacationExportRest.view(
            VacationExportRequest(
                userIds = listOf(freelancer.id!!), absenceKinds = AbsenceKind.entries,
                from = monday, until = monday.plusDays(27),
            )
        )
        assertTrue(calendar.rows.single().availabilities.single().absent)

        logon(finance.user!!)
        assertTrue(vacationExportRest.users("$PREFIX.quick", null).map { it.id }.contains(stranger.user!!.id))
    }

    @Test
    fun `the quick view adds the members of the groups the user may pick after the users asked for`() {
        val own = createEmployee("quickGroup-own")
        val colleague = createEmployee("quickGroup-colleague")
        val stranger = createEmployee("quickGroup-stranger")
        val freelancer = createUser("quickGroup-freelancer")
        val finance = createEmployee("quickGroup-finance", finance = true)
        logon(TEST_ADMIN_USER)
        val team = initTestDB.addGroup(
            "$PREFIX.quickGroup", own.user!!.username!!, colleague.user!!.username!!, freelancer.username!!,
        )
        val other = initTestDB.addGroup("$PREFIX.quickGroupOther", stranger.user!!.username!!)

        logon(own.user!!)
        // All words of the search, in any order.
        assertEquals(listOf(team.id), vacationExportRest.groups("quickgroup $PREFIX", null).map { it.id })
        assertTrue(vacationExportRest.groups("quickGroup nothing", null).isEmpty())
        val rows = vacationExportRest.userView(listOf(freelancer.id!!), listOf(team.id!!), null).rows
        // The users asked for first, then the members by name, each once.
        assertEquals(
            listOf(freelancer.id, colleague.user!!.id, own.user!!.id),
            rows.map { it.user.id },
        )
        assertTrue(
            vacationExportRest.userView(null, listOf(other.id!!), null).rows.isEmpty(),
            "Not an own group: refused.",
        )
        logon(finance.user!!)
        assertEquals(
            listOf(stranger.user!!.id),
            vacationExportRest.userView(null, listOf(other.id!!), null).rows.map { it.user.id },
            "Finance staff may pick every group.",
        )
    }

    @Test
    fun `a choice stored before the absence kinds reads as the vacations and, if shown, the availabilities`() {
        fun read(json: String) = UserPrefDao.objectMapper.readValue(json, VacationExportRest.VacationExportUserPref::class.java)
            .storedAbsenceKinds()
        assertEquals(AbsenceKind.entries, read("{\"showAvailabilities\":true}"))
        assertEquals(listOf(AbsenceKind.VACATION), read("{\"showAvailabilities\":false}"))
        assertEquals(listOf(AbsenceKind.VACATION), read("{}"))
        assertEquals(listOf(AbsenceKind.NOT_AVAILABLE), read("{\"showAvailabilities\":true,\"absenceKinds\":[\"NOT_AVAILABLE\"]}"))
    }

    @Test
    fun `a choice stored with employees reads as their users`() {
        val own = createEmployee("migrate-own")
        val colleague = createEmployee("migrate-colleague")
        logon(TEST_ADMIN_USER)
        initTestDB.addGroup("$PREFIX.migrate", own.user!!.username!!, colleague.user!!.username!!)
        logon(own.user!!)
        assertEquals(listOf(colleague.user!!.id), vacationExportRest.migrateEmployeeIds(listOf(colleague.id!!, -1L)))
    }

    private fun ids(request: VacationExportRequest): Set<Long?> =
        persistenceService.runReadOnly { vacationExportRest.resolveUsers(request).map { it.id }.toSet() }

    private fun insertVacation(
        employee: EmployeeDO,
        manager: EmployeeDO,
        startDate: LocalDate,
        endDate: LocalDate,
        status: VacationStatus,
        asUser: PFUserDO? = null,
    ) {
        val loggedInUser = ThreadLocalUserContext.loggedInUser
        asUser?.let { logon(it) } ?: logon(TEST_ADMIN_USER)
        vacationDao.insert(VacationDO().also {
            it.employee = employee
            it.manager = manager
            it.replacement = manager
            it.startDate = startDate
            it.endDate = endDate
            it.status = status
            it.special = true
        }, checkAccess = false)
        loggedInUser?.let { logon(it) }
    }

    /** A user without an employee, e.g. a freelancer. */
    private fun createUser(name: String): PFUserDO {
        val loggedInUser = ThreadLocalUserContext.loggedInUser
        logon(TEST_ADMIN_USER)
        val user = PFUserDO()
        user.firstname = "$PREFIX.$name"
        user.lastname = "$name.lastname"
        user.username = "$PREFIX.$name.username"
        initTestDB.addUser(user)
        loggedInUser?.let { logon(it) }
        return user
    }

    private fun createEmployee(name: String, finance: Boolean = false, hrAccess: Boolean = false): EmployeeDO {
        val loggedInUser = ThreadLocalUserContext.loggedInUser
        logon(TEST_ADMIN_USER)
        val user = PFUserDO()
        user.firstname = "$PREFIX.$name"
        user.lastname = "$name.lastname"
        user.username = "$PREFIX.$name.username"
        if (hrAccess) {
            user.addRight(UserRightDO(UserRightId.HR_VACATION, UserRightValue.READWRITE))
        }
        initTestDB.addUser(user)
        // The HR right is available to members of the HR group only.
        listOfNotNull(
            ProjectForgeGroup.HR_GROUP.takeIf { hrAccess },
            ProjectForgeGroup.FINANCE_GROUP.takeIf { finance },
        ).forEach {
            val group = getGroup(it.toString())
            group.assignedUsers!!.add(user)
            groupDao.update(group)
        }
        val employee = EmployeeDO()
        employee.user = user
        employeeDao.insert(employee, checkAccess = false)
        loggedInUser?.let { logon(it) }
        return employee
    }

    companion object {
        private const val PREFIX = "VacationExportRestTest"
    }
}
