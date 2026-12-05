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

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.projectforge.business.test.AbstractTestBase
import org.projectforge.business.user.service.UserPrefService
import org.projectforge.framework.access.AccessException
import org.springframework.beans.factory.annotation.Autowired

class GettingStartedRestTest : AbstractTestBase() {
    @Autowired
    private lateinit var gettingStartedRest: GettingStartedRest

    @Autowired
    private lateinit var userPrefService: UserPrefService

    @Test
    fun `an ordinary user neither reads nor dismisses the first steps`() {
        logon(TEST_USER)
        assertThrows<AccessException> { gettingStartedRest.status() }
        assertThrows<AccessException> { gettingStartedRest.dismiss() }
    }

    @Test
    fun `an administrator reads and dismisses the first steps`() {
        logon(TEST_ADMIN_USER)
        val status = gettingStartedRest.status()
        // The test database has users and structure elements, so both steps are done already.
        assertTrue(status.usersDone)
        assertTrue(status.structureDone)
        assertFalse(status.show)
        assertFalse(gettingStartedRest.dismiss().show)
        val pref = userPrefService.getEntry(
            GettingStartedRest.PREF_AREA, GettingStartedRest.PREF_NAME, GettingStartedRest.Pref::class.java,
        )
        assertTrue(pref?.dismissed == true, "The dismissal is stored for the administrator.")
    }

    @Test
    fun `the card is shown until both steps are done or it is dismissed`() {
        assertTrue(GettingStartedRest.status(usersDone = false, structureDone = false, dismissed = false).show)
        assertTrue(GettingStartedRest.status(usersDone = true, structureDone = false, dismissed = false).show)
        assertTrue(GettingStartedRest.status(usersDone = false, structureDone = true, dismissed = false).show)
        assertFalse(GettingStartedRest.status(usersDone = true, structureDone = true, dismissed = false).show)
        assertFalse(GettingStartedRest.status(usersDone = false, structureDone = false, dismissed = true).show)
    }
}
