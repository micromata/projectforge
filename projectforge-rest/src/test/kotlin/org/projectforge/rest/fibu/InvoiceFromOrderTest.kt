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

package org.projectforge.rest.fibu

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.projectforge.business.fibu.AuftragDO
import org.projectforge.business.fibu.AuftragsPositionDO
import org.projectforge.business.fibu.AuftragsStatus
import org.projectforge.business.fibu.OrderPositionInfo
import org.projectforge.business.fibu.PaymentScheduleDO
import org.projectforge.business.fibu.PeriodOfPerformanceType
import org.projectforge.rest.core.NewEntryPresetException
import org.projectforge.rest.dto.Kost1
import org.projectforge.rest.dto.Kost2
import org.projectforge.rest.dto.KostZuweisung
import org.projectforge.rest.dto.Rechnung
import org.projectforge.rest.dto.RechnungsPosition
import java.math.BigDecimal
import java.time.LocalDate

/**
 * The invoice built from an order ("create invoice" of the order book), without a Spring context: its positions
 * ([OutgoingInvoiceEntityRest.buildInvoicePositionsFromOrder]), its buyer reference
 * ([OutgoingInvoiceEntityRest.customerOrderNumberOf]) and what the template gives it
 * ([OutgoingInvoiceEntityRest.applyInvoiceTemplate]). Access and the whole preset: [InvoiceFromOrderAccessTest].
 */
class InvoiceFromOrderTest {
    private val vat = BigDecimal("0.19")

    @Test
    fun `without a payment schedule a position is invoiced with the rest not invoiced yet`() {
        val order = order(position(1, "Development"), position(2, "Operations"))
        val result = build(order, listOf(info(1, notYetInvoiced = "1000"), info(2, notYetInvoiced = "250.50")))
        assertEquals(listOf("Development", "Operations"), result.map { it.text })
        assertEquals(listOf(BigDecimal("1000"), BigDecimal("250.50")), result.map { it.einzelNetto })
        result.forEach {
            assertEquals(BigDecimal.ONE, it.menge)
            assertEquals(vat, it.vat)
            assertEquals(ORDER_ID, it.auftragsPosition?.auftragId)
            assertEquals(4711, it.auftragsPosition?.auftragNummer)
            assertEquals(PeriodOfPerformanceType.SEEABOVE, it.periodOfPerformanceType)
        }
        assertEquals(listOf(101L, 102L), result.map { it.auftragsPosition?.id })
    }

    @Test
    fun `reached payment schedule entries give the amount and their comments the text`() {
        val order = order(position(1, "Development"))
        val schedules = listOf(
            schedule(1, "300", reached = true, comment = "Milestone 1"),
            schedule(1, "200", reached = true, comment = "Milestone 2"),
            // Not reached yet, so not to be invoiced yet.
            schedule(1, "500", reached = false, comment = "Milestone 3"),
            // Invoiced already.
            schedule(1, "100", reached = true, comment = "Milestone 0", invoiced = true),
        )
        val result = build(order, listOf(info(1, notYetInvoiced = "1000")), schedules)
        assertEquals(BigDecimal("500"), result.single().einzelNetto)
        assertEquals("Development\nMilestone 1\nMilestone 2", result.single().text)
    }

    @Test
    fun `a payment schedule entry not reached yet leaves the rest of the position`() {
        val order = order(position(1, "Development"))
        val result = build(
            order,
            listOf(info(1, notYetInvoiced = "800")),
            listOf(schedule(1, "500", reached = false, comment = "Later")),
        )
        assertEquals(BigDecimal("800"), result.single().einzelNetto)
        assertEquals("Development", result.single().text)
    }

    @Test
    fun `an old payment schedule entry without position becomes a position of its own without link`() {
        val order = order(position(1, "Development"), position(2, "Operations"))
        val result = build(
            order,
            listOf(info(1, notYetInvoiced = "0"), info(2, notYetInvoiced = "100")),
            listOf(schedule(null, "400", reached = true, comment = "Down payment")),
        )
        assertEquals(listOf("Operations", "Down payment"), result.map { it.text })
        assertEquals(listOf(BigDecimal("100"), BigDecimal("400")), result.map { it.einzelNetto })
        assertNull(result[1].auftragsPosition)
        // Only with the whole order: a single position doesn't take it.
        val single = build(order, listOf(info(2, notYetInvoiced = "100")), positionId = 102L,
            schedules = listOf(schedule(null, "400", reached = true, comment = "Down payment")))
        assertEquals(listOf("Operations"), single.map { it.text })
    }

