/////////////////////////////////////////////////////////////////////////////
//
// Project ProjectForge Community Edition
//         www.projectforge.org
//
// Copyright (C) 2001-2027 Micromata GmbH, Germany (www.micromata.com)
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

package org.projectforge.framework.persistence.jpa

import jakarta.annotation.PostConstruct
import jakarta.persistence.EntityManagerFactory
import jakarta.persistence.LockModeType
import io.github.oshai.kotlinlogging.KotlinLogging
import org.projectforge.common.logging.error
import org.hibernate.Session
import org.hibernate.jpa.SpecHints
import org.projectforge.common.DatabaseDialect
import org.projectforge.common.i18n.UserException
import org.projectforge.framework.persistence.api.HibernateUtils
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Service
import java.sql.Connection

private val log = KotlinLogging.logger {}

/**
 * Service for handling persistence contexts (EntityManagers).
 * It provides methods for running code in transactional or readonly context.
 * It also provides methods for executing queries and selecting entities.
 */
@Service
open class PfPersistenceService {
    // private val openedTransactions = mutableSetOf<EntityTransaction>()

    @Autowired
    private lateinit var entityManagerFactory: EntityManagerFactory

    @Value("\${projectforge.maintenance.db.lockTimeoutSeconds:${MaintenanceDbTimeouts.DEFAULT_LOCK_TIMEOUT_SECONDS}}")
    private var maintenanceLockTimeoutSeconds: Int = MaintenanceDbTimeouts.DEFAULT_LOCK_TIMEOUT_SECONDS

    @Value("\${projectforge.maintenance.db.statementTimeoutSeconds:0}")
    private var maintenanceStatementTimeoutSeconds: Int = 0

    @PostConstruct
    private fun postConstruct() {
        instance = this
        HibernateUtils.internalInit(entityManagerFactory)
        MaintenanceDbTimeouts.lockTimeoutSeconds = maintenanceLockTimeoutSeconds
        MaintenanceDbTimeouts.statementTimeoutSeconds = maintenanceStatementTimeoutSeconds
    }

    /**
     * @return true if the current thread runs inside an active write transaction (a transactional
     * [PfPersistenceContext] is set in the ThreadLocal), i.e. it holds a DB connection that may hold row/table
     * locks. Readonly contexts do not count - they never open a transaction (see [runReadOnly]).
     *
     * A caller that opens a *second* DB connection (e.g. a cache refresh via JDBC) while such a transaction is
     * open risks a single-thread self-deadlock: the second connection blocks on a lock the open transaction
     * holds, and that transaction cannot commit because the same thread is blocked waiting for the second
     * connection.
     *
     * Two things build on this:
     * - [org.projectforge.framework.cache.AbstractCache.runReadOnlyForCacheMaintenance] - the central helper for
     *   cache read work that reuses the transaction's own connection instead of an isolated one when active.
     * - [org.projectforge.business.fibu.AbstractRechnungCache.ensureRechnungInfo] - a special case whose second
     *   connection is a [org.springframework.jdbc.core.JdbcTemplate] (RechnungJdbcService), which cannot be routed
     *   onto the transaction's connection, so it skips triggering the refresh while a transaction is active instead.
     */
    fun isTransactionActive(): Boolean = PfPersistenceContextThreadLocal.getTransactional() != null

    /**
     * Runs [action] when the active transaction of this thread ends (committed or rolled back), after the
     * synchronizations registered before it (Hibernate Search's index write among them).
     *
     * @return false if no transaction is active: nothing is registered, the caller decides.
     */
    fun runAfterTransactionCompletion(action: () -> Unit): Boolean = runAfterTransactionCompletion0 { action() }

    /**
     * Runs [action] after the active transaction of this thread is committed, never after a rollback (see
     * [runAfterTransactionCompletion]).
     *
     * @return false if no transaction is active: nothing is registered, the caller decides.
     */
    fun runAfterTransactionCommit(action: () -> Unit): Boolean = runAfterTransactionCompletion0 { status ->
        if (status == jakarta.transaction.Status.STATUS_COMMITTED) action()
    }

