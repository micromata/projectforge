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
import tools.jackson.core.JsonParser
import tools.jackson.databind.DeserializationContext
import tools.jackson.databind.SerializationContext
import tools.jackson.databind.deser.std.StdDeserializer
import tools.jackson.databind.ser.std.StdSerializer
import java.time.LocalTime
import java.time.format.DateTimeFormatter

internal val jsonTimeFormatter = DateTimeFormatter.ofPattern("hh:mm:ss")

/**
 * Serialization of times in ISO 8601 format (hh:mm:ss).
 * @author Philipp Mandler (p.mandler@micromata.de)
 */
class LocalTimeSerializer : StdSerializer<LocalTime>(LocalTime::class.java) {

    override fun serialize(value: LocalTime?, jgen: JsonGenerator, provider: SerializationContext) {
        if (value == null) {
            jgen.writeNull()
            return
        }
        val dateFormatAsString = jsonTimeFormatter.format(value)
        jgen.writeString(dateFormatAsString)
    }
}

/**
 * Deserialization for times in ISO 8601 format (hh:mm:ss).
 * @author Philipp Mandler (p.mandler@micromata.de)
 */
class LocalTimeDeserializer : StdDeserializer<LocalTime>(LocalTime::class.java) {

    override fun deserialize(p: JsonParser, ctxt: DeserializationContext?): LocalTime? {
        return LocalTime.parse(p.string)
    }
}

