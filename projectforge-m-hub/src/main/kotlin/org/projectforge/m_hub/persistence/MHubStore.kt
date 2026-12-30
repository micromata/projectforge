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

import io.github.oshai.kotlinlogging.KotlinLogging
import jakarta.persistence.PersistenceException
import org.projectforge.framework.persistence.jpa.PfPersistenceService
import org.projectforge.m_hub.contract.TenantStatus
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.stereotype.Service
import java.time.Duration
import java.time.Instant
import java.util.Date

private val log = KotlinLogging.logger {}

/**
 * The state of the Hub kept by ProjectForge: the binding of its tenant, the mirrored groups, the token ids seen, the
 * logouts. No user reaches it: only the services of this module (provisioning, launch, events) use it, after they
 * checked the token of the Hub.
 */
@Service
class MHubStore {
    @Autowired
    private lateinit var persistenceService: PfPersistenceService

    // Tenants

    fun findTenant(issuer: String, externalId: String): MHubTenantDO? = persistenceService.selectSingleResult(
        "from MHubTenantDO t where t.issuer = :issuer and t.externalId = :externalId",
        MHubTenantDO::class.java,
        Pair("issuer", issuer),
        Pair("externalId", externalId),
    )

    /** Every binding, the purged ones included (one deployment serves one tenant). */
    fun allTenants(): List<MHubTenantDO> =
        persistenceService.executeQuery("from MHubTenantDO t order by t.id", MHubTenantDO::class.java)

    /** The state of the binding (issuer, externalId), null if not provisioned: the [org.projectforge.m_hub.contract.TenantBindings]. */
    fun tenantStatus(issuer: String, externalId: String): TenantStatus? = findTenant(issuer, externalId)?.status

    /** The tenant served (not purged), null if none. */
    fun currentTenant(): MHubTenantDO? = allTenants().firstOrNull { it.status != TenantStatus.PURGED }

    fun insertTenant(tenant: MHubTenantDO): MHubTenantDO = persistenceService.runInTransaction { context ->
        val now = Date()
        tenant.created = now
        tenant.lastUpdate = now
        context.em.persist(tenant)
        tenant
    }

    fun updateTenant(id: Long, change: (MHubTenantDO) -> Unit): MHubTenantDO =
        persistenceService.runInTransaction { context ->
            val tenant = context.em.find(MHubTenantDO::class.java, id)
                ?: throw IllegalStateException("tenant #$id not found")
            change(tenant)
            tenant.lastUpdate = Date()
            tenant
        }

    // Groups

    fun findGroupByExternalId(externalId: String): MHubGroupDO? = persistenceService.selectSingleResult(
        "from MHubGroupDO g where g.externalId = :externalId",
        MHubGroupDO::class.java,
        Pair("externalId", externalId),
    )

    fun findGroupByGroupId(groupId: Long): MHubGroupDO? = persistenceService.selectSingleResult(
        "from MHubGroupDO g where g.groupId = :groupId",
        MHubGroupDO::class.java,
        Pair("groupId", groupId),
    )

    /** The ids of all groups of ProjectForge mirrored from the Hub. */
    fun mirroredGroupIds(): Set<Long> =
        persistenceService.executeQuery("from MHubGroupDO g", MHubGroupDO::class.java).mapNotNull { it.groupId }.toSet()

    fun insertGroup(externalId: String, groupId: Long) {
        persistenceService.runInTransaction { context ->
            context.em.persist(MHubGroupDO().also {
                it.externalId = externalId
                it.groupId = groupId
            })
        }
    }

    fun deleteGroup(externalId: String) {
        persistenceService.runInTransaction { context ->
            context.executeUpdate(
                "delete from MHubGroupDO g where g.externalId = :externalId",
                Pair("externalId", externalId),
            )
        }
    }

    // Token ids

    /**
     * Records the token id [jti] of [issuer], kept until [expires]: true the first time, false if it was seen before
     * (a replay). Expired ids are dropped on the way.
     */
    fun useTokenId(issuer: String, jti: String, expires: Instant): Boolean {
        persistenceService.runInNewTransaction { context ->
            context.executeUpdate("delete from MHubJtiDO j where j.expires < :now", Pair("now", Date()))
        }
        val seen = persistenceService.selectSingleResult(
            "from MHubJtiDO j where j.issuer = :issuer and j.jti = :jti",
            MHubJtiDO::class.java,
            Pair("issuer", issuer),
            Pair("jti", jti),
        )
        if (seen != null) return false
        return try {
            persistenceService.runInNewTransaction { context ->
                context.em.persist(MHubJtiDO().also {
                    it.issuer = issuer
                    it.jti = jti
                    it.expires = Date.from(expires)
                })
            }
            true
        } catch (ex: PersistenceException) {
            // The unique constraint: another request took the same id at the same time.
            log.info { "Token id of $issuer used twice at the same time: refused." }
            false
        }
    }

    /** Forgets the token id [jti] of [issuer]: an event not processed fully is processed again (contract 8.1). */
    fun forgetTokenId(issuer: String, jti: String) {
        persistenceService.runInNewTransaction { context ->
            context.executeUpdate(
                "delete from MHubJtiDO j where j.issuer = :issuer and j.jti = :jti",
                Pair("issuer", issuer),
                Pair("jti", jti),
            )
        }
    }

    // Logouts

    /** Records the logout of the session [sid] of the Hub, or of every session of the user [userExternalId]. */
    fun insertLogout(sid: String?, userExternalId: String?, at: Instant = Instant.now()) {
        require(sid.isNullOrEmpty() != userExternalId.isNullOrEmpty()) { "a sid or a user, exactly one" }
        persistenceService.runInTransaction { context ->
            context.executeUpdate(
                "delete from MHubLogoutDO l where l.loggedOutAt < :before",
                Pair("before", Date.from(Instant.now().minus(LOGOUT_KEPT))),
            )
            context.em.persist(MHubLogoutDO().also {
                it.sid = sid?.ifEmpty { null }
                it.userExternalId = userExternalId?.ifEmpty { null }
                it.loggedOutAt = Date.from(at)
            })
        }
    }

