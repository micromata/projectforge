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


package org.projectforge.externalapps

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CircuitBreakerTest {
    private var now = 1_000L

    private val breaker = CircuitBreaker(threshold = 3, openMillis = 100, clock = { now })

    @Test
    fun `opens after the failures in a row, tries once again after the pause`() {
        breaker.failure()
        breaker.failure()
        assertFalse(breaker.isOpen)
        breaker.failure()
        assertTrue(breaker.isOpen)
        assertEquals(1_100L, breaker.pausedUntil)

        now += 100 // Half open: one trial.
        assertFalse(breaker.isOpen)
        assertNull(breaker.pausedUntil)
        breaker.failure() // Its failure opens it again at once.
        assertTrue(breaker.isOpen)

        now += 100
        breaker.success()
        assertFalse(breaker.isOpen)
        breaker.failure()
        breaker.failure()
        assertFalse(breaker.isOpen, "closed again: the count starts anew")
    }

    @Test
    fun `a success between failures resets the count`() {
        breaker.failure()
        breaker.failure()
        breaker.success()
        breaker.failure()
        breaker.failure()
        assertFalse(breaker.isOpen)
    }
}
