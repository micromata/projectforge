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

package org.projectforge.rest.timesheet

import org.projectforge.business.PfCaches
import org.projectforge.business.fibu.kost.KostCache
import org.projectforge.framework.configuration.Configuration
import org.projectforge.framework.i18n.translate
import org.projectforge.framework.time.PFDay
import java.time.LocalDate

/**
 * The part of a [TimesheetDashboardBuilder.Resolver] all dashboards share: the names of the persons, the cost types
 * and the weeks from the caches. A dashboard adds only its own grouping ([group]).
 */
abstract class TimesheetDashboardResolver(
    private val caches: PfCaches,
    private val kostCache: KostCache,
) : TimesheetDashboardBuilder.Resolver {
    private val costConfigured = Configuration.instance.isCostConfigured

    override fun userName(userId: Long): String {
        return caches.getUser(userId)?.getFullname() ?: "#$userId"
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
