/////////////////////////////////////////////////////////////////////////////
//
// Project ProjectForge Community Edition
//         www.projectforge.org
//
// Copyright (C) 2001-2027 Micromata GmbH, Germany (www.micromata.com)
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

package org.projectforge.framework.xmlstream

import com.thoughtworks.xstream.security.ForbiddenClassException
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.projectforge.business.fibu.RechnungListFilter
import org.projectforge.business.fibu.kost.reporting.ReportDao
import org.projectforge.business.fibu.kost.reporting.ReportObjective
import org.projectforge.business.test.AbstractTestBase
import org.projectforge.business.user.UserXmlPreferencesDao
import org.projectforge.business.user.UserXmlPreferencesDO
import org.projectforge.framework.utils.Base64Helper
import org.projectforge.framework.utils.GZIPHelper
import org.springframework.beans.factory.annotation.Autowired
import java.io.InvalidClassException

/**
 * The XStream instances deserialize only allowed types: no gadget classes of the JDK, but the types ProjectForge
 * stores itself.
 */
class XStreamSecurityTest : AbstractTestBase() {
    @Autowired
    private lateinit var reportDao: ReportDao

    @Autowired
    private lateinit var userXmlPreferencesDao: UserXmlPreferencesDao

    @Test
    fun `report objectives accept their own types only`() {
        val objective = ReportObjective().apply {
            id = "ACME"
            title = "Customer ACME"
            addKost2IncludeRegExp("^5.*")
            addChildReportObjective(ReportObjective().apply { id = "ACME-WEB"; title = "Web" })
        }
        val xml = reportDao.serializeToXML(objective)
        val read = reportDao.deserializeFromXML(xml)
        assertEquals("ACME", read.id)
        assertEquals("^5.*", read.kost2IncludeRegExpList.single())
        assertEquals("ACME-WEB", read.childReportObjectives.single().id)

        // A forbidden type nested in an allowed one: ReportDao logs the refusal and answers null.
        assertNull(
            reportDao.deserializeFromXML(
                """<ReportObjective id="x"><kost1-include class="java.beans.EventHandler"/></ReportObjective>"""
            )
        )
        // The instance of ReportDao (the strict one) refuses the types themselves, not only the cast to ReportObjective:
        val xstream = XStreamHelper.createStrictXStream(ReportObjective::class.java)
        assertThrows<ForbiddenClassException> { xstream.fromXML(PROCESS_BUILDER_XML) }
        // No collections beyond ArrayList, no URL (a HashSet of URLs resolves their hosts while unmarshalling):
        assertThrows<ForbiddenClassException> {
            xstream.fromXML(
                """<ReportObjective id="x"><kost1-include class="java.util.HashSet"><url>http://example.invalid/</url></kost1-include></ReportObjective>"""
            )
        }
        assertThrows<ForbiddenClassException> { xstream.fromXML("<url>http://example.invalid/</url>") }
        // CVE-2026-154294 (XStream <= 1.4.21, no fix yet): mutually referencing ArrayLists in a HashSet pin a CPU core in
        // AbstractList.hashCode. The HashSet is refused before any element is added:
        assertThrows<ForbiddenClassException> {
            xstream.fromXML(
                """<ReportObjective id="x"><kost1-include class="java.util.HashSet"><list id="a"><list><list reference="../.."/></list></list></kost1-include></ReportObjective>"""
            )
        }
        // ProjectForge types beyond the report objective aren't allowed here either:
        assertThrows<ForbiddenClassException> {
            xstream.fromXML("<org.projectforge.business.fibu.RechnungListFilter/>")
        }
    }

    @Test
    fun `compressed values deserialize byte arrays only`() {
        val compressed = GZIPHelper.compress("<some>xml</some>")
        assertEquals("<some>xml</some>", GZIPHelper.uncompress(compressed))
        assertArrayEquals(byteArrayOf(1, 2, 3), Base64Helper.decodeByteArray(Base64Helper.encodeObject(byteArrayOf(1, 2, 3))))

        // Any other serialized class is refused before it is instantiated:
        val list = Base64Helper.encodeObject(arrayListOf("a"))
        assertThrows<InvalidClassException> { Base64Helper.decodeByteArray(list) }
        assertNull(GZIPHelper.uncompress(list))
        assertThrows<InvalidClassException> { Base64Helper.decodeByteArray(Base64Helper.encodeObject("text")) }
    }

    @Test
    fun `legacy user preferences accept ProjectForge types but no gadget classes`() {
        val filter = RechnungListFilter().apply { searchString = "invoice" }
        val prefs = UserXmlPreferencesDO().apply {
            serializedValue = userXmlPreferencesDao.serialize(filter, compressBigContent = false)
        }
        val read = userXmlPreferencesDao.deserialize(prefs) as RechnungListFilter
        assertEquals("invoice", read.searchString)

        val list = UserXmlPreferencesDO().apply {
            serializedValue = userXmlPreferencesDao.serialize(arrayListOf("a", 42L, java.math.BigDecimal("1.5")), false)
        }
        assertEquals(listOf("a", 42L, java.math.BigDecimal("1.5")), userXmlPreferencesDao.deserialize(list))

        val gadget = UserXmlPreferencesDO().apply { serializedValue = PROCESS_BUILDER_XML }
        assertThrows<ForbiddenClassException> { userXmlPreferencesDao.deserialize(gadget) }
        // The classic XStream gadget: a dynamic proxy with a java.beans.EventHandler.
        val proxy = UserXmlPreferencesDO().apply { serializedValue = DYNAMIC_PROXY_XML }
        assertThrows<ForbiddenClassException> { userXmlPreferencesDao.deserialize(proxy) }
        assertThrows<ForbiddenClassException> { XStreamHelper.createXStream().fromXML(DYNAMIC_PROXY_XML) }
        assertThrows<ForbiddenClassException> { XStreamHelper.createStrictXStream().fromXML(DYNAMIC_PROXY_XML) }
    }

    companion object {
        private const val PROCESS_BUILDER_XML =
            "<java.lang.ProcessBuilder><command><string>touch</string><string>/tmp/pf-xstream</string></command></java.lang.ProcessBuilder>"
        private const val DYNAMIC_PROXY_XML =
            "<dynamic-proxy><interface>java.lang.Comparable</interface><handler class=\"java.beans.EventHandler\">" +
                    "<target class=\"java.lang.ProcessBuilder\"><command><string>touch</string><string>/tmp/pf-xstream</string></command></target>" +
                    "<action>start</action></handler></dynamic-proxy>"
    }
}
