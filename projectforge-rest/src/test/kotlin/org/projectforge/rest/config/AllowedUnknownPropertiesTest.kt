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

package org.projectforge.rest.config

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.projectforge.business.test.AbstractTestBase

/**
 * A property the REST mapper ignores on purpose (see [JacksonConfiguration.registerAllowedUnknownProperties]) is skipped
 * as a whole: an object or array as its value must not be read as properties of the bean.
 */
class AllowedUnknownPropertiesTest : AbstractTestBase() {
    class Posted {
        var name: String? = null
        var count: Int? = null
    }

    @Test
    fun `an allowed unknown property with an object or array value is skipped`() {
        JacksonConfiguration.registerAllowedUnknownProperties(Posted::class.java, "extra", "list")
        val mapper = JacksonConfiguration().objectMapper()
        val posted = mapper.readValue(
            """{"extra":{"name":"inner","count":1},"name":"outer","list":[{"count":2}],"count":3}""",
            Posted::class.java,
        )
        assertEquals("outer", posted.name)
        assertEquals(3, posted.count)
    }
}
