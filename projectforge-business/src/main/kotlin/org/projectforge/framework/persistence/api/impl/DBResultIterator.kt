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

package org.projectforge.framework.persistence.api.impl

import jakarta.persistence.EntityManager
import jakarta.persistence.criteria.CriteriaQuery
import io.github.oshai.kotlinlogging.KotlinLogging
import org.hibernate.ScrollMode
import org.hibernate.ScrollableResults
import org.projectforge.framework.persistence.api.ExtendedBaseDO
import org.projectforge.framework.persistence.api.QueryFilter

private val log = KotlinLogging.logger {}

/**
 * Generic interface for iterating over database search results (after criteria search as well as after full text query).
 */
interface DBResultIterator<O : ExtendedBaseDO<Long>> {
    fun next(): O?
    fun sort(list: List<O>): List<O>
}

/**
 * Usable for empty queries without any result.
 */
internal class DBEmptyResultIterator<O : ExtendedBaseDO<Long>>
    : DBResultIterator<O> {
    override fun next(): O? {
        return null
    }

    /**
     * Only implemented for sorting list after full text query.
     */
    override fun sort(list: List<O>): List<O> {
        return list
    }
}

internal class DBCriteriaResultIterator<O : ExtendedBaseDO<Long>>(
    val entityManager: EntityManager,
    criteria: CriteriaQuery<O>,
    val resultPredicates: List<DBPredicate>,
    val queryFilter: QueryFilter,
) : DBResultIterator<O> {
    private val scrollableResults: ScrollableResults<O>
    private var counter = 0

    init {
        val query = entityManager.createQuery(criteria)

        queryFilter.entityGraphName?.let { entityGraphName ->
            val entityGraph = entityManager.getEntityGraph(entityGraphName)
            query.setHint("jakarta.persistence.loadgraph", entityGraph);
        }

        val hquery = query.unwrap(org.hibernate.query.Query::class.java)
        @Suppress("UNCHECKED_CAST")
        scrollableResults = hquery.scroll(ScrollMode.FORWARD_ONLY) as ScrollableResults<O>
    }

    override fun next(): O? {
        try {
            if (++counter % 100 == 0) {
                entityManager.clear()  // Flushing and clearing session
            }
            if (!scrollableResults.next()) {
                return null
            }
            return scrollableResults.get()
        } catch (ex: Exception) {
            // The result list ends here (truncated). A closed cursor ("cursor is not open") is mostly caused by a query in
            // the same context while the rows are read, e.g. in an access check (see PfPersistenceService.runIsolatedReadOnly).
            log.error(ex) { "Error in DBCriteriaResultIterator.next(), result list truncated after ${counter - 1} rows: ${ex.message}" }
            return null
        }
    }

    override fun sort(list: List<O>): List<O> {
        return list
    }
}

