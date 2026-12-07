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

import org.projectforge.business.task.TaskTree
import org.projectforge.business.user.E2ETestAccountsService
import org.projectforge.business.user.UserGroupCache
import org.projectforge.business.user.service.UserPrefService
import org.projectforge.framework.access.AccessChecker
import org.projectforge.framework.persistence.user.api.ThreadLocalUserContext
import org.projectforge.rest.config.Rest
import org.projectforge.rest.core.AccessChecked
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/**
 * The "First steps" card of an administrator on a fresh installation (start page of projectforge-next): as long as
 * nobody but the administrator has an account or no structure element exists below the root, the start page shows
 * the steps to the first project (users, wizard, quick start) instead of forwarding to the calendar.
 *
 * Only for administrators: the steps are theirs, and the counts of users and structure elements are nobody else's
 * business. Computed from the caches ([UserGroupCache], [TaskTree]), so the call is cheap. Dismissed per user
 * ([UserPrefService], no DB migration).
 */
@RestController
@RequestMapping("${Rest.URL}/gettingStarted")
class GettingStartedRest {
    @Autowired
    private lateinit var accessChecker: AccessChecker

    @Autowired
    private lateinit var taskTree: TaskTree

    @Autowired
    private lateinit var userGroupCache: UserGroupCache

    @Autowired
    private lateinit var userPrefService: UserPrefService

    /**
     * @param show True if the card is shown: the installation is fresh and the card wasn't dismissed.
     * @param usersDone True if somebody besides the administrator has an active account (the E2E test accounts of the
     *   development mode don't count).
     * @param structureDone True if a structure element exists below the root.
     */
    data class Status(
        val show: Boolean,
        val usersDone: Boolean,
        val structureDone: Boolean,
    )

    /** The stored choice of the user (a class, not a bare Boolean, so it survives the JSON of the user prefs). */
    data class Pref(var dismissed: Boolean = false)

    @AccessChecked("Administrators only (checkIsLoggedInUserMemberOfAdminGroup)")
    @GetMapping
    fun status(): Status {
        accessChecker.checkIsLoggedInUserMemberOfAdminGroup()
        val loggedInUserId = ThreadLocalUserContext.loggedInUserId
        val usersDone = userGroupCache.allUsers.any {
            it.id != loggedInUserId && it.hasSystemAccess() && !E2ETestAccountsService.isTestAccount(it.username)
        }
        val structureDone = taskTree.rootTaskNode.children.orEmpty().any { !it.isDeleted }
        val dismissed = userPrefService.getEntry(PREF_AREA, PREF_NAME, Pref::class.java)?.dismissed == true
        return status(usersDone = usersDone, structureDone = structureDone, dismissed = dismissed)
    }

    /** Hides the card for good (for the logged-in administrator). */
    @AccessChecked("Administrators only (checkIsLoggedInUserMemberOfAdminGroup), own prefs")
    @PostMapping("dismiss")
    fun dismiss(): Status {
        accessChecker.checkIsLoggedInUserMemberOfAdminGroup()
        userPrefService.putEntry(PREF_AREA, PREF_NAME, Pref(dismissed = true))
        return status()
    }

    companion object {
        internal const val PREF_AREA = "gettingStarted"
        internal const val PREF_NAME = "card"

        /** The card is shown until both first steps are done, unless it was dismissed. */
        internal fun status(usersDone: Boolean, structureDone: Boolean, dismissed: Boolean) = Status(
            show = !dismissed && !(usersDone && structureDone),
            usersDone = usersDone,
            structureDone = structureDone,
        )
    }
}
