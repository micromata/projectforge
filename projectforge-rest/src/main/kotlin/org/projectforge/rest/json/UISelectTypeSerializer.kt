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
import tools.jackson.databind.SerializationContext
import tools.jackson.databind.ser.std.StdSerializer
import org.projectforge.ui.AutoCompletion
import org.projectforge.ui.UISelect

/**
 * Serialization. This serialization is needed, because the values of UI Select are serialized with a customizable
 * attribute name (labelProperty and valueProperty).
 * @author Kai Reinhard
 */
class UISelectTypeSerializer : StdSerializer<UISelect<*>>(UISelect::class.java) {

  override fun serialize(value: UISelect<*>?, jgen: JsonGenerator, provider: SerializationContext) {
    if (value == null) return

    jgen.writeStartObject()
    jgen.writeStringProperty("id", value.id)
    jgen.writeStringProperty("type", value.type.name)
    jgen.writeStringProperty("key", value.key)
    JacksonUtils.writeField(jgen, "required", value.required)
    JacksonUtils.writeField(jgen, "multi", value.multi)
    JacksonUtils.writeField(jgen, "label", value.label)
    JacksonUtils.writeField(jgen, "additionalLabel", value.additionalLabel)
    JacksonUtils.writeField(jgen, "tooltip", value.tooltip)
    JacksonUtils.writeField(jgen, "labelProperty", value.labelProperty)
    JacksonUtils.writeField(jgen, "valueProperty", value.valueProperty)

    if (!value.values.isNullOrEmpty()) {
      jgen.writeArrayPropertyStart("values")
      value.values?.forEach {
        if (it.id != null) {
          jgen.writeStartObject()
          JacksonUtils.writeField(jgen, value.valueProperty, it.id) // Custom serialization needed.
          jgen.writeStringProperty(value.labelProperty, it.displayName)         // Custom serialization needed.
          jgen.writeEndObject()
        }
      }
      jgen.writeEndArray()
    }

    if (value.favorites != null) {
      jgen.writeArrayPropertyStart("favorites")
      value.favorites?.forEach {
        jgen.writeStartObject()
        JacksonUtils.writeField(jgen, "id", it.id)
        jgen.writeStringProperty("name", it.name)
        jgen.writeEndObject()
      }
      jgen.writeEndArray()
    }

    if (value.autoCompletion != null) {
      jgen.writeObjectPropertyStart("autoCompletion")
      val ac = value.autoCompletion
      JacksonUtils.writeField(jgen, "minChars", ac?.minChars)
      JacksonUtils.writeField(jgen, "url", ac?.url)
      /*
       * Must be in lower case due to DOM:
       * Warning: React does not recognize the `urlParams` prop on a DOM element.
       * If you intentionally want it to appear in the DOM as a custom attribute,
       * spell it as lowercase `urlparams` instead. If you accidentally passed it
       * from a parent component, remove it from the DOM element.
       */
      JacksonUtils.writeStringMapField(jgen, "urlparams", ac?.urlParams)
      JacksonUtils.writeField(jgen, "type", ac?.type)
      writeEntries(jgen, ac?.values, "values", value.valueProperty, value.labelProperty) // See above.
      jgen.writeEndObject()
    }
    jgen.writeEndObject()
  }

  private fun writeEntries(
    jgen: JsonGenerator,
    entries: List<AutoCompletion.Entry<out Any?>>?,
    property: String,
    valueProperty: String,
    labelProperty: String
  ) {
    if (entries != null) {
      jgen.writeArrayPropertyStart(property)
      entries.forEach {
        jgen.writeStartObject()
        JacksonUtils.writeField(jgen, valueProperty, it.value)
        jgen.writeStringProperty(labelProperty, it.label)
        JacksonUtils.writeField(jgen, "allSearchableFields", it.allSearchableFields)
        jgen.writeEndObject()
      }
      jgen.writeEndArray()
    }
  }
}
