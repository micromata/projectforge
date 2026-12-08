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
import tools.jackson.core.exc.StreamReadException
import tools.jackson.core.JsonParser
import tools.jackson.databind.DeserializationContext
import tools.jackson.databind.SerializationContext
import tools.jackson.databind.deser.std.StdDeserializer
import tools.jackson.databind.ser.std.StdSerializer
import org.apache.commons.lang3.StringUtils
import org.projectforge.framework.time.PFDateTime
import org.projectforge.framework.time.PFDateTimeUtils
import org.projectforge.framework.time.PFDay
import org.projectforge.framework.time.PFDayUtils
import java.text.ParseException

/**
 * Serialization of dates in ISO format and UTC time-zone.
 *
 * @author Kai Reinhard
 */
class PFDaySerializer : StdSerializer<PFDay>(PFDay::class.java) {

    override fun serialize(value: PFDay?, jgen: JsonGenerator, provider: SerializationContext) {
        if (value == null) {
            jgen.writeNull()
            return
        }
        jgen.writeString(value.isoString)
    }
}

/**
 * Deserialization of dates in ISO format and UTC time-zone.
 * @author Kai Reinhard
 */
class PFDayDeserializer : StdDeserializer<PFDay>(PFDay::class.java) {

    override fun deserialize(p: JsonParser, ctxt: DeserializationContext?): PFDay? {
        val dateString = p.string
        if (StringUtils.isBlank(dateString)) {
            return null
        }
        try {
            return PFDay.fromOrNull(PFDayUtils.parseDate(dateString))
        } catch (e: ParseException) {
            throw StreamReadException(p, dateString, e)
        }
    }
}