    @Test
    fun `the positions are numbered 1 to n, not all left at 0`() {
        // The form and the recalculation tell the positions of an unsaved invoice apart by their number:
        // with all of them at 0, every position showed the sums of the last one.
        val order = order(position(1, "A"), position(2, "B"), position(3, "C"), position(4, "D"))
        val infos = listOf(
            info(1, notYetInvoiced = "0"),
            info(2, notYetInvoiced = "200"),
            info(3, notYetInvoiced = "300"),
            info(4, notYetInvoiced = "400"),
        )
        val all = build(order, infos, listOf(schedule(null, "50", reached = true, comment = "Old entry")))
        assertEquals(listOf("B", "C", "D", "Old entry"), all.map { it.text })
        assertEquals(listOf<Short>(1, 2, 3, 4), all.map { it.number })
        val none = build(order, infos.map { info(it.number!!, notYetInvoiced = "0") })
        assertEquals(listOf<Short>(1, 2, 3, 4), none.map { it.number })
        // A single position is the first of its invoice, whatever its number in the order.
        assertEquals(listOf<Short>(1), build(order, infos, positionId = 103L).map { it.number })
    }

    @Test
    fun `fully invoiced, lost and deleted positions are no candidates`() {
        val order = order(
            position(1, "Done"),
            position(2, "Flagged").also { it.vollstaendigFakturiert = true },
            position(3, "Rejected", status = AuftragsStatus.ABGELEHNT),
            position(4, "Deleted").also { it.deleted = true },
            position(5, "Open"),
        )
        val infos = listOf(
            info(1, notYetInvoiced = "10").also {
                it.status = AuftragsStatus.ABGESCHLOSSEN
                it.vollstaendigFakturiert = true
            },
            info(2, notYetInvoiced = "10"),
            info(3, notYetInvoiced = "10", status = AuftragsStatus.ABGELEHNT),
            info(4, notYetInvoiced = "10"),
            info(5, notYetInvoiced = "10"),
        )
        assertEquals(listOf("Open"), build(order, infos).map { it.text })
        listOf(101L, 102L, 103L).forEach { id ->
            val ex = assertThrows<NewEntryPresetException> { build(order, infos, positionId = id) }
            assertEquals(OutgoingInvoiceEntityRest.ERROR_POSITION_NOT_OPEN, ex.i18nKey)
        }
    }

    @Test
    fun `the whole order leaves out positions without amount, unless none has one`() {
        val order = order(position(1, "A"), position(2, "B"))
        assertEquals(
            listOf("B"),
            build(order, listOf(info(1, notYetInvoiced = "0"), info(2, notYetInvoiced = "5"))).map { it.text },
        )
        val none = build(order, listOf(info(1, notYetInvoiced = "0"), info(2, notYetInvoiced = "0")))
        assertEquals(listOf("A", "B"), none.map { it.text })
        assertTrue(none.all { it.einzelNetto == null }, "All candidates, without an amount.")
    }

    @Test
    fun `an order without any candidate has nothing to invoice`() {
        val order = order(position(1, "Rejected", status = AuftragsStatus.ABGELEHNT))
        val ex = assertThrows<NewEntryPresetException> {
            build(order, listOf(info(1, notYetInvoiced = "0", status = AuftragsStatus.ABGELEHNT)))
        }
        assertEquals(OutgoingInvoiceEntityRest.ERROR_NOTHING_TO_INVOICE, ex.i18nKey)
    }

    @Test
    fun `a single position, and a position of another order`() {
        val order = order(position(1, "A"), position(2, "B"))
        val infos = listOf(info(1, notYetInvoiced = "1"), info(2, notYetInvoiced = "0"))
        val single = build(order, infos, positionId = 102L)
        assertEquals(listOf("B"), single.map { it.text })
        assertNull(single.single().einzelNetto, "Nothing left, but asked for: without an amount.")
        val ex = assertThrows<NewEntryPresetException> { build(order, infos, positionId = 999L) }
        assertEquals(OutgoingInvoiceEntityRest.ERROR_POSITION_NOT_IN_ORDER, ex.i18nKey)
    }