    private fun runAfterTransactionCompletion0(action: (status: Int) -> Unit): Boolean {
        val transaction = PfPersistenceContextThreadLocal.getTransactional()?.em?.unwrap(Session::class.java)
            ?.transaction?.takeIf { it.isActive } ?: return false
        transaction.registerSynchronization(object : jakarta.transaction.Synchronization {
            override fun beforeCompletion() {}
            override fun afterCompletion(status: Int) = action(status)
        })
        return true
    }

    /**
     * Re-uses the current EntityManager (context) for the block or a new one, if no EntityManager (context) is set in ThreadLocal before.
     * If a transaction is already running inside the current thread (threadlocal is used), the block will be executed in the same transaction.
     * @see internalRunInNewTransaction
     */
    fun <T> runInTransaction(
        run: (context: PfPersistenceContext) -> T
    ): T {
        val context = PfPersistenceContextThreadLocal.getTransactional() // Transactional context.
        return if (context == null) {
            internalRunInNewTransaction(false, run = run)
        } else {
            context.run(run)
        }
    }

    /**
     * Creates a new PfPersistenceContext (EntityManager), also if any EntityManager is available in ThreadLocal.
     * After finishing the block, the transactional context will be closed as well as removed from ThreadLocal.
     * Any previous transactional context in ThreadLocal will be restored after finishing the block.
     */
    @JvmOverloads
    fun <T> runInNewTransaction(
        recordCallStats: Boolean = false,
        recorcCallStatsExtended: Boolean = false,
        run: (context: PfPersistenceContext) -> T
    ): T {
        return internalRunInNewTransaction(
            recordCallStats = recordCallStats,
            recordCallStatsExtended = recorcCallStatsExtended,
            run = run,
        )
    }

    /**
     * Uses the current EntityManager for the block or a new one, if no EntityManager is set in ThreadLocal before.
     * If no EntityManager is set in ThreadLocal before, a new EntityManager will be created and set in ThreadLocal.
     * @see internalRunReadOnly
     */
    fun <T> runReadOnly(
        block: (context: PfPersistenceContext) -> T
    ): T {
        val context = PfPersistenceContextThreadLocal.getTransactionalOrReadonly() // Readonly or transactional context.
        if (context != null) {
            return context.run(block)
        }
        return internalRunReadOnly(recordCallStats = false, recordCallStatsExtended = false, block)
    }

    /**
     * Creates a new PfPersistenceContext (EntityManager), also if any EntityManager is available in ThreadLocal.
     * After finishing the block, the EntityManager will be closed as well as removed from ThreadLocal.
     * Any previous EntityManager in ThreadLocal will be restored after finishing the block.
     */
    @JvmOverloads
    fun <T> runIsolatedReadOnly(
        recordCallStats: Boolean = false,
        recordCallStatsExtended: Boolean = false,
        block: (context: PfPersistenceContext) -> T
    ): T {
        return internalRunReadOnly(
            recordCallStats = recordCallStats,
            recordCallStatsExtended = recordCallStatsExtended, block
        )
    }

    /**
     * Creates a new PfPersistenceContext (EntityManager), also if any EntityManager is available in ThreadLocal.
     * Any previous transactional context in ThreadLocal will be restored after finishing the block.
     */
    private fun <T> internalRunInNewTransaction(
        recordCallStats: Boolean,
        recordCallStatsExtended: Boolean = false,
        run: (context: PfPersistenceContext) -> T
    ): T {
        val saved = PfPersistenceContextThreadLocal.getTransactional()
        try {
            PfPersistenceContext(
                entityManagerFactory,
                type = PfPersistenceContext.ContextType.TRANSACTION,
            ).use { context ->
                if (recordCallStats || recordCallStatsExtended) {
                    context.recordCallsStats(recordCallStatsExtended)
                }
                PfPersistenceContextThreadLocal.setTransactional(context)
                PfPersistenceContextThreadLocal.getStatsState().transactionCreated()
                log.debug { "Begin transactional context=${context.contextId} in ThreadLocal... (saved context=${saved?.contextId})" }
                val em = context.em
                em.transaction.begin()
                applyMaintenanceTimeouts(context)
                // openedTransactions.add(em.transaction)
                //log.info { "Begin transaction ${em.transaction}... (${openedTransactions.size} open transactions)" }
                try {
                    val ret = run(context)
                    em.transaction.commit()
                    //openedTransactions.remove(em.transaction)
                    //log.info { "Commit transaction ${em.transaction}..." }
                    return ret
                } catch (ex: Throwable) {
                    // Catch Throwable, not only Exception: an Error escaping here (e.g. a JUnit
                    // AssertionFailedError from a test running inside a transaction) would otherwise leave the
                    // transaction uncommitted. The abandoned connection keeps its locks, and the next
                    // "CHECKPOINT DEFRAG" (see AbstractTestBase.recreateDataBase) blocks on them forever.
                    em.transaction.rollback()
                    //openedTransactions.remove(em.transaction)
                    //log.info { "Rollback transaction ${em.transaction}..." }
                    if (ex is UserException) {
                        // Validation error of the user, logged (without stack trace) and shown by the caller.
                        log.debug { "Rollback due to user exception: ${ex.message}" }
                    } else {
                        log.error(PersistenceLogEvents.TRANSACTION_ROLLBACK, ex) { ex.message }
                    }
                    throw ex
                }
            }
        } finally {
            val removed = PfPersistenceContextThreadLocal.removeTransactional()
            log.debug { "Remove transactional context=${removed?.contextId} from ThreadLocal... (restored context=${saved?.contextId})" }
            saved?.let { PfPersistenceContextThreadLocal.setTransactional(it) } // Restore previous context, if any.
            PfPersistenceContextThreadLocal.getStatsState().transactionClosed()
        }
    }

