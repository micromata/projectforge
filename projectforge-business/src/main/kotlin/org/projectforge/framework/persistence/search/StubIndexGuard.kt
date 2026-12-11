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


package org.projectforge.framework.persistence.search

import io.github.oshai.kotlinlogging.KotlinLogging
import jakarta.persistence.EntityManager
import org.hibernate.Hibernate
import org.hibernate.proxy.HibernateProxy
import org.hibernate.search.mapper.orm.Search
import org.hibernate.search.mapper.pojo.mapping.definition.annotation.IndexedEmbedded
import org.projectforge.common.BeanHelper
import org.projectforge.framework.persistence.api.BaseDO
import org.projectforge.framework.persistence.api.HibernateUtils
import org.projectforge.framework.persistence.jpa.PfPersistenceService
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.stereotype.Component
import java.lang.reflect.Field
import java.util.IdentityHashMap
import java.util.concurrent.ConcurrentHashMap

private val log = KotlinLogging.logger {}

/**
 * Re-indexes an entity after the commit if it was written with references Hibernate Search can't read.
 *
 * The REST layer delivers the references of a posted entity as stubs carrying only their id
 * (`BaseDTO.copyTo`, `PFUserDODeserializer`). Hibernate Search builds the fields of an [IndexedEmbedded]
 * relation from the object it finds there, so a stub is indexed without its fields (e.g. without the user's
 * names) and a search for them doesn't find the entry until the next re-index. On insert the stubs are the
 * values of the persisted object; on update a reference is copied into the stored object only if its id changed
 * ([org.projectforge.framework.persistence.candh.BaseDOHandler]), and then it's the stub as well.
 *
 * The stubs aren't replaced in the written object: the hooks after the write (mails, caches, the REST answer)
 * read it after the commit, where a proxy of the closed session would throw a LazyInitializationException.
 * Instead, the entity is loaded anew after the commit and indexed again, in a transaction of its own. A
 * reference counts as suspect if the persistence context doesn't manage it and it isn't a proxy; a detached,
 * fully loaded object (e.g. of a cache) is re-indexed as well, which costs a little but is harmless.
 */
@Component
class StubIndexGuard {
    @Autowired
    private lateinit var persistenceService: PfPersistenceService

    /** The [IndexedEmbedded] fields of an entity class referencing other entities (single or collection). */
    private val fieldsCache = ConcurrentHashMap<Class<*>, List<Field>>()

    /** The entities to re-index per running transaction (key: its EntityManager) of this thread. */
    private val pending = ThreadLocal.withInitial { IdentityHashMap<EntityManager, MutableSet<Pair<Class<*>, Any>>>() }

    /**
     * Whether [obj] references another entity by an object the persistence context of [em] doesn't manage.
     * Called after persist (insert) or after copying the values into the stored object (update).
     */
    fun hasUnmanagedReferences(em: EntityManager, obj: BaseDO<*>): Boolean {
        val fields = embeddedFields(Hibernate.getClass(obj))
        if (fields.isEmpty()) {
            return false
        }
        return fields.any { field ->
            when (val value = field.get(obj)) {
                null -> false
                is Collection<*> -> Hibernate.isInitialized(value) && value.any { isUnmanaged(em, it) }
                else -> isUnmanaged(em, value)
            }
        }
    }

    /**
     * Registers [obj] for a re-index after the transaction of [em] has ended. To be called after the flush of the
     * write, so it runs after the index write of Hibernate Search (see
     * [PfPersistenceService.runAfterTransactionCompletion]). Without a running transaction nothing is registered.
     */
    fun reindexAfterCompletion(em: EntityManager, obj: BaseDO<*>) {
        val id = obj.id ?: return
        val clazz = Hibernate.getClass(obj)
        val map = pending.get()
        map[em]?.let { it.add(clazz to id); return }
        val entries = mutableSetOf<Pair<Class<*>, Any>>(clazz to id)
        val registered = persistenceService.runAfterTransactionCompletion {
            pending.get().remove(em)
            reindex(entries)
        }
        if (registered) {
            map[em] = entries
        }
    }

    private fun reindex(entries: Set<Pair<Class<*>, Any>>) {
        try {
            persistenceService.runInNewTransaction { context ->
                val em = context.em
                val indexingPlan = Search.session(em).indexingPlan()
                entries.forEach { (clazz, id) ->
                    // Not found: the write was rolled back.
                    em.find(clazz, id)?.let { indexingPlan.addOrUpdate(it) }
                }
            }
        } catch (ex: Exception) {
            log.error(ex) { "Failed to re-index ${entries.joinToString { "${it.first.simpleName}#${it.second}" }}: ${ex.message}" }
        }
    }

    private fun isUnmanaged(em: EntityManager, value: Any?): Boolean {
        if (value == null || value is HibernateProxy || value !is BaseDO<*>) {
            return false
        }
        return HibernateUtils.getIdentifier(value) != null && !em.contains(value)
    }

    private fun embeddedFields(clazz: Class<*>): List<Field> = fieldsCache.getOrPut(clazz) {
        BeanHelper.getAllDeclaredFields(clazz).filter { field ->
            field.isAnnotationPresent(IndexedEmbedded::class.java) && referencesEntity(field)
        }.onEach { it.isAccessible = true }
    }

    private fun referencesEntity(field: Field): Boolean {
        if (BaseDO::class.java.isAssignableFrom(field.type)) {
            return true
        }
        if (!Collection::class.java.isAssignableFrom(field.type)) {
            return false
        }
        val type = field.genericType as? java.lang.reflect.ParameterizedType ?: return false
        val element = type.actualTypeArguments.firstOrNull() as? Class<*> ?: return false
        return BaseDO::class.java.isAssignableFrom(element)
    }
}