    @Test
    fun `the period of performance only of a position that has one of its own`() {
        val own = position(1, "Own").also {
            it.periodOfPerformanceType = PeriodOfPerformanceType.OWN
            it.periodOfPerformanceBegin = LocalDate.of(2026, 1, 1)
            it.periodOfPerformanceEnd = LocalDate.of(2026, 3, 31)
        }
        val seeAbove = position(2, "Order's").also {
            it.periodOfPerformanceType = PeriodOfPerformanceType.SEEABOVE
            it.periodOfPerformanceBegin = LocalDate.of(2025, 1, 1)
        }
        val result = build(order(own, seeAbove), listOf(info(1, "1"), info(2, "1")))
        assertEquals(PeriodOfPerformanceType.OWN, result[0].periodOfPerformanceType)
        assertEquals(LocalDate.of(2026, 1, 1), result[0].periodOfPerformanceBegin)
        assertEquals(LocalDate.of(2026, 3, 31), result[0].periodOfPerformanceEnd)
        assertEquals(PeriodOfPerformanceType.SEEABOVE, result[1].periodOfPerformanceType)
        assertNull(result[1].periodOfPerformanceBegin)
    }

    @Test
    fun `the customer order number of the positions has priority, different ones are refused`() {
        val order = order().also { it.customerOrderNumber = "PO-ORDER" }
        val withOwn = position(1, "A").also { it.customerOrderNumber = "PO-1" }
        val without = position(2, "B")
        assertEquals("PO-1", OutgoingInvoiceEntityRest.customerOrderNumberOf(order, listOf(withOwn)))
        assertEquals("PO-ORDER", OutgoingInvoiceEntityRest.customerOrderNumberOf(order, listOf(without)))
        assertEquals("PO-ORDER", OutgoingInvoiceEntityRest.customerOrderNumberOf(order, emptyList()))
        val same = position(3, "C").also { it.customerOrderNumber = " PO-1 " }
        assertEquals("PO-1", OutgoingInvoiceEntityRest.customerOrderNumberOf(order, listOf(withOwn, same)))
        val ex = assertThrows<NewEntryPresetException> {
            OutgoingInvoiceEntityRest.customerOrderNumberOf(order, listOf(withOwn, without))
        }
        assertEquals(OutgoingInvoiceEntityRest.ERROR_DIFFERENT_ORDER_NUMBERS, ex.i18nKey)
    }

    @Test
    fun `a template has to be of the customer and the project of the order`() {
        val match = OutgoingInvoiceEntityRest::templateMatchesOrder
        assertTrue(match(1L, listOf(10L, 10L), 1L, 10L), "Same customer, cost units of the project.")
        assertTrue(match(1L, emptyList(), 1L, 10L), "No cost assignments at all.")
        assertFalse(match(2L, listOf(10L), 1L, 10L), "Another customer.")
        assertFalse(match(1L, listOf(10L, 11L), 1L, 10L), "A cost unit of another project.")
        assertFalse(match(1L, listOf(null), 1L, 10L), "A cost unit unknown to the cache.")
        assertTrue(match(1L, listOf(11L), 1L, null), "No project at the order: the customer decides.")
        assertTrue(match(null, listOf(10L), null, 10L), "No customer at the order: the project decides.")
        assertFalse(match(1L, listOf(10L), null, null), "Neither customer nor project: no template.")
        assertFalse(match(null, emptyList(), null, null), "Neither customer nor project: no template.")
    }

    @Test
    fun `the template gives payment terms and account`() {
        val template = Rechnung(
            nummer = 815,
            datum = LocalDate.of(2026, 1, 10),
            faelligkeit = LocalDate.of(2026, 2, 9),
            discountMaturity = LocalDate.of(2026, 1, 20),
            discountPercent = BigDecimal("2"),
            konto = org.projectforge.rest.dto.Konto().also { it.id = 7L },
        ).also { it.id = 99L }
        val dto = Rechnung()
        OutgoingInvoiceEntityRest.applyInvoiceTemplate(dto, template, TODAY)
        assertEquals(30, dto.zahlungsZielInTagen)
        assertEquals(TODAY.plusDays(30), dto.faelligkeit)
        assertEquals(10, dto.discountZahlungsZielInTagen)
        assertEquals(TODAY.plusDays(10), dto.discountMaturity)
        assertEquals(BigDecimal("2"), dto.discountPercent)
        assertEquals(7L, dto.konto?.id)
        assertEquals(815, dto.presetTemplate?.nummer)
        assertEquals(99L, dto.presetTemplate?.id)
    }

    @Test
    fun `the shares of the template position of the same order position are scaled to the new amount`() {
        val template = Rechnung().also {
            it.positionen = mutableListOf(
                invoicePosition(101L, null, assignment(1, 11, "300"), assignment(2, 12, "100")),
                invoicePosition(102L, null, assignment(3, 13, "50")),
            )
        }
        val dto = Rechnung().also {
            it.positionen = mutableListOf(invoicePosition(101L, "1000.01"))
        }
        OutgoingInvoiceEntityRest.applyInvoiceTemplate(dto, template, TODAY)
        val assignments = dto.positionen!!.single().kostZuweisungen!!
        assertEquals(listOf(1L, 2L), assignments.map { it.kost1?.id })
        assertEquals(listOf(11L, 12L), assignments.map { it.kost2?.id })
        assertEquals(listOf(BigDecimal("750.01"), BigDecimal("250.00")), assignments.map { it.netto })
        assertEquals(listOf<Short>(0, 1), assignments.map { it.index })
    }

