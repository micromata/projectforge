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

package org.projectforge.plugins.datatransfer

import jakarta.annotation.PostConstruct
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.projectforge.business.test.AbstractTestBase
import org.projectforge.framework.access.AccessException
import org.projectforge.plugins.datatransfer.rest.DataTransferFilesRest
import org.springframework.beans.factory.annotation.Autowired
import java.util.Date

/**
 * The read state of the observers: an upload of somebody else is unread (menu badge) until the observer opens the area,
 * the own upload isn't, nor are uploads for users not observing or without access.
 */
class DataTransferReadStateTest : AbstractTestBase() {
    @Autowired
    private lateinit var dataTransferAreaDao: DataTransferAreaDao

    @Autowired
    private lateinit var filesRest: DataTransferFilesRest

    @Autowired
    private lateinit var readStateService: DataTransferReadStateService

    @Autowired
    private lateinit var testService: DataTransferTestService

    init {
        DataTransferTestService.addPluginEntitiesForTestMode()
    }

    @PostConstruct
    private fun postConstruct() {
        initTestFileStore()
    }

    @Test
    fun `uploads of others are unread for the observers until they open the area`() {
        val admin = logon(TEST_USER)
        val user2 = getUser(TEST_USER2)
        val hrUser = getUser(TEST_HR_USER) // Access, but no observer.
        val financeUser = getUser(TEST_FINANCE_USER) // Observer, but no access.
        val area = testService.createArea("read state test", accessUsers = listOf(user2, hrUser))
        area.observerIds = listOf(admin, user2, financeUser).joinToString(",") { "${it.id}" }
        dataTransferAreaDao.update(area, checkAccess = false)
        val areaId = area.id!!

        logon(TEST_USER2)
        val before = Date()
        assertNotNull(testService.createFile(area, "first.txt"))
        assertEquals(1, readStateService.getUnread(admin.id!!).areas, "upload of another observer")
        assertEquals(0, readStateService.getUnread(user2.id!!).areas, "own upload")
        assertEquals(0, readStateService.getUnread(hrUser.id!!).areas, "no observer")
        assertEquals(0, readStateService.getUnread(financeUser.id!!).areas, "no access")
        assertTrue(readStateService.getLastSeen(areaId, admin.id!!)!! < before, "the first upload is new")
        assertNull(readStateService.getLastSeen(areaId, hrUser.id!!), "no observer, no read state")

        // Somebody else marks nothing: no read state for a user not observing, no access for one without it.
        logon(TEST_HR_USER)
        filesRest.markRead(areaId)
        assertNull(readStateService.getLastSeen(areaId, hrUser.id!!))
        logon(TEST_FINANCE_USER)
        suppressErrorLogs {
            assertThrows(AccessException::class.java) { filesRest.markRead(areaId) }
        }
        assertEquals(1, readStateService.getUnread(admin.id!!).areas)

        // The observer opens the area.
        logon(TEST_USER)
        filesRest.markRead(areaId)
        assertEquals(0, readStateService.getUnread(admin.id!!).areas)
        assertFalse(readStateService.getLastSeen(areaId, admin.id!!)!! < before)

        // The admin uploads: unread for the other observer, not for the admin.
        assertNotNull(testService.createFile(area, "second.txt"))
        assertEquals(1, readStateService.getUnread(user2.id!!).areas)
        assertEquals(0, readStateService.getUnread(admin.id!!).areas)

        // Removed as observer and added again by the form: the former unread uploads don't count anymore.
        val dbArea = dataTransferAreaDao.find(areaId, checkAccess = false)!!
        dbArea.observerIds = "${admin.id}"
        dataTransferAreaDao.update(dbArea, checkAccess = false)
        assertEquals(0, readStateService.getUnread(user2.id!!).areas, "no observer anymore")
        dbArea.observerIds = "${admin.id},${user2.id}"
        dataTransferAreaDao.update(dbArea, checkAccess = false)
        assertEquals(0, readStateService.getUnread(user2.id!!).areas, "observer again, without the former state")
        assertNull(readStateService.getLastSeen(areaId, user2.id!!))

        // Gone with the area.
        dataTransferAreaDao.delete(dataTransferAreaDao.find(areaId, checkAccess = false)!!, checkAccess = false)
        assertEquals(0, readStateService.getUnread(user2.id!!).areas)
        assertNull(readStateService.getLastSeen(areaId, user2.id!!))
    }

    @Test
    fun `an external upload is unread for all observers, observing anew starts without unread uploads`() {
        val admin = logon(TEST_USER)
        val user2 = getUser(TEST_USER2)
        val area = testService.createArea("read state external test", accessUsers = listOf(user2))
        area.observerIds = "${admin.id},${user2.id}"
        dataTransferAreaDao.update(area, checkAccess = false)
        val areaId = area.id!!

        readStateService.onUpload(area, null, Date()) // External upload: no user.
        assertEquals(1, readStateService.getUnread(admin.id!!).areas)
        assertEquals(1, readStateService.getUnread(user2.id!!).areas)

        // user2 stops observing (the unread state stays in the table) and observes again by the toggle.
        logon(TEST_USER2)
        filesRest.observe(areaId, DataTransferFilesRest.ObserveRequest(false))
        assertEquals(0, readStateService.getUnread(user2.id!!).areas, "no observer anymore")
        filesRest.observe(areaId, DataTransferFilesRest.ObserveRequest(true))
        assertEquals(0, readStateService.getUnread(user2.id!!).areas, "observer again, without the former state")
        assertNull(readStateService.getLastSeen(areaId, user2.id!!))
        assertEquals(1, readStateService.getUnread(admin.id!!).areas, "the other observer is untouched")

        // The tests share the database: no unread area is left for the others.
        dataTransferAreaDao.delete(dataTransferAreaDao.find(areaId, checkAccess = false)!!, checkAccess = false)
    }

    @Test
    fun `the personal box is counted apart from the areas`() {
        val user = logon(TEST_USER2)
        val box = testService.createPersonalBox(user)
        readStateService.onUpload(box, getUserId(TEST_USER), Date())
        val unread = readStateService.getUnread(user.id!!)
        assertTrue(unread.personalBox)
        assertEquals(0, unread.areas)
        filesRest.markRead(box.id!!)
        assertFalse(readStateService.getUnread(user.id!!).personalBox)
    }
}
