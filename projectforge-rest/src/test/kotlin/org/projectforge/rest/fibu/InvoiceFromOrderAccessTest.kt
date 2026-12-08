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
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.projectforge.business.fibu.AuftragDO
import org.projectforge.business.fibu.AuftragDao
import org.projectforge.business.fibu.AuftragsCache
import org.projectforge.business.fibu.AuftragsPositionDO
import org.projectforge.business.fibu.AuftragsStatus
import org.projectforge.business.fibu.KundeDO
import org.projectforge.business.fibu.KundeDao
import org.projectforge.business.fibu.ProjektDO
import org.projectforge.business.fibu.RechnungDO
import org.projectforge.business.fibu.RechnungDao
import org.projectforge.business.fibu.RechnungStatus
import org.projectforge.business.fibu.RechnungTyp
import org.projectforge.business.fibu.RechnungsPositionDO
import org.projectforge.business.fibu.kost.Kost1DO
import org.projectforge.business.fibu.kost.Kost1Dao
import org.projectforge.business.fibu.kost.KostCache
import org.projectforge.business.fibu.kost.KostZuweisungDO
import org.projectforge.business.fibu.kost.KundeCache
import org.projectforge.business.fibu.kost.ProjektCache
import org.projectforge.business.test.AbstractTestBase
import org.projectforge.framework.access.AccessException
import org.projectforge.framework.i18n.translateMsg
import org.projectforge.rest.dto.Rechnung
import org.projectforge.ui.ResponseAction
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpStatus
import org.springframework.mock.web.MockHttpServletRequest
import java.math.BigDecimal
import java.time.LocalDate

/**
 * "Create invoice" of an order through `GET /rs/outgoingInvoice/newEntry?order=…`
 * ([OutgoingInvoiceEntityRest.newBaseDTO]): refused for a user without the invoice right, built for the finance
 * staff, with the template of the project; and the flag of the order form that offers it.
 */
class InvoiceFromOrderAccessTest : AbstractTestBase() {
    @Autowired
    private lateinit var outgoingInvoiceEntityRest: OutgoingInvoiceEntityRest

    @Autowired
    private lateinit var orderEntityRest: OrderEntityRest

    @Autowired
    private lateinit var auftragDao: AuftragDao

    @Autowired
    private lateinit var auftragsCache: AuftragsCache

    @Autowired
    private lateinit var rechnungDao: RechnungDao

    @Autowired
    private lateinit var kundeDao: KundeDao

    @Autowired
    private lateinit var kost1Dao: Kost1Dao

    @Autowired
    private lateinit var kostCache: KostCache

    @Autowired
    private lateinit var kundeCache: KundeCache

    @Autowired
    private lateinit var projektCache: ProjektCache

    @Test
    fun `a user without the invoice right gets no preset and no button`() {
        val fixture = createFixture(81L, 71)
        logon(TEST_USER)
        assertThrows<AccessException> { outgoingInvoiceEntityRest.getNewEntry(request(fixture.order.id)) }
        assertFalse(orderEntityRest.transformFromDB(fixture.order, editMode = true).invoiceInsertAccess)
    }

    @Test
    fun `the finance staff gets the invoice of a position, with the template of the project`() {
        val fixture = createFixture(82L, 72)
        logon(TEST_FINANCE_USER)
        assertTrue(orderEntityRest.transformFromDB(fixture.order, editMode = true).invoiceInsertAccess)

        val position = fixture.order.positionen!!.first()
        val invoice = preset(request(fixture.order.id, orderPosition = position.id))
        assertEquals(fixture.order.titel, invoice.betreff)
        assertEquals(fixture.kunde.id, invoice.customer?.id)
        assertEquals(fixture.projekt.id, invoice.project?.id)
        assertEquals("PO-1", invoice.customerOrderNumber, "The number of the position.")
        val invoicePosition = invoice.positionen!!.single()
        assertEquals(position.id, invoicePosition.auftragsPosition?.id)
        assertEquals("Development", invoicePosition.text)
        assertEquals(0, BigDecimal("1000").compareTo(invoicePosition.einzelNetto))
        // The template: the invoice of the project written before.
        assertEquals(fixture.template.id, invoice.presetTemplate?.id)
        assertEquals(30, invoice.zahlungsZielInTagen)
        assertEquals(LocalDate.now().plusDays(30), invoice.faelligkeit)
        val assignment = invoicePosition.kostZuweisungen!!.single()
        assertEquals(fixture.kost2Id, assignment.kost2?.id)
        assertEquals(0, BigDecimal("1000").compareTo(assignment.netto))

        // Without template on request.
        val without = preset(request(fixture.order.id, orderPosition = position.id, template = "none"))
        assertEquals(null, without.presetTemplate)
        assertEquals(null, without.positionen!!.single().kostZuweisungen)
    }

    @Test
    fun `refused presets answer 406`() {
        val fixture = createFixture(83L, 73)
        val other = createFixture(84L, 74)
        logon(TEST_FINANCE_USER)
        // The two positions have different customer order numbers.
        assertRefused(request(fixture.order.id), OutgoingInvoiceEntityRest.ERROR_DIFFERENT_ORDER_NUMBERS)
        // A position of another order.
        assertRefused(
            request(fixture.order.id, orderPosition = other.order.positionen!!.first().id),
            OutgoingInvoiceEntityRest.ERROR_POSITION_NOT_IN_ORDER,
        )
        // An invoice of another customer and project as template.
        assertRefused(
            request(
                fixture.order.id,
                orderPosition = fixture.order.positionen!!.first().id,
                template = other.template.nummer.toString(),
            ),
            OutgoingInvoiceEntityRest.ERROR_TEMPLATE_MISMATCH,
        )
    }