    @Test
    fun `one pair of cost units of the template goes with the full amount, several don't`() {
        val onePair = Rechnung().also {
            it.positionen = mutableListOf(
                invoicePosition(201L, null, assignment(1, 11, "300")),
                invoicePosition(202L, null, assignment(1, 11, "100")),
            )
        }
        val dto = Rechnung().also {
            it.positionen = mutableListOf(invoicePosition(101L, "80"), invoicePosition(null, null))
        }
        OutgoingInvoiceEntityRest.applyInvoiceTemplate(dto, onePair, TODAY)
        assertEquals(BigDecimal("80"), dto.positionen!![0].kostZuweisungen!!.single().netto)
        val withoutAmount = dto.positionen!![1].kostZuweisungen!!.single()
        assertEquals(11L, withoutAmount.kost2?.id)
        assertNull(withoutAmount.netto)

        val severalPairs = Rechnung().also {
            it.positionen = mutableListOf(
                invoicePosition(201L, null, assignment(1, 11, "300")),
                invoicePosition(202L, null, assignment(2, 12, "100")),
            )
        }
        val other = Rechnung().also { it.positionen = mutableListOf(invoicePosition(101L, "80")) }
        OutgoingInvoiceEntityRest.applyInvoiceTemplate(other, severalPairs, TODAY)
        assertNull(other.positionen!!.single().kostZuweisungen)
        // And none without a project of the order to check the cost units against.
        val noProject = Rechnung().also { it.positionen = mutableListOf(invoicePosition(101L, "80")) }
        OutgoingInvoiceEntityRest.applyInvoiceTemplate(noProject, onePair, TODAY, copyCostAssignments = false)
        assertNull(noProject.positionen!!.single().kostZuweisungen)
    }

    private fun build(
        order: AuftragDO,
        infos: List<OrderPositionInfo>,
        schedules: List<PaymentScheduleDO> = emptyList(),
        positionId: Long? = null,
    ) = OutgoingInvoiceEntityRest.buildInvoicePositionsFromOrder(order, infos, schedules, positionId, vat)

    private fun order(vararg positions: AuftragsPositionDO) = AuftragDO().also { order ->
        order.id = ORDER_ID
        order.nummer = 4711
        order.status = AuftragsStatus.BEAUFTRAGT
        order.positionen = positions.toMutableList()
    }

    private fun position(number: Short, titel: String, status: AuftragsStatus = AuftragsStatus.BEAUFTRAGT) =
        AuftragsPositionDO().also {
            it.id = 100L + number
            it.number = number
            it.titel = titel
            it.status = status
        }

    private fun info(number: Short, notYetInvoiced: String, status: AuftragsStatus = AuftragsStatus.BEAUFTRAGT) =
        OrderPositionInfo().also {
            it.id = 100L + number
            it.number = number
            it.status = status
            it.notYetInvoiced = BigDecimal(notYetInvoiced)
        }

    private fun schedule(
        positionNumber: Short?,
        amount: String,
        reached: Boolean,
        comment: String,
        invoiced: Boolean = false,
    ) = PaymentScheduleDO().also {
        it.positionNumber = positionNumber
        it.amount = BigDecimal(amount)
        it.reached = reached
        it.comment = comment
        it.vollstaendigFakturiert = invoiced
    }

    private fun invoicePosition(orderPositionId: Long?, amount: String?, vararg assignments: KostZuweisung) =
        RechnungsPosition(
            menge = BigDecimal.ONE,
            einzelNetto = amount?.let { BigDecimal(it) },
            auftragsPosition = orderPositionId?.let { RechnungsPosition.OrderPositionRef(id = it) },
        ).also { if (assignments.isNotEmpty()) it.kostZuweisungen = assignments.toMutableList() }

    private fun assignment(kost1Id: Long, kost2Id: Long, netto: String) =
        KostZuweisung(netto = BigDecimal(netto), kost1 = Kost1(id = kost1Id), kost2 = Kost2(id = kost2Id))

    companion object {
        private const val ORDER_ID = 42L
        private val TODAY = LocalDate.of(2026, 12, 7)
    }
}
