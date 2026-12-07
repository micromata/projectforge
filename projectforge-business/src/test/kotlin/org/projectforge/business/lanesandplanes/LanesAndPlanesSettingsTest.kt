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


package org.projectforge.business.lanesandplanes

import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test
import org.projectforge.business.fibu.kost.Kost1DO
import org.projectforge.business.fibu.kost.Kost2DO
import org.projectforge.business.fibu.kost.KostentraegerStatus
import org.projectforge.business.test.AbstractTestBase

/** With the test context, because the effective status of a Kost2 is read through PfCaches. */
class LanesAndPlanesSettingsTest : AbstractTestBase() {
    @Test
    fun parse() {
        val defaults = LanesAndPlanesSettings.parse(null)
        Assertions.assertTrue(defaults.accountingInvoiceProfileIds.isEmpty())
        Assertions.assertTrue(defaults.generalKost1.isEmpty())
        Assertions.assertFalse(defaults.requireStaffNumber)
        Assertions.assertFalse(defaults.requireKost1)
        Assertions.assertFalse(defaults.requireCreditorAccount)
        Assertions.assertTrue(LanesAndPlanesSettings.parse("no json").generalKost2.isEmpty())
        val settings = LanesAndPlanesSettings.parse(
            """{"accountingInvoiceProfileIds":[12,null],"generalKost1":["1.900.01.00"],"generalKost2":["1.910.01.00"," "],""" +
                    """"kost2Patterns":["5.*.07"," 5.*.11, ,5.*.12 "," "],"costObjectField":"COST_UNITS","unknown":1,""" +
                    """"additionalUsers":[{"email":"a@example.org","firstName":"A","lastName":"B"},{"email":" "}],"requireStaffNumber":true,"requireKost1":true,"requireCreditorAccount":true}"""
        )
        Assertions.assertEquals(listOf(12L), settings.invoiceProfileIds)
        Assertions.assertTrue(settings.requireStaffNumber)
        Assertions.assertTrue(settings.requireKost1)
        Assertions.assertTrue(settings.requireCreditorAccount)
        Assertions.assertEquals(listOf("1.910.01.00"), settings.generalKost2Numbers)
        Assertions.assertEquals(listOf("1.900.01.00"), settings.generalKost1Numbers, "Old JSON with costObjectField still parses.")
        Assertions.assertEquals(listOf(1, 2), settings.kost2PatternGroups.map { it.size }, "Alternatives separated by comma.")
        Assertions.assertTrue(settings.kost2PatternGroups[1][1].matches("5.123.01.12"))
        Assertions.assertEquals(listOf("a@example.org"), settings.additionalUserList.map { it.email }, "Empty rows are ignored.")
    }

    @Test
    fun validate() {
        val active = kost2(1)
        val closed = kost2(2, KostentraegerStatus.ENDED)
        val kost2Map = mapOf("1.910.01.00" to active, "1.910.02.00" to closed, "1910.01.00" to active)
        val find: (String) -> Kost2DO? = { kost2Map[it] }
        val kost1Map = mapOf("1.900.01.00" to kost1(1), "1.900.02.00" to kost1(2, KostentraegerStatus.ENDED))
        val findKost1: (String) -> Kost1DO? = { kost1Map[it] }
        Assertions.assertEquals(
            listOf("accountingInvoiceProfileIds:lanesAndPlanes.config.error.invoiceProfileRequired:null:null"),
            LanesAndPlanesSettings().validate(findKost1, find).map(::format),
        )
        val settings = LanesAndPlanesSettings(
            accountingInvoiceProfileIds = listOf(12L, null, 0L),
            generalKost1 = listOf("1.900.01.00", "1.900.02.00", "1.000.00.00", "1.900.01.00"),
            generalKost2 = listOf("1.910.01.00", "", "9.999.99.99", "1.910.02.00", "1910.01.00"),
            kost2Patterns = listOf("5.*.07", "", "5.[0-9]", "5.*.11, 5.[0], 5.*.12"),
            additionalUsers = listOf(
                LanesAndPlanesSettings.AdditionalUser("a@example.org", "A", "B"),
                LanesAndPlanesSettings.AdditionalUser(),
                LanesAndPlanesSettings.AdditionalUser("no email", "A", "B"),
                LanesAndPlanesSettings.AdditionalUser("A@example.org", "A", " "),
                LanesAndPlanesSettings.AdditionalUser("Service@Lanes-Planes.com", "Service", "Admin"),
            ),
        )
        Assertions.assertEquals(
            listOf(
                "accountingInvoiceProfileIds:lanesAndPlanes.config.error.invoiceProfileId:2:0",
                "generalKost1:lanesAndPlanes.config.error.kost1NotActive:1:1.900.02.00",
                "generalKost1:lanesAndPlanes.config.error.kost1NotFound:2:1.000.00.00",
                "generalKost1:lanesAndPlanes.config.error.kost1Duplicate:3:1.900.01.00",
                "generalKost2:lanesAndPlanes.config.error.kost2NotFound:2:9.999.99.99",
                "generalKost2:lanesAndPlanes.config.error.kost2NotActive:3:1.910.02.00",
                "generalKost2:lanesAndPlanes.config.error.kost2Duplicate:4:1910.01.00",
                "kost2Patterns:lanesAndPlanes.config.error.pattern:2:5.[0-9]",
                "kost2Patterns:lanesAndPlanes.config.error.pattern:3:5.[0]",
                "additionalUsers:lanesAndPlanes.config.error.additionalUserEmail:2:no email",
                "additionalUsers:lanesAndPlanes.config.error.additionalUserDuplicate:3:A@example.org",
                "additionalUsers:lanesAndPlanes.config.error.additionalUserName:3:null",
                "additionalUsers:lanesAndPlanes.config.error.additionalUserLanesAndPlanes:4:Service@Lanes-Planes.com",
            ),
            settings.validate(findKost1, find).map(::format),
        )
    }

