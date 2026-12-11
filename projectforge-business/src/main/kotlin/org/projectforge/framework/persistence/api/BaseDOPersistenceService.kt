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

package org.projectforge.framework.persistence.api

import jakarta.persistence.EntityManager
import io.github.oshai.kotlinlogging.KotlinLogging
import org.hibernate.search.mapper.orm.Search
import org.projectforge.framework.ToStringUtil
import org.projectforge.framework.access.AccessChecker
import org.projectforge.framework.access.AccessException
import org.projectforge.framework.access.OperationType
import org.projectforge.framework.i18n.InternalErrorException
import org.projectforge.framework.persistence.candh.CandHMaster
import org.projectforge.framework.persistence.history.EntityOpType
import org.projectforge.framework.persistence.history.HistoryBaseDaoAdapter
import org.projectforge.framework.persistence.history.HistoryService
import org.projectforge.framework.persistence.jpa.PfPersistenceContext
import org.projectforge.framework.persistence.jpa.PfPersistenceService
import org.projectforge.framework.persistence.search.StubIndexGuard
import org.projectforge.framework.persistence.user.entities.PFUserDO
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.stereotype.Service


private val log = KotlinLogging.logger {}

/**
 * @author Kai Reinhard
 */
@Service
class BaseDOPersistenceService {
    class ResultObject<O : ExtendedBaseDO<Long>>(
        var dbObjBackup: O? = null,
        var wantsReindexAllDependentObjects: Boolean = false,
        var modStatus: EntityCopyStatus? = null
    )

    @Autowired
    private lateinit var accessChecker: AccessChecker

    @Autowired
    private lateinit var historyService: HistoryService

    @Autowired
    private lateinit var persistenceService: PfPersistenceService

    @Autowired
    private lateinit var stubIndexGuard: StubIndexGuard

    /**
     * Inserts the object.
     * @param baseDao The BaseDao of the object. If null, the object must be historizable.
     * @param obj The object to insert.
     * @return The id of the object.
     */
    internal fun <O : ExtendedBaseDO<Long>> insert(baseDao: BaseDao<O>, obj: O, checkAccess: Boolean = true): Long? {
        privateInsert(obj, baseDao, checkAccess = checkAccess)
        return obj.id
    }

    /**
     * Inserts the object.
     * @param obj The object to insert.
     * @param checkAccess If true, the access rights are checked.
     * @param logMessage If true, a log message is written.
     * @return The id of the object.
     */
    fun <O : ExtendedBaseDO<Long>> insert(obj: O, checkAccess: Boolean, logMessage: Boolean = true): Long? {
        privateInsert(obj, checkAccess = checkAccess, logMessage = logMessage)
        return obj.id
    }

    private fun <O : ExtendedBaseDO<Long>> privateInsert(
        obj: O,
        baseDao: BaseDao<O>? = null,
        checkAccess: Boolean,
        logMessage: Boolean = baseDao?.logDatabaseActions ?: true,
    ) {
        if (checkAccess) {
            accessChecker.checkRestrictedOrDemoUser()
            baseDao?.checkLoggedInUserInsertAccess(obj)
        }
        persistenceService.runInTransaction { context ->
            baseDao?.changedRegistry?.onInsert(obj)
            baseDao?.changedRegistry?.onInsertOrModify(obj, OperationType.INSERT)
            val em = context.em
            obj.setCreated()
            obj.setLastUpdate()
            val useClass = baseDao?.doClass ?: obj.javaClass
            context.insert(obj) // Don't use em.persist directly, due to PersistenceCallsStats.
            // Before the merge: references posted as id-only stubs (REST) are indexed without their fields.
            val reindex = stubIndexGuard.hasUnmanagedReferences(em, obj)
            baseDao?.prepareHibernateSearch(obj, OperationType.INSERT)
            context.update(obj) // Don't use em.merge directly, due to PersistenceCallsStats.
            HistoryBaseDaoAdapter.inserted(obj, context)
            if (logMessage) {
                log.info { "${useClass.simpleName} inserted: $obj" }
            }
            try {
                em.flush()
            } catch (ex: Exception) {
                // Exception stack trace:
                // org.postgresql.util.PSQLException: FEHLER: ungültige Byte-Sequenz für Kodierung »UTF8«: 0x00
                log.error(ex) { "${ex.message} while saving object: ${ToStringUtil.toJsonString(obj)}" }
                throw ex
            }
            if (reindex) {
                stubIndexGuard.reindexAfterCompletion(em, obj)
            }
        }
        baseDao?.changedRegistry?.afterInsert(obj)
        baseDao?.changedRegistry?.afterInsertOrModify(obj, operationType = OperationType.INSERT)
    }

