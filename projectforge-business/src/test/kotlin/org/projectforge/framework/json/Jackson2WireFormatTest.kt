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

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.projectforge.business.chat.ChatAttachment
import org.projectforge.business.chat.ChatLinkPreview
import org.projectforge.business.fibu.AuftragForecastType
import org.projectforge.business.fibu.AuftragsPositionsArt
import org.projectforge.business.fibu.AuftragsStatus
import org.projectforge.business.fibu.orderbooksnapshots.Order
import org.projectforge.business.fibu.orderbooksnapshots.OrderPosition
import org.projectforge.business.fibu.orderbooksnapshots.PaymentSchedule
import org.projectforge.business.poll.PollAnswer
import org.projectforge.business.poll.PollJson
import org.projectforge.business.poll.PollOption
import org.projectforge.business.poll.PollQuestion
import org.projectforge.business.poll.PollQuestionType
import org.projectforge.business.test.AbstractTestBase
import org.projectforge.business.user.ProjectForgeGroup
import org.projectforge.business.user.UserPrefDao
import org.projectforge.business.vacation.model.VacationDO
import org.projectforge.framework.access.OperationType
import org.projectforge.framework.persistence.api.MagicFilter
import org.projectforge.framework.persistence.api.MagicFilterEntry
import org.projectforge.framework.persistence.api.SortOrder
import org.projectforge.framework.persistence.api.SortProperty
import org.projectforge.framework.time.PFDay
import java.math.BigDecimal
import java.sql.Timestamp
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.util.Date

/**
 * JSON that ProjectForge has stored (user prefs, order book snapshots, polls, chat messages) must stay readable,
 * and what it writes must stay the same, whatever Jackson version runs underneath.
 *
 * The fixtures in `src/test/resources/jackson2-fixtures/` were written by Jackson 2.21 (ProjectForge 9.2.21) and
 * must never be regenerated: a difference here is a change of the stored or transferred format. They cover the
 * defaults that Jackson 3 changed (property order, enums by name instead of `toString()`, dates, `null` for
 * primitives, final fields, collection getters as setters, unknown properties), see `dev-docs/major-upgrades.md`.
 */
class Jackson2WireFormatTest : AbstractTestBase() {
    /** Not a persisted class, but every type and quirk the persisted ones use, in one place. */
    class Sample {
        var operation: OperationType? = null
        var group: ProjectForgeGroup? = null
        var day: LocalDate? = null
        var time: LocalTime? = null
        var pfDay: PFDay? = null
        var date: Date? = null
        var timestamp: Timestamp? = null
        var amount: BigDecimal? = null
        var count: Int = 0
        var flag: Boolean = false
        var isActive: Boolean = false
        var nullable: String? = null
        var text: String? = null
        var map: MutableMap<String, Any?>? = null
        val items: MutableList<String> = mutableListOf()
        val fixed: String = "initial"
    }

    private fun sample() = Sample().apply {
        operation = OperationType.SELECT
        group = ProjectForgeGroup.FINANCE_GROUP
        day = LocalDate.of(2026, 10, 5)
        time = LocalTime.of(8, 15, 30)
        pfDay = PFDay.of(2026, 12, 24)
        date = Date.from(Instant.parse("2026-10-05T07:08:09.123Z"))
        timestamp = Timestamp.from(Instant.parse("2026-10-05T07:08:09.456Z"))
        amount = BigDecimal("1234.50")
        count = 42
        flag = true
        isActive = true
        text = "Umlaute äöü, a slash / and an emoji 😀"
        map = linkedMapOf("zeta" to 1, "alpha" to "a", "list" to listOf(1, 2))
        items.add("first")
    }