    @Test
    fun `the template check answers instead of refusing the preset`() {
        val fixture = createFixture(85L, 75)
        val other = createFixture(86L, 76)
        logon(TEST_USER)
        assertThrows<AccessException> {
            outgoingInvoiceEntityRest.checkTemplate(fixture.order.id.toString(), fixture.template.nummer.toString())
        }
        logon(TEST_FINANCE_USER)
        val orderId = fixture.order.id.toString()
        val valid = outgoingInvoiceEntityRest.checkTemplate(orderId, fixture.template.nummer.toString())
        assertTrue(valid.valid)
        assertEquals(null, valid.message)
        // An invoice of another customer and project.
        val mismatch = outgoingInvoiceEntityRest.checkTemplate(orderId, other.template.nummer.toString())
        assertFalse(mismatch.valid)
        assertEquals(
            translateMsg(OutgoingInvoiceEntityRest.ERROR_TEMPLATE_MISMATCH, other.template.nummer.toString()),
            mismatch.message,
        )
        // No invoice of this number.
        val unknown = outgoingInvoiceEntityRest.checkTemplate(orderId, "2147480000")
        assertFalse(unknown.valid)
        assertEquals(translateMsg(OutgoingInvoiceEntityRest.ERROR_TEMPLATE_NOT_FOUND, "2147480000"), unknown.message)
    }

    private fun preset(request: MockHttpServletRequest): Rechnung {
        val response = outgoingInvoiceEntityRest.getNewEntry(request)
        assertEquals(HttpStatus.OK, response.statusCode, "${response.body}")
        return response.body as Rechnung
    }

    private fun assertRefused(request: MockHttpServletRequest, i18nKey: String) {
        val response = outgoingInvoiceEntityRest.getNewEntry(request)
        assertEquals(HttpStatus.NOT_ACCEPTABLE, response.statusCode)
        assertEquals(i18nKey, (response.body as ResponseAction).validationErrors!!.single().messageId)
    }

    private fun request(orderId: Long?, orderPosition: Long? = null, template: String? = null) =
        MockHttpServletRequest().also { request ->
            request.setParameter(OutgoingInvoiceEntityRest.PARAM_ORDER, orderId.toString())
            orderPosition?.let { request.setParameter(OutgoingInvoiceEntityRest.PARAM_ORDER_POSITION, it.toString()) }
            template?.let { request.setParameter(OutgoingInvoiceEntityRest.PARAM_TEMPLATE, it) }
        }

    private class Fixture(
        val kunde: KundeDO,
        val projekt: ProjektDO,
        val order: AuftragDO,
        val template: RechnungDO,
        val kost2Id: Long,
    )

    /**
     * A customer with a project and its cost unit, an order of two commissioned positions with different
     * customer order numbers, and an invoice of the project (with the cost unit) as template.
     */
    private fun createFixture(kundeNummer: Long, projektNummer: Int): Fixture {
        logon(TEST_FINANCE_USER)
        val (kunde, projekt) = persistenceService.runInTransaction { _ ->
            val kunde = KundeDO().also {
                it.id = kundeNummer
                it.name = "invoice from order $kundeNummer"
                kundeDao.insert(it, checkAccess = false)
            }
            Pair(kunde, initTestDB.addProjekt(kunde, projektNummer, "invoice from order $projektNummer", 1L))
        }
        // The cost unit of the project, as the cache knows it after the reload.
        kostCache.forceReload()
        projektCache.forceReload()
        val kost2 = kostCache.getActiveKost2ForProjekt(projekt.id).single()
        val fixture = persistenceService.runInTransaction { _ ->
            val kost1 = Kost1DO().also {
                it.nummernkreis = 3
                it.bereich = projektNummer
                it.teilbereich = 1
                it.endziffer = 1
                kost1Dao.insert(it, checkAccess = false)
            }
            val order = AuftragDO().also { order ->
                order.nummer = auftragDao.nextNumber
                order.status = AuftragsStatus.BEAUFTRAGT
                order.titel = "Order $projektNummer"
                order.kunde = kunde
                order.projekt = projekt
                order.addPosition(orderPosition("Development", "1000", "PO-1"))
                order.addPosition(orderPosition("Operations", "500", "PO-2"))
                auftragDao.insert(order, checkAccess = false)
            }
            val date = LocalDate.now().minusDays(40)
            val template = RechnungDO().also { invoice ->
                invoice.nummer = rechnungDao.nextNumber
                invoice.typ = RechnungTyp.RECHNUNG
                invoice.kunde = kunde
                invoice.projekt = projekt
                invoice.betreff = "Earlier invoice"
                invoice.datum = date
                invoice.faelligkeit = date.plusDays(30)
                invoice.status = RechnungStatus.GESTELLT
                invoice.addPosition(RechnungsPositionDO().also { pos ->
                    pos.menge = BigDecimal.ONE
                    pos.einzelNetto = BigDecimal("700")
                    pos.addKostZuweisung(KostZuweisungDO().also { assignment ->
                        assignment.kost1 = kost1
                        assignment.kost2 = kost2
                        assignment.netto = BigDecimal("700")
                    })
                })
                rechnungDao.insert(invoice, checkAccess = false)
            }
            Fixture(kunde, projekt, order, template, kost2.id!!)
        }
        kundeCache.forceReload()
        projektCache.forceReload()
        kostCache.forceReload()
        auftragsCache.forceReload()
        return fixture
    }

    private fun orderPosition(titel: String, netto: String, customerOrderNumber: String) =
        AuftragsPositionDO().also { pos ->
            pos.titel = titel
            pos.status = AuftragsStatus.BEAUFTRAGT
            pos.nettoSumme = BigDecimal(netto)
            pos.customerOrderNumber = customerOrderNumber
        }
}
