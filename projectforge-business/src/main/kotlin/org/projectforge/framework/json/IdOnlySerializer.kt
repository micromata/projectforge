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

package org.projectforge.framework.json

import tools.jackson.core.JsonGenerator
import tools.jackson.databind.ValueSerializer
import tools.jackson.databind.SerializationContext
import org.projectforge.framework.persistence.api.BaseDO
import org.projectforge.framework.persistence.api.IdObject

class IdOnlySerializer : ValueSerializer<IdObject<*>>() {
    override fun serialize(value: IdObject<*>?, gen: JsonGenerator, serializers: SerializationContext) {
        writeObject(value, gen, serializers)
    }

    companion object {
        internal fun writeObject(value: IdObject<*>?, gen: JsonGenerator, serializers: SerializationContext) {
            if (value == null) {
                gen.writeNull()
                return
            }

            JsonThreadLocalContext.get()?.let { ctx ->
                if (ctx.preferEmbeddedSerializers == true || ctx.ignoreIdOnlySerializers == true) {
                    // Check if another serializer exists
                    val existingSerializer = serializers.findValueSerializer(value.javaClass)
                    if (existingSerializer != null && existingSerializer.javaClass != IdOnlySerializer::class.java) {
                        existingSerializer.serialize(value, gen, serializers)
                        return
                    }
                    // Let Jackson serialize the value:
                    serializers.writeValue(gen, value)
                    return
                }
            }
            gen.writeStartObject()
            value.id.let { id ->
                JsonUtils.writeField(gen, "id", id)
            }
            gen.writeEndObject()

        }
    }
}