    internal fun <O : ExtendedBaseDO<Long>> update(
        baseDao: BaseDao<O>,
        obj: O,
        checkAccess: Boolean,
        dbObj: O? = null,
    ): EntityCopyStatus {
        val res = ResultObject<O>()
        privateUpdate(
            obj = obj,
            res = res,
            baseDao = baseDao,
            checkAccess = checkAccess,
            dbObj = dbObj,
        )
        return res.modStatus!!
    }

    fun <O : ExtendedBaseDO<Long>> update(
        obj: O,
        checkAccess: Boolean = true,
        logMessage: Boolean = true,
    ): EntityCopyStatus {
        val res = ResultObject<O>()
        privateUpdate(obj, res, checkAccess = checkAccess, logMessage = logMessage)
        return res.modStatus!!
    }

    private fun <O : ExtendedBaseDO<Long>> privateUpdate(
        obj: O,
        res: ResultObject<O>,
        baseDao: BaseDao<O>? = null,
        checkAccess: Boolean = true,
        dbObj: O? = null,
        logMessage: Boolean = baseDao?.logDatabaseActions ?: true,
    ) {
        if (obj.id == null) {
            val msg = "Could not update object unless id is not given:$obj"
            log.error { msg }
            throw RuntimeException(msg)
        }
        baseDao?.changedRegistry?.beforeInsertOrModify(obj, OperationType.UPDATE)
        persistenceService.runInTransaction { context ->
            val em = context.em
            val useClass = baseDao?.doClass ?: obj.javaClass
            val useDbObj = dbObj ?: requireDbObj(context, useClass, obj.id, "update")
            if (checkAccess) {
                accessChecker.checkRestrictedOrDemoUser()
                baseDao?.checkLoggedInUserUpdateAccess(obj, useDbObj)
            }
            baseDao?.changedRegistry?.onInsertOrModify(obj, OperationType.UPDATE)
            baseDao?.changedRegistry?.onUpdate(obj, useDbObj)
            if (baseDao?.supportAfterUpdate == true) {
                res.dbObjBackup = baseDao.getBackupObject(useDbObj)
            } else {
                res.dbObjBackup = null
            }
            res.wantsReindexAllDependentObjects = baseDao?.wantsReindexAllDependentObjects(obj, useDbObj) == true
            val candHContext = CandHMaster.copyValues(
                src = obj,
                dest = useDbObj,
                ignoreProperties = IGNORE_ON_EXISTING,
                entityOpType = EntityOpType.Update,
            )
            val modStatus = candHContext.currentCopyStatus
            res.modStatus = modStatus
            if (modStatus != EntityCopyStatus.NONE) {
                useDbObj.setLastUpdate()
                // A reference changed by the update is copied as posted, as an id-only stub from the REST layer.
                val reindex = stubIndexGuard.hasUnmanagedReferences(em, useDbObj)
                baseDao?.prepareHibernateSearch(obj, OperationType.UPDATE)
                val merged = context.update(useDbObj) // Don't use em.merge directly, due to PersistenceCallsStats.
                try {
                    em.flush()
                } catch (ex: Exception) {
                    // Exception stack trace:
                    // org.postgresql.util.PSQLException: FEHLER: ungültige Byte-Sequenz für Kodierung »UTF8«: 0x00
                    log.error(ex) { "${ex.message} while updating object: ${ToStringUtil.toJsonString(obj)}" }
                    throw ex
                }
                candHContext.preparedHistoryEntries(merged, srcObj = obj)
                HistoryBaseDaoAdapter.updated(merged, candHContext.historyEntries, context)
                em.flush()
                if (logMessage) {
                    log.info { "${useClass.simpleName} updated: $merged" }
                }
                if (reindex) {
                    stubIndexGuard.reindexAfterCompletion(em, useDbObj)
                }
                flushSearchSession(em)
            }
            if (baseDao?.supportAfterUpdate == true) {
                baseDao.changedRegistry.afterUpdate(
                    obj,
                    res.dbObjBackup,
                    isModified = res.modStatus != EntityCopyStatus.NONE
                )
            } else {
                baseDao?.changedRegistry?.afterUpdate(useDbObj, null, res.modStatus != EntityCopyStatus.NONE)
            }
            if (res.wantsReindexAllDependentObjects) {
                baseDao?.reindexDependentObjects(useDbObj)
            }
        }
        baseDao?.changedRegistry?.afterInsertOrModify(obj, OperationType.UPDATE)
    }

