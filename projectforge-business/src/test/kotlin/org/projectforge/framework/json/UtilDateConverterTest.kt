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

import org.projectforge.common.json.PfJsonMapper
import tools.jackson.databind.ObjectMapper
import tools.jackson.databind.module.SimpleModule
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.projectforge.framework.time.PFDateTime
import org.projectforge.framework.time.PFDateTimeUtils
import org.projectforge.business.test.TestSetup
import java.time.LocalDateTime
import java.time.Month
import java.util.*

class UtilDateConverterTest {

    @Test
    fun convertJson() {
        val date = PFDateTime.from(LocalDateTime.of(2019, Month.JUNE, 26, 0, 44)).utilDate
        assertEquals("\"2019-06-26 00:44:00\"", createMapper(UtilDateFormat.ISO_DATE_TIME_SECONDS).writeValueAsString(date))
        assertEquals("\"2019-06-26 00:44:00.000\"", createMapper(UtilDateFormat.ISO_DATE_TIME_MILLIS).writeValueAsString(date))
        assertEquals("\"2019-06-26T00:44:00.000Z\"", createMapper(UtilDateFormat.JS_DATE_TIME_MILLIS).writeValueAsString(date))

        assertEquals(date.time, createMapper(UtilDateFormat.ISO_DATE_TIME_SECONDS).readValue<Date>("\"2019-06-26 00:44:00\"", Date::class.java).time)
        assertEquals(date.time, createMapper(UtilDateFormat.ISO_DATE_TIME_MILLIS).readValue<Date>("\"2019-06-26 00:44:00.000\"", Date::class.java).time)
        assertEquals(date.time, createMapper(UtilDateFormat.JS_DATE_TIME_MILLIS).readValue<Date>("\"2019-06-26T00:44:00.000Z\"", Date::class.java).time)
    }

    fun createMapper(format : UtilDateFormat): ObjectMapper {
        val module = SimpleModule()
        module.addSerializer(java.util.Date::class.java, UtilDateSerializer(format))
        module.addDeserializer(java.util.Date::class.java, UtilDateDeserializer(format))
        val mapper = PfJsonMapper.builder().addModule(module).build()
        return mapper
    }

    companion object {
        @BeforeAll
        @JvmStatic
        fun setup() {
            TestSetup.init().timeZone = PFDateTimeUtils.TIMEZONE_UTC
        }
    }
}
