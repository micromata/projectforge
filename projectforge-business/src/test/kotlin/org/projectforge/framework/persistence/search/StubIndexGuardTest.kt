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


package org.projectforge.framework.persistence.search

import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test
import org.projectforge.business.address.AddressbookDO
import org.projectforge.business.fibu.KundeDO
import org.projectforge.business.test.AbstractTestBase
import org.projectforge.framework.persistence.user.entities.PFUserDO
import org.springframework.beans.factory.annotation.Autowired

/**
 * The REST layer posts references as id-only stubs, which Hibernate Search indexes without their fields: such an
 * entity is re-indexed after the commit ([StubIndexGuard]). Detection only, the effect on the index shows on a
 * running server (in the tests the index got the fields anyway).
 */
class StubIndexGuardTest : AbstractTestBase() {
    @Autowired
    private lateinit var stubIndexGuard: StubIndexGuard

    @Test
    fun `an id-only stub of an embedded indexed relation is detected, managed objects and proxies aren't`() {
        val userId = getUserId(TEST_USER)
        persistenceService.runInTransaction { context ->
            val em = context.em
            fun addressbookOf(owner: PFUserDO?) = AddressbookDO().also { it.owner = owner }
            Assertions.assertTrue(
                stubIndexGuard.hasUnmanagedReferences(em, addressbookOf(PFUserDO().also { it.id = userId })),
                "A stub carrying only the id, as posted via REST.",
            )
            Assertions.assertFalse(
                stubIndexGuard.hasUnmanagedReferences(em, addressbookOf(em.find(PFUserDO::class.java, userId))),
                "A user managed by the persistence context.",
            )
            Assertions.assertFalse(
                stubIndexGuard.hasUnmanagedReferences(em, addressbookOf(em.getReference(PFUserDO::class.java, userId))),
                "A proxy, initialized by Hibernate Search when needed.",
            )
            Assertions.assertFalse(stubIndexGuard.hasUnmanagedReferences(em, addressbookOf(null)), "No owner.")
            Assertions.assertFalse(
                stubIndexGuard.hasUnmanagedReferences(em, addressbookOf(PFUserDO())),
                "A new object without id isn't a stub.",
            )
        }
    }

    @Test
    fun `an entity without embedded indexed relations has nothing to detect`() {
        persistenceService.runInTransaction { context ->
            Assertions.assertFalse(stubIndexGuard.hasUnmanagedReferences(context.em, KundeDO()))
        }
    }
}