    /**
     * TODO: Check updating fields und markAsDeleted of already deleted objects.
     * Marks the object as deleted. This is only possible for historizable objects.
     * @param baseDao The BaseDao of the object. If null, the object must be historizable.
     * @param obj The object to mark as deleted.
     * @param checkAccess If true, the access rights are checked.
     * @param logMessage If true, a log message is written.
     * @return The copy status of the object (NONE if no changes were made and the object was already marked as deleted).
     * @throws IllegalArgumentException If the object has no id.
     * @throws AccessException If the access rights are not sufficient.
     * @throws InternalErrorException If the object is not historizable.
     */
    fun <O : ExtendedBaseDO<Long>> markAsDeleted(
        baseDao: BaseDao<O>? = null,
        obj: O,
        checkAccess: Boolean,
        logMessage: Boolean = baseDao?.logDatabaseActions ?: true,
    ): EntityCopyStatus {
        if (obj.id == null) {
            val msg = "Could not mark object as deleted unless id is not given:$obj"
            log.error { msg }
            throw RuntimeException(msg)
        }
        if (!HistoryBaseDaoAdapter.isHistorizable(obj)) {
            log.error {
                "Object is not historizable. Therefore, marking as deleted is not supported. Please use delete instead."
            }
            throw InternalErrorException("exception.internalError")
        }
        baseDao?.changedRegistry?.beforeInsertOrModify(obj, OperationType.DELETE)
        return persistenceService.runInTransaction { context ->
            val em = context.em
            val useClass = baseDao?.doClass ?: obj.javaClass
            val dbObj = requireDbObj(context, useClass, obj.id, "markAsDeleted")
            if (checkAccess) {
                accessChecker.checkRestrictedOrDemoUser()
                // The stored entry has to pass, before the hooks act on the posted one: otherwise anybody could delete
                // a foreign entry by posting it with the own user as owner (or into the own calendar, task, ...).
                baseDao?.checkLoggedInUserDeleteAccess(dbObj, dbObj)
            }
            baseDao?.changedRegistry?.onDelete(obj)
            baseDao?.changedRegistry?.onInsertOrModify(obj, OperationType.DELETE)
            if (checkAccess) {
                // The posted values are taken along, so they have to pass too.
                baseDao?.checkLoggedInUserDeleteAccess(obj, dbObj)
            }
            obj.deleted = true
            val candHContext = CandHMaster.copyValues(
                src = obj,
                dest = dbObj,
                ignoreProperties = IGNORE_ON_EXISTING,
                entityOpType = EntityOpType.MarkAsDeleted
            ) // If user has made additional changes.
            val modStatus = candHContext.currentCopyStatus
            if (modStatus != EntityCopyStatus.NONE) { // May be MINOR if is already marked as deleted before.
                dbObj.setLastUpdate()
                obj.lastUpdate = dbObj.lastUpdate // For callee having same object.
                val merged = context.update(dbObj) // Don't use em.merge directly, due to PersistenceCallsStats.
                em.flush()
                candHContext.preparedHistoryEntries(merged, srcObj = obj)
                HistoryBaseDaoAdapter.updated(dbObj, candHContext.historyEntries, context)
                baseDao?.changedRegistry?.afterDelete(obj)
                baseDao?.changedRegistry?.afterInsertOrModify(obj, OperationType.DELETE)
                if (logMessage) {
                    log.info { "${useClass.simpleName} marked as deleted: $dbObj" }
                }
            }
            modStatus
        }
    }