    /**
     * Creates a new PfPersistenceContext (EntityManager), also if any EntityManager is available in ThreadLocal.
     * Any previous readonly context in ThreadLocal will be restored after finishing the block.
     */
    private fun <T> internalRunReadOnly(
        recordCallStats: Boolean,
        recordCallStatsExtended: Boolean = false,
        block: (context: PfPersistenceContext) -> T
    ): T {
        val saved = PfPersistenceContextThreadLocal.getReadonly()
        try {
            PfPersistenceContext(
                entityManagerFactory,
                type = PfPersistenceContext.ContextType.READONLY
            ).use { context ->
                if (recordCallStats || recordCallStatsExtended) {
                    context.recordCallsStats(recordCallStatsExtended)
                }
                PfPersistenceContextThreadLocal.setReadonly(context)
                PfPersistenceContextThreadLocal.getStatsState().readonlyCreated()
                log.debug { "New readonly context=${context.contextId} in ThreadLocal... (saved context=${saved?.contextId})" }
                val em = context.em
                // log.info { "Running read only" }
                em.unwrap(Session::class.java).isDefaultReadOnly = true
                // No transaction in readonly mode.
                applyMaintenanceTimeouts(context)
                return block(context)
            }
        } finally {
            val removed = PfPersistenceContextThreadLocal.removeReadonly()
            log.debug { "Remove readonly context=${removed?.contextId} from ThreadLocal... (restored context=${saved?.contextId})" }
            saved?.let { PfPersistenceContextThreadLocal.setReadonly(it) } // Restore previous context, if any.
            PfPersistenceContextThreadLocal.getStatsState().readonlyClosed()
        }
    }

    /**
     * Sets the [MaintenanceDbTimeouts] for a new context, if called inside [MaintenanceDbTimeouts.run] (cache refresh,
     * scheduler run):
     * - PostgreSQL: transaction-local on the connection (`set_config(..., true)`). The pool has auto-commit off and
     *   Hibernate holds the connection until the context is closed (handling mode DELAYED_ACQUISITION_AND_HOLD), so a
     *   readonly context runs in one implicit transaction, too, rolled back on return to the pool. The pooled
     *   connection therefore never keeps the timeouts.
     * - HSQLDB has no lock timeout, but its JDBC query timeout covers the wait for locks, too. It is set as JPA query
     *   timeout of the context's session, which Hibernate applies to every query created by it (not to `find` or lazy
     *   loading).
     */
    private fun applyMaintenanceTimeouts(context: PfPersistenceContext) {
        if (!MaintenanceDbTimeouts.isActive) {
            return
        }
        if (HibernateUtils.databaseDialect == DatabaseDialect.HSQL) {
            MaintenanceDbTimeouts.queryTimeoutMillis()?.let { context.em.setProperty(SpecHints.HINT_SPEC_QUERY_TIMEOUT, it) }
            return
        }
        val settings = MaintenanceDbTimeouts.settings()
        if (settings.isEmpty()) {
            return
        }
        try {
            // One statement for all settings: a single round trip per context.
            val sql = "select " + settings.joinToString(", ") { "set_config(?, ?, true)" }
            context.em.unwrap(Session::class.java).doWork { connection: Connection ->
                connection.prepareStatement(sql).use { statement ->
                    settings.forEachIndexed { index, (name, value) ->
                        statement.setString(2 * index + 1, name)
                        statement.setString(2 * index + 2, value)
                    }
                    statement.executeQuery().close()
                }
            }
        } catch (ex: Exception) {
            log.warn { "Couldn't set the database timeouts for maintenance work: ${ex.message}" }
        }
    }


