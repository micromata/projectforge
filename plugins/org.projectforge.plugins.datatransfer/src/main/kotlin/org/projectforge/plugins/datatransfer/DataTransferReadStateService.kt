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

import io.github.oshai.kotlinlogging.KotlinLogging
import org.projectforge.business.user.UserGroupCache
import org.projectforge.common.StringHelper
import org.projectforge.framework.persistence.jpa.PfPersistenceContext
import org.projectforge.framework.persistence.jpa.PfPersistenceService
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.stereotype.Service
import java.util.Date
import java.util.concurrent.ConcurrentHashMap

private val log = KotlinLogging.logger {}

/**
 * The read state of the observers of data transfer areas ([DataTransferReadStateDO]): an upload of somebody else marks
 * the area as unread for every other observer, opening the area marks it as read. Counted for the menu badges of the
 * data transfer areas and of the personal box. Only observers count: who doesn't observe an area isn't told about its
 * uploads either (neither by mail).
 */
@Service
open class DataTransferReadStateService {
    /** Set by [DataTransferAreaDao] (which uses this service itself). */
    internal lateinit var dataTransferAreaDao: DataTransferAreaDao

    @Autowired
    private lateinit var persistenceService: PfPersistenceService

    @Autowired
    private lateinit var userGroupCache: UserGroupCache

    /** The unread areas of a user, split into the personal box and all others. */
    class Unread(val areaIds: Set<Long>, val personalBox: Boolean) {
        /** The unread areas without the personal box. */
        val areas: Int
            get() = areaIds.size - (if (personalBox) 1 else 0)
    }

    private class Counted(val at: Long, val unread: Unread)

    private val cache = ConcurrentHashMap<Long, Counted>()

    /** When the user opened the area last (the files uploaded since are new), null if not known. Observers only. */
    open fun getLastSeen(areaId: Long, userId: Long): Date? {
        return persistenceService.runReadOnly { context -> find(context, areaId, userId)?.lastSeen }
    }

    /**
     * The user opened the area: everything in it is read. Only for observers (nobody else has a read state).
     */
    open fun markRead(area: DataTransferAreaDO, userId: Long) {
        val areaId = area.id ?: return
        if (!isObserver(area, userId)) {
            return
        }
        update(areaId, userId) { state ->
            state.lastSeen = Date()
            state.unread = false
        }
    }

    /**
     * A file was uploaded to the area: unread for all observers except the uploader (null for an external upload).
     * The uploader has seen everything until now, unless there are unread uploads of others.
     * @param uploadedAt When the file was uploaded: an observer without read state sees it as new.
     */
    open fun onUpload(area: DataTransferAreaDO, byUserId: Long?, uploadedAt: Date?) {
        val areaId = area.id ?: return
        val observerIds = StringHelper.splitToLongs(area.observerIds, ",")?.toSet() ?: return
        observerIds.forEach { observerId ->
            update(areaId, observerId) { state ->
                if (observerId == byUserId) {
                    if (!state.unread) {
                        state.lastSeen = Date()
                    }
                } else {
                    if (state.id == null) {
                        // A second earlier: the file itself counts as new.
                        state.lastSeen = Date((uploadedAt ?: Date()).time - 1000)
                    }
                    state.unread = true
                }
            }
        }
    }

    /**
     * The users became observers of the area (again): no read state from a former observation, earlier uploads aren't
     * unread for them (the next upload creates a new one).
     */
    open fun resetFor(areaId: Long, userIds: Collection<Long>) {
        if (userIds.isEmpty()) {
            return
        }
        persistenceService.runInTransaction { context ->
            context.executeUpdate(
                "delete from DataTransferReadStateDO s where s.areaId = :areaId and s.userId in :userIds",
                Pair("areaId", areaId),
                Pair("userIds", userIds),
            )
        }
        userIds.forEach { invalidate(it) }
    }

    /** The read states of a deleted area. */
    open fun deleteByArea(areaId: Long) {
        persistenceService.runInTransaction { context ->
            context.executeUpdate(
                "delete from DataTransferReadStateDO s where s.areaId = :areaId",
                Pair("areaId", areaId),
            )
        }
        cache.clear()
    }

    /**
     * The areas with uploads the user didn't see yet: the user still observes them and has access (an observer
     * removed from the access lists isn't counted). Kept for [MAX_AGE_MILLIS], every page view asks (menu). An empty
     * result if counting fails: a menu must not break because of a badge.
     */
    open fun getUnread(userId: Long): Unread {
        val now = System.currentTimeMillis()
        cache[userId]?.takeIf { now - it.at < MAX_AGE_MILLIS }?.let { return it.unread }
        return try {
            val user = userGroupCache.getUser(userId)
            // One query for all unread areas (not one per area): asked on every menu build.
            val areas = if (user == null) emptyList() else persistenceService.executeQuery(
                "from DataTransferAreaDO a where a.deleted = false and a.id in " +
                        "(select s.areaId from DataTransferReadStateDO s where s.userId = :userId and s.unread = true)",
                DataTransferAreaDO::class.java,
                Pair("userId", userId),
            )
            var personalBox = false
            val unread = areas.filter { area ->
                if (!isObserver(area, userId)) {
                    return@filter false
                }
                if (area.isPersonalBox()) {
                    (area.getPersonalBoxUserId() == userId).also { if (it) personalBox = true }
                } else {
                    dataTransferAreaDao.hasInternalAccess(user!!, area)
                }
            }.mapNotNull { it.id }.toSet()
            Unread(unread, personalBox).also { cache[userId] = Counted(now, it) }
        } catch (ex: Exception) {
            log.warn { "Can't count the unread data transfer areas of user #$userId: ${ex.message}" }
            Unread(emptySet(), false)
        }
    }

    /** The next [getUnread] of the user counts anew. */
    open fun invalidate(userId: Long) {
        cache.remove(userId)
    }

    private fun isObserver(area: DataTransferAreaDO, userId: Long): Boolean {
        return StringHelper.splitToLongs(area.observerIds, ",")?.contains(userId) == true
    }

    /**
     * Changes the read state of one user, in a transaction of its own: a failure (another upload creating the same
     * read state at once, unique constraint) touches no other observer, and is tried once more (then the state exists).
     */
    private fun update(areaId: Long, userId: Long, change: (DataTransferReadStateDO) -> Unit) {
        for (attempt in 1..2) {
            try {
                persistenceService.runInNewTransaction { context ->
                    val state = findOrCreate(context, areaId, userId)
                    change(state)
                    if (state.id == null) context.em.persist(state)
                }
                break
            } catch (ex: Exception) {
                if (attempt == 2) {
                    log.error(ex) { "Can't update the read state of user #$userId in data transfer area #$areaId: ${ex.message}" }
                }
            }
        }
        invalidate(userId)
    }

    private fun find(context: PfPersistenceContext, areaId: Long, userId: Long): DataTransferReadStateDO? {
        return context.selectSingleResult(
            "from DataTransferReadStateDO s where s.areaId = :areaId and s.userId = :userId",
            DataTransferReadStateDO::class.java,
            Pair("areaId", areaId),
            Pair("userId", userId),
            attached = true,
        )
    }

    private fun findOrCreate(context: PfPersistenceContext, areaId: Long, userId: Long): DataTransferReadStateDO {
        return find(context, areaId, userId) ?: DataTransferReadStateDO().also {
            it.areaId = areaId
            it.userId = userId
        }
    }

    companion object {
        private const val MAX_AGE_MILLIS = 5_000L
    }
}
