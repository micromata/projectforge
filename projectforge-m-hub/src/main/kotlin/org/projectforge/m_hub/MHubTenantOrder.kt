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

package org.projectforge.m_hub

import java.time.Instant
import org.springframework.stereotype.Service

/**
 * The order of the pushes of the tenant (`PUT /internal/m-hub/tenant`, [MHubInternalRest.putTenant]): the time (of the
 * connector's database) of the last status taken. A push is handled under its monitor. In memory: after a restart the
 * next push is taken (the connector pushes the status at every answer of the provisioning).
 */
@Service
class MHubTenantOrder {
    /** The `as_of` of the last push taken with one; read and written under the monitor of this object. */
    var last: Instant? = null
}
