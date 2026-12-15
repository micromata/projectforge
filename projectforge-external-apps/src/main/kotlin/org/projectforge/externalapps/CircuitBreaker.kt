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

/**
 * A circuit breaker for the calls of an app: after [threshold] failures in a row it opens for [openMillis], no calls
 * are made then. Afterwards one more call is tried (half open): its failure opens it again at once, its success closes
 * it.
 */
class CircuitBreaker(
    private val threshold: Int = 3,
    private val openMillis: Long = 5 * 60_000L,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private var failures = 0

    /** 0: closed. */
    private var openUntil = 0L

    /** Whether calls are refused now. */
    val isOpen: Boolean
        @Synchronized get() = clock() < openUntil

    /** Until when calls are refused, null if they aren't. */
    val pausedUntil: Long?
        @Synchronized get() = openUntil.takeIf { clock() < it }

    @Synchronized
    fun success() {
        failures = 0
        openUntil = 0
    }

    @Synchronized
    fun failure() {
        failures++
        val halfOpen = openUntil > 0 // Was open, the trial failed.
        if (halfOpen || failures >= threshold) {
            openUntil = clock() + openMillis
        }
    }
}
