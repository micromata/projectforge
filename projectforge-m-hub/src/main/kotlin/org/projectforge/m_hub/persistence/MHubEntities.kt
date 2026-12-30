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

package org.projectforge.m_hub.persistence

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Index
import jakarta.persistence.Table
import jakarta.persistence.UniqueConstraint
import org.projectforge.m_hub.contract.TenantStatus
import java.util.Date

/**
 * The binding of the tenant of the Hub (contract 4.2): ProjectForge serves exactly one (one deployment per tenant), a
 * purged one stays as a tombstone.
 */
@Entity
@Table(
    name = "T_PF_M_HUB_TENANT",
    uniqueConstraints = [UniqueConstraint(name = "unique_t_pf_m_hub_tenant", columnNames = ["issuer", "external_id"])],
)
open class MHubTenantDO {
    @get:Id
    @get:GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "hibernate_sequence")
    @get:Column(name = "pk")
    open var id: Long? = null

    @get:Column(length = 320, nullable = false)
    open var issuer: String? = null

    @get:Column(name = "external_id", length = 128, nullable = false)
    open var externalId: String? = null

    @get:Column(length = 320)
    open var name: String? = null

    @get:Enumerated(EnumType.STRING)
    @get:Column(length = 20, nullable = false)
    open var status: TenantStatus? = null

    /** The external id of the group whose members are admins of ProjectForge (contract 4.4). */
    @get:Column(name = "admin_group_external_id", length = 128)
    open var adminGroupExternalId: String? = null

    @get:Column(nullable = false)
    open var created: Date? = null

    @get:Column(name = "last_update", nullable = false)
    open var lastUpdate: Date? = null
}

/** A group of ProjectForge mirrored from the Hub: its external id there. */
@Entity
@Table(
    name = "T_PF_M_HUB_GROUP",
    uniqueConstraints = [
        UniqueConstraint(name = "unique_t_pf_m_hub_group_external_id", columnNames = ["external_id"]),
        UniqueConstraint(name = "unique_t_pf_m_hub_group_group", columnNames = ["group_fk"]),
    ],
)
open class MHubGroupDO {
    @get:Id
    @get:GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "hibernate_sequence")
    @get:Column(name = "pk")
    open var id: Long? = null

    @get:Column(name = "external_id", length = 128, nullable = false)
    open var externalId: String? = null

    @get:Column(name = "group_fk", nullable = false)
    open var groupId: Long? = null
}

/** A token id seen (a launch token, an event): accepted once per issuer until it expires (contract 3.4, 3.5). */
@Entity
@Table(
    name = "T_PF_M_HUB_JTI",
    uniqueConstraints = [UniqueConstraint(name = "unique_t_pf_m_hub_jti", columnNames = ["issuer", "jti"])],
    indexes = [Index(name = "idx_t_pf_m_hub_jti_expires", columnList = "expires")],
)
open class MHubJtiDO {
    @get:Id
    @get:GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "hibernate_sequence")
    @get:Column(name = "pk")
    open var id: Long? = null

    @get:Column(length = 320, nullable = false)
    open var issuer: String? = null

    @get:Column(length = 320, nullable = false)
    open var jti: String? = null

    @get:Column(nullable = false)
    open var expires: Date? = null
}

/** A session of the Hub (by its sid) or all sessions of a user logged out (event session.logout, contract 8.2). */
@Entity
@Table(
    name = "T_PF_M_HUB_LOGOUT",
    indexes = [
        Index(name = "idx_t_pf_m_hub_logout_sid", columnList = "sid"),
        Index(name = "idx_t_pf_m_hub_logout_user", columnList = "user_external_id"),
    ],
)
open class MHubLogoutDO {
    @get:Id
    @get:GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "hibernate_sequence")
    @get:Column(name = "pk")
    open var id: Long? = null

    @get:Column(length = 320)
    open var sid: String? = null

    @get:Column(name = "user_external_id", length = 128)
    open var userExternalId: String? = null

    @get:Column(name = "logged_out_at", nullable = false)
    open var loggedOutAt: Date? = null
}

/**
 * The setup of the instance by its connector (internal interface `POST /setup`, C4): what it sets up (`EMPTY_DATABASE`
 * or `TEST_DATA`, [org.projectforge.business.admin.SetupTarget]), when it started and when it finished (null: failed
 * or interrupted, or running). One row at most, [ID]: a second setup is refused by the key.
 */
@Entity
@Table(name = "T_PF_M_HUB_SETUP")
open class MHubSetupDO {
    @get:Id
    @get:Column(name = "pk")
    open var id: Long? = null

    @get:Column(length = 20, nullable = false)
    open var target: String? = null

    @get:Column(nullable = false)
    open var started: Date? = null

    @get:Column
    open var finished: Date? = null

    companion object {
        /** The key of the one row. */
        const val ID = 1L
    }
}

/**
 * A mail in the outbox (C5): one row per recipient, a user of the Hub by its external id; its subject (at most 200
 * characters, as the platform takes it) and the path of its link (null: none). The connector takes its id over into
 * the platform's outbox ([taken]) and reads subject, link and recipient when the platform fetches the entry; the
 * order is the key's (a sequence, not the order of the commits: no cursor, rows are marked by id).
 */
@Entity
@Table(
    name = "T_PF_M_HUB_OUTBOX",
    indexes = [Index(name = "idx_t_pf_m_hub_outbox_created", columnList = "created")],
)
open class MHubOutboxDO {
    @get:Id
    @get:GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "hibernate_sequence")
    @get:Column(name = "pk")
    open var id: Long? = null

    @get:Column(nullable = false)
    open var created: Date? = null

    @get:Column(name = "user_external_id", length = 128, nullable = false)
    open var userExternalId: String? = null

    @get:Column(length = 1000, nullable = false)
    open var subject: String? = null

    @get:Column(length = 2048)
    open var link: String? = null

    /** When the connector took the row over (null: not yet). */
    @get:Column
    open var taken: Date? = null
}