    /**
     *  TODO: Check updating fields und markAsDeleted of already deleted objects.
     * Undeletes the object. This is only possible for historizable objects.
     * @param baseDao The BaseDao of the object. If null, the object must be historizable.
     * @param obj The object to undelete.
     * @param checkAccess If true, the access rights are checked.
     * @param logMessage If true, a log message is written.
     * @return The copy status of the object (NONE if no changes were made and the object was already undeleted).
     */
    fun <O : ExtendedBaseDO<Long>> undelete(
        baseDao: BaseDao<O>? = null,
        obj: O,
        logMessage: Boolean = baseDao?.logDatabaseActions ?: true,
        checkAccess: Boolean
    ):
            EntityCopyStatus {
        if (obj.id == null) {
            val msg = "Could not undelete object unless id is not given:$obj"
            log.error { msg }
            throw RuntimeException(msg)
        }
        baseDao?.changedRegistry?.beforeInsertOrModify(obj, OperationType.UNDELETE)
        return persistenceService.runInTransaction { context ->
            val em = context.em
            val useClass = baseDao?.doClass ?: obj.javaClass
            val dbObj = requireDbObj(context, useClass, obj.id, "undelete")
            if (checkAccess) {
                accessChecker.checkRestrictedOrDemoUser()
                // The stored entry has to pass, before the hooks act on the posted one: otherwise anybody could take
                // over a foreign deleted entry by posting it with the own user as owner.
                baseDao?.checkLoggedInUserInsertAccess(dbObj)
            }
            baseDao?.changedRegistry?.onUndelete(obj)
            baseDao?.changedRegistry?.onInsertOrModify(obj, OperationType.UNDELETE)
            if (checkAccess) {
                // The posted values are taken along (an entry re-created by undeleting it), so they have to pass too.
                baseDao?.checkLoggedInUserInsertAccess(obj)
            }
            obj.deleted = false
            val candHContext = CandHMaster.copyValues(
                src = obj,
                dest = dbObj,
                ignoreProperties = IGNORE_ON_EXISTING,
                entityOpType = EntityOpType.Undelete
            ) // If user has made additional changes.
            val modStatus = candHContext.currentCopyStatus
            if (modStatus != EntityCopyStatus.NONE) { // May be MINOR if already was not deleted before.
                dbObj.setLastUpdate()
                obj.deleted = false               // For callee having same object.
                obj.lastUpdate = dbObj.lastUpdate // For callee having same object.
                val merged = context.update(dbObj) // Don't use em.merge directly, due to PersistenceCallsStats.
                em.flush()
                candHContext.preparedHistoryEntries(merged, srcObj = obj)
                HistoryBaseDaoAdapter.updated(dbObj, candHContext.historyEntries, context)
                baseDao?.changedRegistry?.afterUndelete(obj)
                baseDao?.changedRegistry?.afterInsertOrModify(obj, OperationType.UNDELETE)
                if (logMessage) {
                    log.info { "${useClass.simpleName} undeleted: $dbObj" }
                }
            }
            modStatus
        }
    }

