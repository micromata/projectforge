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
import org.projectforge.business.fibu.KundeDO
import org.projectforge.business.fibu.RechnungStatus
import org.projectforge.business.fibu.kost.Kost2DO
import org.projectforge.business.test.AbstractTestBase
import org.projectforge.business.timesheet.TimesheetDO
import org.projectforge.business.user.ProjectForgeGroup
import org.projectforge.framework.access.OperationType
import org.projectforge.framework.persistence.user.entities.GroupDO
import org.projectforge.framework.persistence.user.entities.PFUserDO
import org.projectforge.rest.calendar.FullCalendarEvent
import org.projectforge.rest.dto.Kost2
import org.projectforge.rest.dto.Task
import org.projectforge.rest.dto.Timesheet
import org.projectforge.rest.dto.User
import org.projectforge.security.dto.WebAuthnAuthenticatorSelection
import org.projectforge.security.dto.WebAuthnCredentialParameters
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.Date

/**
 * The JSON of the REST api (next, React, the app) must not change with the Jackson version underneath.
 *
 * The fixtures in `src/test/resources/jackson2-fixtures/` were written by the mapper of [JacksonConfiguration] on
 * Jackson 2.21 (ProjectForge 9.2.21) and must never be regenerated: a difference here changes the contract.
 */
class RestJsonWireFormatTest : AbstractTestBase() {
    private val mapper by lazy { JacksonConfiguration().objectMapper() }

    private fun timesheet() = Timesheet(
        task = Task(id = 7, displayName = "Project task"),
        location = "Office",
        description = "Specification / design",
        user = User(id = 2, displayName = "Kai").also { it.username = "kai" },
        kost2 = Kost2(id = 3, displayName = "5.300.01.02").also { it.nummernkreis = 5; it.bereich = 300 },
        startTime = Date.from(Instant.parse("2026-10-05T07:00:00Z")),
        stopTime = Date.from(Instant.parse("2026-10-05T08:30:00.500Z")),
        counter = null,
    ).also {
        it.id = 4711
        it.timeSavedByAI = BigDecimal("12.50")
        it.timeSavedByAIUnit = TimesheetDO.TimeSavedByAIUnit.HOURS
        it.tags = listOf("b", "a")
        it.acceptance = Timesheet.Acceptance("Manager", true)
    }

    @Test
    fun `DTO as sent to the clients`() {
        assertFixture("rest-timesheet.json", mapper.writeValueAsString(timesheet()))
    }

    @Test
    fun `DOs, enums, dates and numbers as sent to the clients`() {
        val values = linkedMapOf<String, Any?>(
            "user" to PFUserDO().also { it.id = 2; it.username = "kai"; it.firstname = "Kai"; it.lastname = "R" },
            "group" to GroupDO().also { it.id = 5; it.name = "Finance" },
            "customer" to KundeDO().also { it.nummer = 300; it.name = "Bluefin Logistics GmbH" },
            "kost2" to Kost2DO().also { it.id = 9; it.nummernkreis = 5; it.bereich = 300; it.teilbereich = 1; it.kost2Art = null },
            "status" to RechnungStatus.BEZAHLT,
            "operation" to OperationType.SELECT,
            "group2" to ProjectForgeGroup.FINANCE_GROUP,
            "date" to Date.from(Instant.parse("2026-10-05T07:08:09.123Z")),
            "day" to LocalDate.of(2026, 10, 5),
            "amount" to BigDecimal("57120.00"),
            "double" to 0.1,
            "eventDate" to FullCalendarEvent.EventDate(day = LocalDate.of(2026, 12, 24)),
            "null" to null,
        )
        assertFixture("rest-values.json", mapper.writeValueAsString(values))
    }

    @Test
    fun `posted JSON is read as with Jackson 2`() {
        // As next posts it: an empty string, null for primitives, unknown but allowed properties, ids as objects.
        val json = """{"id":4711,"task":{"id":7,"displayName":"Project task"},"location":"","description":"Text",
            |"user":{"id":2,"displayName":"Kai","fullname":"Kai R"},"kost2":{"id":3,"nummernkreis":null},
            |"startTime":"2026-10-05T07:00:00.000Z","stopTime":"2026-10-05T08:30:00.500Z",
            |"timeSavedByAI":"12.5","timeSavedByAIUnit":"HOURS","timeSavingsByAIEnabled":null,
            |"tags":["b","a"],"acceptance":{"proposedByName":"Manager","mayAccept":true}}""".trimMargin()
        val ts = mapper.readValue(json, Timesheet::class.java)
        assertEquals(4711L, ts.id)
        assertEquals("", ts.location)
        assertEquals(false, ts.timeSavingsByAIEnabled)
        assertEquals(TimesheetDO.TimeSavedByAIUnit.HOURS, ts.timeSavedByAIUnit)
        assertEquals("Manager", ts.acceptance?.proposedByName)
        assertFixture("rest-timesheet-posted-reread.json", mapper.writeValueAsString(ts))
    }

    @Test
    fun `passkey options as with webauthn4j 0_30`() {
        // Written by Jackson 2 and webauthn4j's own types (GET /rs/webauthn/register of ProjectForge 9.2.21):
        assertEquals(
            """[{"type":"public-key","alg":-7},{"type":"public-key","alg":-257}]""",
            mapper.writeValueAsString(
                arrayOf(WebAuthnCredentialParameters("public-key", -7), WebAuthnCredentialParameters("public-key", -257))
            ),
        )
        assertEquals(
            """{"requireResidentKey":false,"userVerification":"preferred"}""",
            mapper.writeValueAsString(WebAuthnAuthenticatorSelection(requireResidentKey = false, userVerification = "preferred")),
        )
    }

    private fun fixture(name: String): String =
        RestJsonWireFormatTest::class.java.getResourceAsStream("/jackson2-fixtures/$name")!!
            .use { it.readBytes().toString(Charsets.UTF_8) }

    private fun assertFixture(name: String, actual: String) {
        assertEquals(fixture(name), actual, "Format of $name changed.")
    }
}
