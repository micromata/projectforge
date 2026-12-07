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

import io.github.oshai.kotlinlogging.KotlinLogging
import org.projectforge.framework.persistence.jpa.PfPersistenceService
import org.projectforge.framework.time.TimeUnit
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.stereotype.Service
import java.security.MessageDigest
import java.time.LocalDate
import java.util.Date

private val log = KotlinLogging.logger {}

/**
 * Persistence of [ApiKeyDO]. No [org.projectforge.framework.persistence.api.BaseDao] (see [ApiKeyDO]): the access
 * rules (own keys only, admins all) are those of [ApiKeyService] and of the rest endpoints, the lookup by hash
 * happens before there is a logged-in user.
 */
@Service
class ApiKeyDao {
    @Autowired
    private lateinit var persistenceService: PfPersistenceService

    fun insert(entry: ApiKeyDO): ApiKeyDO {
        persistenceService.runInTransaction { context ->
            context.em.persist(entry)
            context.em.flush()
        }
        return entry
    }

    /**
     * @return The key (with its user fetched), or null if there is none for this plain key.
     */
    fun findByKey(key: String): ApiKeyDO? {
        return persistenceService.selectNamedSingleResult(
            ApiKeyDO.FIND_BY_KEY_HASH,
            ApiKeyDO::class.java,
            Pair("keyHash", hash(key)),
        )
    }

    fun findById(id: Long?): ApiKeyDO? {
        id ?: return null
        return persistenceService.runReadOnly { context ->
            context.em.find(ApiKeyDO::class.java, id)?.also { it.user?.id } // Owner id is needed by the caller.
        }
    }

    fun listByUser(userId: Long?): List<ApiKeyDO> {
        userId ?: return emptyList()
        return persistenceService.executeNamedQuery(
            ApiKeyDO.FIND_BY_USER,
            ApiKeyDO::class.java,
            Pair("userId", userId),
        )
    }

    fun listAll(): List<ApiKeyDO> {
        return persistenceService.executeNamedQuery(ApiKeyDO.FIND_ALL, ApiKeyDO::class.java)
    }

    /**
     * Refreshes [ApiKeyDO.lastUsed] and [ApiKeyDO.lastUsedIp], but at most once per [REFRESH_THRESHOLD_MILLIS]
     * (a script may call the api many times a second), or at once if the ip changed.
     */
    fun updateLastUsedIfDue(entry: ApiKeyDO, clientIp: String?) {
        val id = entry.id ?: return
        val now = System.currentTimeMillis()
        val lastUsed = entry.lastUsed?.time ?: 0
        val ip = clientIp?.take(ApiKeyDO.MAX_IP_LENGTH)
        if (now - lastUsed < REFRESH_THRESHOLD_MILLIS && ip == entry.lastUsedIp) {
            return
        }
        val date = Date(now)
        persistenceService.runInTransaction { context ->
            context.executeNamedUpdate(
                ApiKeyDO.UPDATE_LAST_USED,
                Pair("lastUsed", date),
                Pair("lastUsedIp", ip),
                Pair("id", id),
            )
        }
        entry.lastUsed = date
        entry.lastUsedIp = ip
    }

    /**
     * Deletes the key only if it belongs to the given user, so an id of another user's key deletes nothing.
     * @return 1, or 0 if the key isn't (or no longer) one of the user's.
     */
    fun deleteOfUser(userId: Long?, id: Long?): Int {
        userId ?: return 0
        id ?: return 0
        return persistenceService.runInTransaction { context ->
            context.executeNamedUpdate(ApiKeyDO.DELETE_BY_ID_AND_USER, Pair("id", id), Pair("userId", userId))
        }
    }

    /**
     * Deletes the key of any user (admin). The caller checks the access.
     */
    fun delete(id: Long?): Int {
        id ?: return 0
        return persistenceService.runInTransaction { context ->
            context.executeNamedUpdate(ApiKeyDO.DELETE_BY_ID, Pair("id", id))
        }
    }

    /**
     * Housekeeping (nightly job): keys expired more than [PURGE_AFTER_DAYS] days ago. Until then an expired key is
     * still listed (as expired), so its owner sees why a script stopped working. The expiry itself is enforced on
     * every request ([ApiKeyService.authenticate]).
     */
    fun purgeExpired(): Int {
        val counter = persistenceService.runInTransaction { context ->
            context.executeNamedUpdate(
                ApiKeyDO.DELETE_EXPIRED,
                Pair("expiredBefore", LocalDate.now().minusDays(PURGE_AFTER_DAYS)),
            )
        }
        if (counter > 0) {
            log.info { "$counter api key(s) expired more than $PURGE_AFTER_DAYS days ago purged." }
        }
        return counter
    }

    companion object {
        private val REFRESH_THRESHOLD_MILLIS = TimeUnit.MINUTE.millis

        const val PURGE_AFTER_DAYS = 90L

        /**
         * Lowercase hex SHA-256, see [ApiKeyDO.keyHash].
         */
        fun hash(key: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }
        }
    }
}