    @Test
    fun `JsonUtils writes and reads the Jackson 2 format`() {
        val json = JsonUtils.toJson(sample())
        assertFixture("jsonutils-sample.json", json)
        val read = JsonUtils.fromJson(fixture("jsonutils-sample.json"), Sample::class.java)!!
        assertEquals(OperationType.SELECT, read.operation)
        assertEquals(ProjectForgeGroup.FINANCE_GROUP, read.group)
        assertEquals(LocalDate.of(2026, 10, 5), read.day)
        assertEquals(BigDecimal("1234.50"), read.amount)
        assertEquals(listOf("first"), read.items, "Collection getters are used as setters.")
        // Written again after reading: java.util.Date moves by the offset of the user's time zone, because
        // UtilDateDeserializer reads the "Z" time in that zone (a quirk of ProjectForge, not of Jackson).
        assertFixture("jsonutils-sample-reread.json", JsonUtils.toJson(read))
        assertFixture("jsonutils-sample-ignore-null.json", JsonUtils.toJson(sample(), ignoreNullableProps = true))
    }

    @Test
    fun `JsonUtils reads old JSON leniently as Jackson 2 did`() {
        // null for primitives, a final field, an enum by its name:
        val read = JsonUtils.fromJson(
            """{"count":null,"flag":null,"fixed":"stored","operation":"UPDATE","group":"FINANCE_GROUP"}""",
            Sample::class.java,
        )!!
        assertEquals(0, read.count)
        assertEquals(false, read.flag)
        assertEquals("stored", read.fixed, "Final fields are set.")
        assertEquals(OperationType.UPDATE, read.operation)
        assertEquals(ProjectForgeGroup.FINANCE_GROUP, read.group)
        // Trailing tokens are ignored:
        assertEquals(7, JsonUtils.fromJson("""{"count":7} {"count":8}""", Sample::class.java)!!.count)
        // Unknown properties fail unless asked otherwise:
        assertThrows(Exception::class.java) {
            JsonUtils.fromJson("""{"unknown":1}""", Sample::class.java)
        }
        assertEquals(3, JsonUtils.fromJson("""{"unknown":1,"count":3}""", Sample::class.java, false)!!.count)
    }

    @Test
    fun `order book snapshot`() {
        val order = Order().apply {
            id = 4711
            nummer = 815
            lastUpdate = Date.from(Instant.parse("2026-09-30T22:00:00Z"))
            angebotsDatum = LocalDate.of(2026, 1, 15)
            status = AuftragsStatus.BEAUFTRAGT
            kundeId = 12
            kundeText = "ACME"
            titel = "Order title"
            forecastType = AuftragForecastType.FOLLOWING_MONTH
            probabilityOfOccurrence = 80
            netSum = BigDecimal("10000.00")
            invoicedSum = BigDecimal("2500.5")
            isVollstaendigFakturiert = true
            positionen = listOf(OrderPosition().apply {
                id = 1
                number = 1
                art = AuftragsPositionsArt.WARTUNG
                status = AuftragsStatus.BEAUFTRAGT
                netSum = BigDecimal("10000.00")
                periodOfPerformanceBegin = LocalDate.of(2026, 2, 1)
            })
            paymentSchedules = listOf(PaymentSchedule().apply {
                id = 2
                number = 1
                scheduleDate = LocalDate.of(2026, 6, 30)
                amount = BigDecimal("5000")
                reached = true
            })
        }
        // As OrderbookSnapshotsService.serialize writes it:
        val json = JsonUtils.toJson(listOf(order), ignoreNullableProps = true)
        assertFixture("orderbook-snapshot.json", json)
        val read = JsonUtils.fromJson(fixture("orderbook-snapshot.json"), Array<Order>::class.java)!!.single()
        assertEquals(AuftragsStatus.BEAUFTRAGT, read.status)
        assertEquals(BigDecimal("2500.5"), read.invoicedSum)
        assertEquals(true, read.isVollstaendigFakturiert)
        assertEquals(LocalDate.of(2026, 6, 30), read.paymentSchedules!!.single().scheduleDate)
        assertFixture("orderbook-snapshot-reread.json", JsonUtils.toJson(listOf(read), ignoreNullableProps = true))
    }