    /**
     * Encapsulated in [runReadOnly].
     * @see PfPersistenceContext.find
     */
    @JvmOverloads
    fun <T> find(
        entityClass: Class<T>, id: Any?, attached: Boolean = false, entityGraphName: String? = null
    ): T? {
        return runReadOnly { context ->
            context.find(entityClass, id, attached, entityGraphName = entityGraphName)
        }
    }

    /**
     * Encapsulated in [runReadOnly].
     * @see PfPersistenceContext.selectAll
     */
    @JvmOverloads
    fun <T> selectAll(
        entityClass: Class<T>,
        attached: Boolean = false,
        lockModeType: LockModeType? = null,
        entityGraphName: String? = null,
    ): List<T> {
        return runReadOnly { context ->
            context.selectAll(
                entityClass,
                attached = attached,
                lockModeType = lockModeType,
                entityGraphName = entityGraphName,
            )
        }
    }

    /**
     * Encapsulated in [runReadOnly].
     * @see PfPersistenceContext.selectSingleResult
     */
    @JvmOverloads
    fun <T> selectSingleResult(
        sql: String,
        resultClass: Class<T>,
        vararg keyValues: Pair<String, Any?>,
        nullAllowed: Boolean = true,
        errorMessage: String? = null,
        attached: Boolean = false,
        namedQuery: Boolean = false,
        entityGraphName: String? = null,
    ): T? {
        return runReadOnly { context ->
            context.selectSingleResult(
                sql = sql,
                resultClass = resultClass,
                keyValues = keyValues,
                nullAllowed = nullAllowed,
                errorMessage = errorMessage,
                attached = attached,
                namedQuery = namedQuery,
                entityGraphName = entityGraphName,
            )
        }
    }

    /**
     * Convenience call for [selectSingleResult] with namedQuery = true. Encapsulated in [runReadOnly].
     */
    @JvmOverloads
    fun <T> selectNamedSingleResult(
        namedQuery: String,
        resultClass: Class<T>,
        vararg keyValues: Pair<String, Any?>,
        nullAllowed: Boolean = true,
        errorMessage: String? = null,
        attached: Boolean = false,
        entityGraphName: String? = null,
    ): T? {
        return selectSingleResult(
            sql = namedQuery,
            resultClass = resultClass,
            keyValues = keyValues,
            nullAllowed = nullAllowed,
            errorMessage = errorMessage,
            attached = attached,
            namedQuery = true,
            entityGraphName = entityGraphName,
        )
    }

    /**
     * Encapsulated in [runReadOnly].
     * @see PfPersistenceContext.executeQuery
     * @param attached If true, the result will not be detached if of type entity (default is false, meaning detached).
     */
    @JvmOverloads
    fun <T> executeQuery(
        sql: String,
        resultClass: Class<T>,
        vararg keyValues: Pair<String, Any?>,
        attached: Boolean = false,
        namedQuery: Boolean = false,
        maxResults: Int? = null,
        lockModeType: LockModeType? = null,
        entityGraphName: String? = null,
    ): List<T> {
        return runReadOnly { context ->
            context.executeQuery(
                sql = sql,
                resultClass = resultClass,
                keyValues = keyValues,
                attached = attached,
                namedQuery = namedQuery,
                maxResults = maxResults,
                lockModeType = lockModeType,
                entityGraphName = entityGraphName,
            )
        }
    }

