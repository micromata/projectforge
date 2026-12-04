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

package org.projectforge.business.lanesandplanes

import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * Request body of `POST /ext/users`. Fields not set aren't sent at all, so the values maintained in Lanes & Planes
 * (e.g. roles, travel policy groups, managers) are kept: only fields sent empty are cleared there. Never sent:
 * `middle_name` (there is none in ProjectForge, the one in L&P matters for tickets), `abbreviation` (the nickname
 * in ProjectForge isn't the abbreviation of L&P) and `reference_cost_center` (the Kost1 of an employee isn't among
 * the cost centers sent).
 */
data class LanesAndPlanesUsersRequest(val users: List<LanesAndPlanesUser>)

@JsonInclude(JsonInclude.Include.NON_NULL)
data class LanesAndPlanesUser(
    /** The id of the ProjectForge user; not sent for the additional users (so kept in Lanes & Planes). */
    val ident: String? = null,
    @param:JsonProperty("first_name")
    val firstName: String,
    @param:JsonProperty("last_name")
    val lastName: String,
    /** The unique key of the user in Lanes & Planes. */
    val email: String,
    @param:JsonProperty("personnel_number")
    val personnelNumber: String? = null,
    /** The account of the employee (number of the DATEV account). */
    @param:JsonProperty("creditor_account")
    val creditorAccount: String? = null,
    /** The Kost2: the general ones and the bookable ones. */
    @param:JsonProperty("cost_units")
    val costUnits: List<LanesAndPlanesCostObject>? = null,
    /** The general Kost1. */
    @param:JsonProperty("cost_centers")
    val costCenters: List<LanesAndPlanesCostObject>? = null,
    @param:JsonProperty("accounting_invoice_profile_ids")
    val accountingInvoiceProfileIds: List<Long>,
)

data class LanesAndPlanesCostObject(val ident: String, val name: String)