    @Test
    fun `poll questions and answers`() {
        val questions = listOf(
            PollQuestion("q1", "Which?", PollQuestionType.MULTIPLE_CHOICE, mutableListOf(PollOption("o1", "A"))),
            PollQuestion("q2", "Why?"),
        )
        assertFixture("poll-questions.json", PollJson.toJson(questions))
        val read = PollJson.questions(fixture("poll-questions.json"))
        assertEquals(PollQuestionType.MULTIPLE_CHOICE, read[0].type)
        assertEquals("A", read[0].options.single().text)
        assertFixture("poll-answers.json", PollJson.toJson(listOf(PollAnswer("q1", null, mutableListOf("o1")))))
        assertEquals(listOf("o1"), PollJson.answers(fixture("poll-answers.json")).single().optionUids)
    }

    @Test
    fun `chat attachments and link preview`() {
        val attachments = listOf(ChatAttachment(3, "file-id", "image.png", 1024, true))
        assertFixture("chat-attachments.json", JsonUtils.toJson(attachments))
        val read = JsonUtils.fromJson(fixture("chat-attachments.json"), Array<ChatAttachment>::class.java, false)!!
        assertEquals(1024, read.single().size)
        val preview = ChatLinkPreview("https://example.org/a/b", "Title", imageWidth = 640, dismissed = false)
        assertFixture("chat-link-preview.json", JsonUtils.toJson(preview))
        assertEquals(
            "https://example.org/a/b",
            JsonUtils.fromJson(fixture("chat-link-preview.json"), ChatLinkPreview::class.java, false)!!.url,
        )
    }

    @Test
    fun `user prefs write and read the Jackson 2 format`() {
        // Without LocalTime, PFDay and Timestamp: the mapper of the user prefs has no (de)serializer for them.
        val json = UserPrefDao.serialize(sample().apply { time = null; pfDay = null; timestamp = null }, compressBigContent = false)
        assertFixture("userpref-sample.json", json)
        val read = UserPrefDao.fromJson(fixture("userpref-sample.json"), Sample::class.java)!!
        assertEquals(OperationType.SELECT, read.operation)
        assertEquals(42, read.count)
        assertFixture("userpref-sample-reread.json", UserPrefDao.serialize(read, compressBigContent = false))

        val vacation = JsonTestUtils().vacation
        assertFixture("userpref-vacation.json", UserPrefDao.serialize(vacation, compressBigContent = false))
        assertEquals(102, UserPrefDao.fromJson(fixture("userpref-vacation.json"), VacationDO::class.java)!!.manager?.id)
    }

    @Test
    fun `user prefs read old JSON leniently as Jackson 2 did`() {
        val read = UserPrefDao.fromJson(
            """{"count":null,"flag":null,"fixed":"stored","unknown":{"a":1},"operation":"DELETE"}""",
            Sample::class.java,
        )!!
        assertEquals(0, read.count)
        assertEquals(false, read.flag)
        assertEquals("stored", read.fixed, "Final fields are set.")
        assertEquals(OperationType.DELETE, read.operation)
    }

    @Test
    fun `magic filter as list filter pref`() {
        val filter = MagicFilter(
            entries = mutableListOf(
                MagicFilterEntry("status").apply { value = MagicFilterEntry.Value(values = arrayOf("OPEN", "CLOSED")) },
                MagicFilterEntry("date").apply { value = MagicFilterEntry.Value(fromValue = "2026-01-01", toValue = "2026-12-31") },
            ),
            searchString = "hurzel",
        ).apply {
            sortProperties.add(SortProperty("date", SortOrder.DESCENDING))
            extended["showOnlyMine"] = true
        }
        val json = UserPrefDao.serialize(filter, compressBigContent = false)
        assertFixture("userpref-magicfilter.json", json)
        val read = UserPrefDao.fromJson(fixture("userpref-magicfilter.json"), MagicFilter::class.java)!!
        assertEquals(json, UserPrefDao.serialize(read, compressBigContent = false))
        // The fingerprint is built from the serialized entries (cache key of the paged id lists):
        assertFixture("magicfilter-fingerprint.txt", read.resultFingerprint)
    }

    private fun fixture(name: String): String =
        Jackson2WireFormatTest::class.java.getResourceAsStream("/jackson2-fixtures/$name")!!
            .use { it.readBytes().toString(Charsets.UTF_8) }

    private fun assertFixture(name: String, actual: String) {
        assertEquals(fixture(name), actual, "Format of $name changed.")
    }
}
