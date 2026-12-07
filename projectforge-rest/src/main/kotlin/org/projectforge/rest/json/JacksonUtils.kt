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

package org.projectforge.rest.json

import tools.jackson.core.JsonGenerator
import java.math.BigDecimal

class JacksonUtils {
  companion object {
    fun writeField(jgen: JsonGenerator, field: String, value: Any?) {
      if (value == null) return
      when (value) {
        is String -> jgen.writeStringProperty(field, value)
        is Boolean -> jgen.writeBooleanProperty(field, value)
        is Int -> jgen.writeNumberProperty(field, value)
        is Double -> jgen.writeNumberProperty(field, value)
        is Float -> jgen.writeNumberProperty(field, value)
        is Long -> jgen.writeNumberProperty(field, value)
        is BigDecimal -> jgen.writeNumberProperty(field, value)
        else -> jgen.writeStringProperty(field, value.toString())
      }
    }

    fun writeField(jgen: JsonGenerator, field: String, value: Boolean?) {
      if (value == null) return
      jgen.writeBooleanProperty(field, value)
    }

    fun writeField(jgen: JsonGenerator, field: String, value: String?) {
      if (value == null) return
      jgen.writeStringProperty(field, value)
    }

    fun writeField(jgen: JsonGenerator, field: String, value: Int?) {
      if (value == null) return
      jgen.writeNumberProperty(field, value)
    }

    fun writeField(jgen: JsonGenerator, field: String, value: Double?) {
      if (value == null) return
      jgen.writeNumberProperty(field, value)
    }

    fun writeField(jgen: JsonGenerator, field: String, value: Float?) {
      if (value == null) return
      jgen.writeNumberProperty(field, value)
    }

    fun writeField(jgen: JsonGenerator, field: String, value: Long?) {
      if (value == null) return
      jgen.writeNumberProperty(field, value)
    }

    fun writeField(jgen: JsonGenerator, field: String, value: BigDecimal?) {
      if (value == null) return
      jgen.writeNumberProperty(field, value)
    }

    fun writeStringMapField(jgen: JsonGenerator, field: String, value: Map<String, String>?) {
      if (value == null) return
      jgen.writeObjectPropertyStart(field);
      value.forEach {
        jgen.writePOJOProperty(it.key, it.value);
      }
      jgen.writeEndObject();
    }
  }
}