    /**
     * Whether the session [sid] of the Hub, or every session of the user [userExternalId], was logged out after
     * [after] (null: ever, within the time kept).
     */
    fun isLoggedOut(sid: String?, userExternalId: String?, after: Instant?): Boolean {
        val since = Date.from(after ?: Instant.EPOCH)
        if (!sid.isNullOrEmpty() && persistenceService.executeQuery(
                "from MHubLogoutDO l where l.sid = :sid and l.loggedOutAt >= :since",
                MHubLogoutDO::class.java, Pair("sid", sid), Pair("since", since), maxResults = 1,
            ).isNotEmpty()
        ) return true
        return !userExternalId.isNullOrEmpty() && persistenceService.executeQuery(
            "from MHubLogoutDO l where l.userExternalId = :user and l.loggedOutAt >= :since",
            MHubLogoutDO::class.java, Pair("user", userExternalId), Pair("since", since), maxResults = 1,
        ).isNotEmpty()
    }

    // The setup by the connector

    /** The setup of the instance by its connector, started (finished or not); null: none (or never by the connector). */
    fun setupRecord(): MHubSetupDO? = persistenceService.executeQuery(
        "from MHubSetupDO s where s.id = :id", MHubSetupDO::class.java, Pair("id", MHubSetupDO.ID), maxResults = 1,
    ).firstOrNull()

    /**
     * Records the setup of [target] started; false if one is recorded already (of another process too: the key of
     * the one row).
     */
    fun insertSetupStarted(target: String, at: Instant = Instant.now()): Boolean = try {
        persistenceService.runInTransaction { context ->
            if (context.em.find(MHubSetupDO::class.java, MHubSetupDO.ID) != null) return@runInTransaction false
            context.em.persist(MHubSetupDO().also {
                it.id = MHubSetupDO.ID
                it.target = target
                it.started = Date.from(at)
            })
            context.em.flush()
            true
        }
    } catch (ex: jakarta.persistence.PersistenceException) {
        // The key taken by a process at the same moment: false; any other error of the database thrown (503).
        if (generateSequence(ex as Throwable) { it.cause }.any { it is org.hibernate.exception.ConstraintViolationException }) false
        else throw ex
    }

    /** Records the setup started finished. */
    fun finishSetup(at: Instant = Instant.now()) {
        persistenceService.runInTransaction { context ->
            context.executeUpdate(
                "update MHubSetupDO s set s.finished = :at where s.id = :id",
                Pair("at", Date.from(at)), Pair("id", MHubSetupDO.ID),
            )
        }
    }

    // The outbox of the mails

    /** Writes the mail of [rows] (one per recipient), in a transaction of its own; rows older than [OUTBOX_KEPT] dropped. */
    fun insertOutbox(rows: List<MHubOutboxDO>, now: Instant = Instant.now()) {
        persistenceService.runInNewTransaction { context ->
            context.executeUpdate(
                "delete from MHubOutboxDO o where o.created < :before",
                Pair("before", Date.from(now.minus(OUTBOX_KEPT))),
            )
            rows.forEach {
                it.created = Date.from(now)
                context.em.persist(it)
            }
        }
    }

    /** The oldest [limit] rows of the outbox not taken over (by key), those older than [OUTBOX_KEPT] not. */
    fun outboxPending(limit: Int, now: Instant = Instant.now()): List<MHubOutboxDO> = persistenceService.executeQuery(
        "from MHubOutboxDO o where o.taken is null and o.created >= :after order by o.id",
        MHubOutboxDO::class.java, Pair("after", Date.from(now.minus(OUTBOX_KEPT))), maxResults = limit,
    )

    /** The rows [ids] of the outbox (taken over or not), those older than [OUTBOX_KEPT] not. */
    fun outboxRows(ids: Collection<Long>, now: Instant = Instant.now()): List<MHubOutboxDO> {
        if (ids.isEmpty()) return emptyList()
        return persistenceService.executeQuery(
            "from MHubOutboxDO o where o.id in (:ids) and o.created >= :after order by o.id",
            MHubOutboxDO::class.java, Pair("ids", ids), Pair("after", Date.from(now.minus(OUTBOX_KEPT))),
        )
    }

    /**
     * Marks the rows of the outbox taken over, each by its key and the time it was written ([rows]: a key given again
     * after a restore names another row then, which stays pending); those marked before keep their time. The number
     * marked.
     */
    fun takeOutbox(rows: Map<Long, Date>, now: Instant = Instant.now()): Int {
        if (rows.isEmpty()) return 0
        return persistenceService.runInTransaction { context ->
            rows.entries.sumOf { (id, created) ->
                context.executeUpdate(
                    "update MHubOutboxDO o set o.taken = :now where o.id = :id and o.created = :created and o.taken is null",
                    Pair("now", Date.from(now)), Pair("id", id), Pair("created", created),
                )
            }
        }
    }

    companion object {
        /**
         * A logout is kept a day: longer than the session of the Hub it ends lasts (10 h at most). A session of
         * ProjectForge launched before lasts no longer either: in the Hub mode there is no stay-logged-in.
         */
        val LOGOUT_KEPT: Duration = Duration.ofDays(1)

        /** A mail not taken over is kept so long (as the platform keeps an entry, contract 9). */
        val OUTBOX_KEPT: Duration = Duration.ofDays(30)
    }
}
