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
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.projectforge.business.chat.ChatFileService
import org.projectforge.business.test.AbstractTestBase
import org.projectforge.framework.persistence.api.QueryFilter
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.util.AopTestUtils

/**
 * The access check of each area during the list query asks the hosts of synthetic areas (chat), whose map of areas
 * is loaded on first use. That load must not close the cursor of the list query (only the first area was listed on
 * a freshly started server).
 */
class DataTransferAreaDaoSelectTest : AbstractTestBase() {
    @Autowired
    private lateinit var chatFileService: ChatFileService

    @Autowired
    private lateinit var dataTransferAreaDao: DataTransferAreaDao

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
    fun `the list isn't cut by the first load of the synthetic areas`() {
        logon(TEST_USER)
        val ids = (1..3).map { testService.createArea("select test $it").id!! }
        resetSyntheticAreas()
        val listed = dataTransferAreaDao.select(QueryFilter()).mapNotNull { it.id }
        assertTrue(listed.containsAll(ids), "all areas listed: $ids, got $listed")
    }

    /** Forgets the loaded map of synthetic areas, as on a freshly started server. */
    private fun resetSyntheticAreas() {
        val target = AopTestUtils.getUltimateTargetObject<ChatFileService>(chatFileService)
        ChatFileService::class.java.getDeclaredField("loadedAreas").also { it.isAccessible = true }.set(target, null)
    }
}