    /**
     * Runs [executeQuery] in batches over a large collection bind parameter and concatenates the row results,
     * so an `IN` clause can't exceed the database's per-statement bind-parameter limit (PostgreSQL: 65535).
     * Each id list of a server-side paged result can be up to the list row cap (100k), which a single `IN`
     * would blow past.
     *
     * Only correct for row-returning selects whose full result is the **union** of the per-batch results.
     * Do NOT use for aggregates (`COUNT`, `SUM`, `GROUP BY`) or `ORDER BY` + [maxResults]: those results
     * don't concatenate. Compute such aggregates in the application over the batched rows instead.
     *
     * @param batchParam Name of the collection parameter to chunk; it must appear in an `IN :param` clause of [sql].
     * @param batchValues The values for [batchParam]; chunked into slices of at most [batchSize].
     * @param keyValues Any further (non-batched) bind parameters, passed unchanged to every batch.
     */
    @JvmOverloads
    fun <T> executeQueryBatched(
        sql: String,
        resultClass: Class<T>,
        batchParam: String,
        batchValues: Collection<*>,
        vararg keyValues: Pair<String, Any?>,
        attached: Boolean = false,
        namedQuery: Boolean = false,
        entityGraphName: String? = null,
        batchSize: Int = IN_CLAUSE_MAX_BATCH_SIZE,
    ): List<T> {
        if (batchValues.isEmpty()) {
            return emptyList()
        }
        return batchValues.chunked(batchSize).flatMap { batch ->
            val params = arrayOf(Pair(batchParam, batch as Any?), *keyValues)
            executeQuery(
                sql = sql,
                resultClass = resultClass,
                keyValues = params,
                attached = attached,
                namedQuery = namedQuery,
                entityGraphName = entityGraphName,
            )
        }
    }

    /**
     * Convenience call for [executeQuery] with namedQuery = true. Encapsulated in [runReadOnly].
     * @see executeQuery
     */
    @JvmOverloads
    fun <T> executeNamedQuery(
        namedQuery: String,
        resultClass: Class<T>,
        vararg keyValues: Pair<String, Any?>,
        attached: Boolean = false,
        maxResults: Int? = null,
        lockModeType: LockModeType? = null,
        entityGraphName: String? = null,
    ): List<T> {
        return executeQuery(
            sql = namedQuery,
            resultClass = resultClass,
            keyValues = keyValues,
            attached = attached,
            namedQuery = true,
            maxResults = maxResults,
            lockModeType = lockModeType,
            entityGraphName = entityGraphName,
        )
    }

    /**
     * Encapsulated in [runReadOnly].
     * @see PfPersistenceContext.getReference
     */
    fun <T> getReference(
        entityClass: Class<T>, id: Any
    ): T {
        return runReadOnly { context ->
            context.getReference(entityClass, id)
        }
    }

    /**
     * Gets the next number for a new entity. The next number is the maximum number of the attribute + 1.
     * @param table The name of the table (e. g. RechnungDO).
     * @param attribute The name of the attribute (e. g. rechnungsnummer).
     * @param startNumber The number to start with if no entry is found.
     */
    fun getNextNumber(table: String, attribute: String, startNumber: Int = 0): Int {
        val maxNumber = selectSingleResult(
            "select max(t.$attribute) from $table t",
            Int::class.java,
        ) ?: run {
            log.info { "First entry of $table" }
            startNumber
        }
        return maxNumber + 1
    }

    /**
     * For testing purposes only.
     * @return The statistics state (a copy for later comparison).
     * @see PersistenceConnectionStats
     */
    fun getCopyOfCurrentStateForTesting(): PersistenceConnectionStats {
        return PfPersistenceContextThreadLocal.getStatsState().getCopyOfCurrentState()
    }

    /**
     * For testing purposes only.
     */
    fun getActivitiesForTesting(oldState: PersistenceConnectionStats): PersistenceConnectionStats {
        return PfPersistenceContextThreadLocal.getStatsState().getActivities(oldState)
    }

    companion object {
        @JvmStatic
        lateinit var instance: PfPersistenceService
            private set

        /**
         * Default batch size for [executeQueryBatched]: kept well below PostgreSQL's hard limit of 65535 bind
         * parameters per prepared statement, so a chunked `IN` clause never overflows even at the 100k list row cap.
         */
        const val IN_CLAUSE_MAX_BATCH_SIZE = 50000
    }
}