    @Test
    fun existingCostObjects() {
        val settings = LanesAndPlanesSettings(
            existingCostObjects = listOf(
                " 50123401 Project - Travel costs ", "", "5012340 Too short", "501234011 Too long",
                "50123401 Duplicate", "19000100", "x".repeat(103),
            ),
        )
        Assertions.assertEquals(
            mapOf("50123401" to "50123401 Project - Travel costs", "19000100" to "19000100"),
            settings.existingNamesByNumber,
            "The first name of a number wins.",
        )
        Assertions.assertEquals(
            listOf(
                "existingCostObjects:lanesAndPlanes.config.error.existingCostObjectNumber:2:5012340 Too short",
                "existingCostObjects:lanesAndPlanes.config.error.existingCostObjectNumber:3:501234011 Too long",
                "existingCostObjects:lanesAndPlanes.config.error.existingCostObjectDuplicate:4:50123401",
                "existingCostObjects:lanesAndPlanes.config.error.existingCostObjectNumber:6:${"x".repeat(103)}",
            ),
            settings.validate({ null }, { null }).map(::format).filter { !it.startsWith("accountingInvoiceProfileIds") },
        )
        Assertions.assertEquals(
            emptyList<String>(),
            LanesAndPlanesSettings(accountingInvoiceProfileIds = listOf(1L), existingCostObjects = listOf("10120100 ${"y".repeat(120)}"))
                .validate({ null }, { null }).map(::format),
            "Existing names come from L&P: no length limit.",
        )
    }

    @Test
    fun userEmails() {
        val parsed = LanesAndPlanesSettings.parse(
            """{"existingUserEmails":["old@example.org"],"confirmedEmailChanges":["new@example.org"],""" +
                    """"userEmails":[{"userId":1,"email":" lp@example.org "},{"userId":null,"email":""},{"userId":2}]}"""
        )
        Assertions.assertEquals(
            mapOf(1L to "lp@example.org"), parsed.emailsByUserId,
            "Removed settings are ignored, empty and incomplete rows skipped.",
        )
        val settings = LanesAndPlanesSettings(
            accountingInvoiceProfileIds = listOf(1L),
            additionalUsers = listOf(LanesAndPlanesSettings.AdditionalUser("ext@example.org", "Ext", "Accountant")),
            userEmails = listOf(
                LanesAndPlanesSettings.UserEmail(1, "a@example.org"),
                LanesAndPlanesSettings.UserEmail(),
                LanesAndPlanesSettings.UserEmail(null, "b@example.org"),
                LanesAndPlanesSettings.UserEmail(1, "c@example.org"),
                LanesAndPlanesSettings.UserEmail(2, "no email"),
                LanesAndPlanesSettings.UserEmail(3, "Guest@Lanes-Planes.com"),
                LanesAndPlanesSettings.UserEmail(4, "EXT@example.org"),
                LanesAndPlanesSettings.UserEmail(5, "A@Example.org"),
            ),
        )
        Assertions.assertEquals(
            listOf(
                "userEmails:lanesAndPlanes.config.error.userEmailUser:2:null",
                "userEmails:lanesAndPlanes.config.error.userEmailUserDuplicate:3:null",
                "userEmails:lanesAndPlanes.config.error.userEmailEmail:4:no email",
                "userEmails:lanesAndPlanes.config.error.userEmailLanesAndPlanes:5:Guest@Lanes-Planes.com",
                "userEmails:lanesAndPlanes.config.error.userEmailAdditionalUser:6:EXT@example.org",
                "userEmails:lanesAndPlanes.config.error.userEmailDuplicate:7:A@Example.org",
            ),
            settings.validate({ null }, { null }).map(::format),
        )
        Assertions.assertEquals(
            mapOf(1L to "a@example.org", 2L to "no email", 3L to "Guest@Lanes-Planes.com", 4L to "EXT@example.org", 5L to "A@Example.org"),
            settings.emailsByUserId,
            "The first entry of a user wins.",
        )
    }

    @Test
    fun globToRegex() {
        val regex = LanesAndPlanesSettings.globToRegex("5.*.07")
        Assertions.assertTrue(regex.matches("5.123.45.07"))
        Assertions.assertFalse(regex.matches("5.123.45.03"))
        Assertions.assertFalse(regex.matches("15.123.45.07"))
        Assertions.assertFalse(regex.matches("5.123.45.071"))
        Assertions.assertTrue(LanesAndPlanesSettings.globToRegex("5.123.??.*").matches("5.123.45.11"))
        Assertions.assertFalse(LanesAndPlanesSettings.globToRegex("5.123.??.*").matches("5.123.4.11"))
        Assertions.assertFalse(LanesAndPlanesSettings.globToRegex("5.1").matches("531"), "The dot is no wildcard.")
    }

    private fun format(error: LanesAndPlanesSettings.Error) =
        "${error.field}:${error.i18nKey}:${error.index}:${error.param}"

    private fun kost1(id: Long, status: KostentraegerStatus? = null) = Kost1DO().also {
        it.id = id
        it.kostentraegerStatus = status
    }

    private fun kost2(id: Long, status: KostentraegerStatus? = null) = Kost2DO().also {
        it.id = id
        it.kostentraegerStatus = status
    }
}
