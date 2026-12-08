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

package org.projectforge.framework.persistence.database.json

import tools.jackson.core.JsonGenerator
import tools.jackson.databind.ValueSerializer
import tools.jackson.databind.SerializationContext
import org.projectforge.framework.persistence.entities.AbstractBaseDO

/**
 * WIP: Trying to export and import whole database as json (for db migration and for creating test data).
 *
 * @author Kai Reinhard
 */
internal class AbstractBaseDOSerializer(private val defaultSerializer: ValueSerializer<Any>, val objectIdRegistry: ObjectIdRegistry) : ValueSerializer<AbstractBaseDO<*>>() {

    override fun serialize(value: AbstractBaseDO<*>, jgen: JsonGenerator, provider: SerializationContext) {
        if (objectIdRegistry.wasWritten(value)) {
            val id = value.id
            if (id is Int) {
                jgen.writeNumber(id)
            } else {
                jgen.writeString("$id")
            }
        } else {
            objectIdRegistry.markAsWritten(value)
            defaultSerializer.serialize(value, jgen, provider)
        }
    }
}
