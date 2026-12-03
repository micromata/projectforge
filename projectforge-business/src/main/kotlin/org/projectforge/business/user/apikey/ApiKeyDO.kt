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


package org.projectforge.business.user.apikey

import com.fasterxml.jackson.databind.annotation.JsonSerialize
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.FetchType
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Index
import jakarta.persistence.JoinColumn
import jakarta.persistence.ManyToOne
import jakarta.persistence.NamedQueries
import jakarta.persistence.NamedQuery
import jakarta.persistence.Table
import jakarta.persistence.UniqueConstraint
import org.projectforge.framework.json.IdOnlySerializer
import org.projectforge.framework.persistence.user.entities.PFUserDO
import java.time.LocalDate
import java.util.Date

/**
 * An api key of a user, for scripts and other machine clients of the api (`/api/v1/...`).
 *
 * Like [org.projectforge.business.user.StayLoggedInTokenDO] deliberately no
 * [org.projectforge.framework.persistence.entities.DefaultBaseDO]: a key is a credential, a revoked one has to be
 * gone (no `deleted` flag a lookup could still match), a history entry would contain the hash, and the lookup
 * happens before there is a logged-in user.
 *
 * [keyHash] is a SHA-256 of the key: the key itself is shown once, when it is created, and can't be reconstructed
 * from a database dump.
 */
@Entity
@Table(
    name = "T_PF_API_KEY",
    uniqueConstraints = [UniqueConstraint(columnNames = ["key_hash"])],
    indexes = [Index(name = "idx_fk_t_pf_api_key_user", columnList = "user_fk")],
)
@NamedQueries(
    NamedQuery(
        name = ApiKeyDO.FIND_BY_KEY_HASH,
        query = "from ApiKeyDO k join fetch k.user where k.keyHash = :keyHash",
    ),
    NamedQuery(
        name = ApiKeyDO.FIND_BY_USER,
        query = "from ApiKeyDO k where k.user.id = :userId order by k.created desc",
    ),
    NamedQuery(
        name = ApiKeyDO.FIND_ALL,
        query = "from ApiKeyDO k join fetch k.user order by k.created desc",
    ),
    NamedQuery(
        name = ApiKeyDO.UPDATE_LAST_USED,
        query = "update ApiKeyDO k set k.lastUsed = :lastUsed, k.lastUsedIp = :lastUsedIp where k.id = :id",
    ),
    NamedQuery(
        name = ApiKeyDO.DELETE_BY_ID,
        query = "delete from ApiKeyDO k where k.id = :id",
    ),
    NamedQuery(
        name = ApiKeyDO.DELETE_BY_ID_AND_USER,
        query = "delete from ApiKeyDO k where k.id = :id and k.user.id = :userId",
    ),
    NamedQuery(
        name = ApiKeyDO.DELETE_EXPIRED,
        query = "delete from ApiKeyDO k where k.validUntil < :expiredBefore",
    ),
)
open class ApiKeyDO {
    @get:Id
    @get:GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "hibernate_sequence")
    @get:Column(name = "pk")
    open var id: Long? = null

    /**
     * The owner. The key acts as this user, never with more rights than the user has at the moment.
     */
    @get:ManyToOne(fetch = FetchType.LAZY)
    @get:JoinColumn(name = "user_fk", nullable = false)
    @JsonSerialize(using = IdOnlySerializer::class)
    open var user: PFUserDO? = null

    /**
     * A label given by the user, e. g. the name of the script using the key.
     */
    @get:Column(length = MAX_NAME_LENGTH, nullable = false)
    open var name: String? = null

    /**
     * The first characters of the key, shown in lists so the user can tell the keys apart. Not secret: it is far
     * too short to be of any help in guessing a key.
     */
    @get:Column(name = "key_prefix", length = 20, nullable = false)
    open var keyPrefix: String? = null

    /**
     * Lowercase hex SHA-256 of the key, unsalted on purpose: the key is high entropy random (no dictionary attack to
     * protect against), and a salt would turn the lookup into a table scan.
     */
    @get:Column(name = "key_hash", length = 64, nullable = false)
    open var keyHash: String? = null

    /**
     * Comma separated names of [ApiKeyScope], see [ApiKeyScope.parse].
     */
    @get:Column(length = 1000, nullable = false)
    open var scopes: String? = null

    /**
     * The last day the key is valid (inclusive, in the time zone of its user). Mandatory, limited by
     * `projectforge.apiKeys.maxValidityDays`.
     */
    @get:Column(name = "valid_until", nullable = false)
    open var validUntil: LocalDate? = null

    /**
     * Optional: comma separated ip addresses and CIDR ranges the key may be used from, see
     * [org.projectforge.web.IpRanges]. Null means from anywhere.
     */
    @get:Column(name = "allowed_ips", length = MAX_ALLOWED_IPS_LENGTH)
    open var allowedIps: String? = null

    @get:Column(nullable = false)
    open var created: Date? = null

    /**
     * Not written on every request, see [ApiKeyDao.updateLastUsedIfDue].
     */
    @get:Column(name = "last_used")
    open var lastUsed: Date? = null

    /**
     * For displaying only.
     */
    @get:Column(name = "last_used_ip", length = MAX_IP_LENGTH)
    open var lastUsedIp: String? = null

    companion object {
        internal const val FIND_BY_KEY_HASH = "ApiKeyDO_FindByKeyHash"
        internal const val FIND_BY_USER = "ApiKeyDO_FindByUser"
        internal const val FIND_ALL = "ApiKeyDO_FindAll"
        internal const val UPDATE_LAST_USED = "ApiKeyDO_UpdateLastUsed"
        internal const val DELETE_BY_ID = "ApiKeyDO_DeleteById"
        internal const val DELETE_BY_ID_AND_USER = "ApiKeyDO_DeleteByIdAndUser"
        internal const val DELETE_EXPIRED = "ApiKeyDO_DeleteExpired"

        const val MAX_NAME_LENGTH = 255
        const val MAX_ALLOWED_IPS_LENGTH = 1000
        const val MAX_IP_LENGTH = 50
    }
}
