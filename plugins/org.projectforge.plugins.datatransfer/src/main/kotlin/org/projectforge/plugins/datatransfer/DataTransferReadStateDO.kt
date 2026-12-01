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

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import jakarta.persistence.UniqueConstraint
import java.util.Date

/**
 * Per observer and data transfer area: whether there are uploads of others the observer didn't see yet (menu badge),
 * and when the observer opened the area last (the files uploaded since are marked as new). Kept apart from the area,
 * so saving the area's form can't overwrite it.
 */
@Entity
@Table(
    name = "t_plugin_datatransfer_read_state",
    uniqueConstraints = [UniqueConstraint(
        name = "unique_t_plugin_datatransfer_read_state",
        columnNames = ["area_fk", "user_fk"],
    )],
)
open class DataTransferReadStateDO {
    @get:Id
    @get:GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "hibernate_sequence")
    @get:Column(name = "pk")
    open var id: Long? = null

    @get:Column(name = "area_fk", nullable = false)
    open var areaId: Long? = null

    @get:Column(name = "user_fk", nullable = false)
    open var userId: Long? = null

    /** When the observer opened the area last, null if never since observing it. */
    @get:Column(name = "last_seen")
    open var lastSeen: Date? = null

    /** Somebody else uploaded a file since [lastSeen]. */
    @get:Column(name = "unread", nullable = false)
    open var unread: Boolean = false
}