    /**
     * Deletes the object.
     * @param baseDao The BaseDao of the object. If null, the object must be historizable.
     * @param obj The object to delete.
     * @param checkAccess If true, the access rights are checked.
     * @param force If true, the object will be deleted without any checks. This is needed to force deleting objects that are historizable.
     * @param logMessage If true, a log message is written.
     */
    fun <O : ExtendedBaseDO<Long>> delete(
        baseDao: BaseDao<O>? = null,
        obj: O,
        checkAccess: Boolean,
        force: Boolean = false,
        logMessage: Boolean = baseDao?.logDatabaseActions ?: true,
    ) {
        val id = obj.id
        if (id == null) {
            val msg = "Could not delete object unless id is not given:$obj"
            log.error { msg }
            throw RuntimeException(msg)
        }
        if (HistoryBaseDaoAdapter.isHistorizable(obj)) {
            if (baseDao != null && !baseDao.isForceDeletionSupport) {
                val msg =
                    "${BaseDao.EXCEPTION_HISTORIZABLE_NOTDELETABLE} Force deletion not supported by '${baseDao.doClass.name}'. Use markAsDeleted instead for: $obj"
                log.error { msg }
                throw RuntimeException(msg)
            }
            if (!force) {
                val msg =
                    "${BaseDao.EXCEPTION_HISTORIZABLE_NOTDELETABLE} Therefore use markAsDeleted instead (or use force=true)."
                log.error { msg }
                throw RuntimeException(msg)
            }
        }
        baseDao?.changedRegistry?.beforeInsertOrModify(obj, OperationType.DELETE)
        persistenceService.runInTransaction { context ->
            val em = context.em
            val useClass = baseDao?.doClass ?: obj.javaClass
            val dbObj = requireDbObj(context, useClass, obj.id, "delete (force=$force)")
            if (checkAccess) {
                accessChecker.checkRestrictedOrDemoUser()
                // The stored entry decides, before the hooks act (e.g. remove dependent data).
                baseDao?.checkLoggedInUserDeleteAccess(dbObj, dbObj)
            }
            baseDao?.changedRegistry?.onDelete(obj)
            baseDao?.changedRegistry?.onInsertOrModify(obj, OperationType.DELETE)
            context.delete(dbObj) // Don't use em.remove directly, due to PersistenceCallsStats.
            em.flush()
            if (HistoryBaseDaoAdapter.isHistorizable(obj)) {
                // Remove all history entries (including all attributes) from the database:
                historyService.loadHistory(obj, baseDao).originUnsortedEntries.forEach { historyEntry ->
                    historyService.forceDeletion(historyEntry)
                    val displayHistoryEntry = ToStringUtil.toJsonString(historyEntry)
                    if (logMessage) {
                        log.info { "${useClass.simpleName}:$id (forced) deletion of history entry: $displayHistoryEntry" }
                    }
                }
            }
            if (logMessage) {
                log.info { "${useClass.simpleName} (forced) deleted: $dbObj" }
            }
            em.detach(dbObj)
        }
        baseDao?.changedRegistry?.afterDelete(obj)
        baseDao?.changedRegistry?.afterInsertOrModify(obj, OperationType.DELETE)
    }

    /**
     * Throws exception, if object not found.
     * @param entityClass The class of the object.
     * @param id The id of the object.
     * @param caller The caller of this method. Used for logging (in exception message).
     * @return The object.
     */
    @Throws(IllegalArgumentException::class)
    private fun <O> requireDbObj(context: PfPersistenceContext, entityClass: Class<O>, id: Long?, caller: String): O {
        id
            ?: throw IllegalArgumentException("Can't load object ${entityClass.simpleName} with id=null, caller=$caller.")
        val dbOj = context.find(entityClass, id, attached = true) // Don't call em.find directly due to PersistenceCallsStats.
            ?: throw IllegalArgumentException("Object ${entityClass.simpleName} not found by id $id, caller=$caller.")
        return dbOj
    }

    private fun flushSearchSession(em: EntityManager?) {
        if (LUCENE_FLUSH_ALWAYS) {
            val searchSession = Search.session(em)
            // Flushing the index changes asynchronously
            searchSession.indexingPlan().execute()
        }
    }

    companion object {
        private const val LUCENE_FLUSH_ALWAYS = false

        /**
         * Not copied onto an entry existing in the database (update, mark as deleted, undelete): the creation date is set
         * once on insert, the date of the last update here whenever anything changed (`setLastUpdate`). A caller rarely
         * sends them back (a form of projectforge-next posts its fields only): a missing one would empty the stored
         * date, and a differing one alone would count as a change.
         */
        private val IGNORE_ON_EXISTING = arrayOf("created", "lastUpdate")

        @JvmStatic
        @JvmOverloads
        fun returnFalseOrThrowException(
            throwException: Boolean,
            user: PFUserDO? = null,
            operationType: OperationType? = null,
            msg: String = "access.exception.noAccess",
        ): Boolean {
            if (throwException) {
                val ex = AccessException(user, msg, operationType)
                ex.operationType = operationType
                throw ex
            }
            return false
        }
    }
}
