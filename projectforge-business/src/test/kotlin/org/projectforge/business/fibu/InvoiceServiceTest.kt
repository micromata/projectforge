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

package org.projectforge.business.fibu

import org.apache.poi.xwpf.extractor.XWPFWordExtractor
import org.apache.poi.xwpf.usermodel.XWPFDocument
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test
import org.projectforge.framework.time.DateTimeFormatter
import org.projectforge.framework.time.PFDay.Companion.today
import org.projectforge.business.test.AbstractTestBase
import org.springframework.beans.factory.annotation.Autowired
import java.math.BigDecimal
import java.time.LocalDate
import java.time.Month

class InvoiceServiceTest : AbstractTestBase() {
  @Autowired
  private lateinit var invoiceService: InvoiceService

  @Test
  fun invoiceFilenameEmptyTest() {
    val data = RechnungDO()
    val filename = invoiceService.getInvoiceFilename(data)
    Assertions.assertNotNull(filename)
    Assertions.assertTrue(filename.length < 256)
    Assertions.assertEquals("_" + today().isoString + ".docx", filename)
  }

  @Test
  fun invoiceFilenameStandardTest() {
    val data = RechnungDO()
    data.nummer = 12345
    val kunde = KundeDO()
    kunde.name = "Kunde"
    data.kunde = kunde
    val projekt = ProjektDO()
    projekt.name = "Projekt"
    data.projekt = projekt
    data.betreff = "Betreff"
    val date = LocalDate.of(2017, Month.AUGUST, 4)
    data.datum = date
    val filename = invoiceService.getInvoiceFilename(data)
    Assertions.assertNotNull(filename)
    Assertions.assertTrue(filename.length < 256)
    Assertions.assertEquals("12345_Kunde_Projekt_Betreff_2017-08-04.docx", filename)
  }

  @Test
  fun invoiceFilenameSpecialCharacterTest() {
    val data = RechnungDO()
    data.nummer = 12345
    val kunde = KundeDO()
    kunde.name = "Kunde & Kunde"
    data.kunde = kunde
    val projekt = ProjektDO()
    projekt.name = "Projekt-Titel"
    data.projekt = projekt
    data.betreff = "Betreff/Änderung?"
    val date = LocalDate.of(2017, Month.AUGUST, 4)
    data.datum = date
    logon(TEST_USER)
    val filename = invoiceService.getInvoiceFilename(data)
    Assertions.assertNotNull(filename)
    Assertions.assertTrue(filename.length < 256)
    Assertions.assertEquals("12345_Kunde_Kunde_Projekt-Titel_Betreff_Aenderung_2017-08-04.docx", filename)
  }

  @Test
  fun invoiceFilenameTooLongTest() {
    val data = RechnungDO()
    data.nummer = 12345
    val kunde = KundeDO()
    kunde.name = "Kunde König"
    data.kunde = kunde
    val projekt = ProjektDO()
    projekt.name = "Projekt: $§webapp"
    data.projekt = projekt
    val character = "abc"
    for (i in 1..84) {
      data.betreff = (if (data.betreff != null) data.betreff else "") + character
    }
    val filename = invoiceService.getInvoiceFilename(data)
    Assertions.assertNotNull(filename)
    Assertions.assertTrue(filename.length < 256)
    Assertions.assertEquals(
      "12345_Kunde_Koenig_Projekt_webapp_abcabcabcabcabcabcabcabcabcabcabcabcabcabcabcabcabcabcabcabcabc....docx",
      filename, "Assertions.equals is dependent from property projectforge.domain!"
    )
  }

  @Test
  fun extractSharedVatTest() {
    Assertions.assertNull(invoiceService.extractSharedVat(createInvoice(null)))
    Assertions.assertNull(invoiceService.extractSharedVat(createInvoice(null, null)))
    Assertions.assertNull(invoiceService.extractSharedVat(createInvoice(BigDecimal.TEN, null, BigDecimal.TEN)))
    Assertions.assertNull(
      invoiceService.extractSharedVat(
        createInvoice(
          BigDecimal.TEN,
          BigDecimal.ONE,
          BigDecimal.TEN
        )
      )
    )
    Assertions.assertEquals(BigDecimal.TEN, invoiceService.extractSharedVat(createInvoice(BigDecimal.TEN)))
    Assertions.assertEquals(
      BigDecimal.TEN,
      invoiceService.extractSharedVat(createInvoice(BigDecimal.TEN, BigDecimal.TEN, BigDecimal.TEN))
    )
  }

  /**
   * A deleted position doesn't appear in the document, so its VAT must not decide the rate the document prints.
   */
  @Test
  fun extractSharedVatIgnoresDeletedPositionsTest() {
    val invoice = createInvoice(BigDecimal.TEN, null)
    invoice.positionen!![1].deleted = true
    Assertions.assertEquals(BigDecimal.TEN, invoiceService.extractSharedVat(invoice))
  }

  /**
   * The document of an invoice with a deleted position: it used to throw instead, because
   * [RechnungCalculator] skips a deleted position and so never fills the `info` whose net sum the position
   * row reads.
   */
  @Test
  fun invoiceWordDocumentWithDeletedPositionTest() {
    val invoice = RechnungDO()
    invoice.nummer = 12345
    invoice.datum = LocalDate.of(2024, Month.JUNE, 15)
    invoice.typ = RechnungTyp.RECHNUNG
    invoice.addPosition(RechnungsPositionDO().also { pos ->
      pos.text = "Softwareentwicklung"
      pos.menge = BigDecimal.TEN
      pos.einzelNetto = BigDecimal("150.00")
      pos.vat = BigDecimal("0.19")
    })
    invoice.addPosition(RechnungsPositionDO().also { pos ->
      pos.text = "Gelöschte Position"
      pos.menge = BigDecimal.ONE
      pos.einzelNetto = BigDecimal("100.00")
      pos.vat = BigDecimal("0.19")
      pos.deleted = true
    })
    RechnungCalculator.calculate(invoice, useCaches = false)
    val document = invoiceService.getInvoiceWordDocument(invoice, null)
    Assertions.assertNotNull(document, "The document is created, deleted position or not.")
    Assertions.assertTrue(document!!.size() > 0)
  }

  /**
   * The discount text of the document: the template states it inside `{if isSkonto=true}`, and whether that
   * condition holds must follow from the invoice alone — not from whether the caller happened to call
   * [AbstractRechnungDO.recalculate] first, which fills the transient payment terms in days. Wicket's edit page
   * does (so its export always showed the text), the REST export and the ZUGFeRD conversion don't.
   */
  @Test
  fun invoiceWordDocumentStatesTheDiscountTest() {
    val invoice = discountInvoice()
    Assertions.assertNull(
      invoice.discountZahlungsZielInTagen,
      "No recalculate() here - exactly the state an invoice loaded from the database is in.",
    )
    RechnungCalculator.calculate(invoice, useCaches = false)
    val text = documentText(invoiceService.getInvoiceWordDocument(invoice, null))
    // The dates as [DateTimeFormatter] renders them in the locale of the test user, not as a literal: what is
    // asserted here is that percentage and maturity reach the document at all.
    val maturity = DateTimeFormatter.instance().getFormattedDate(invoice.discountMaturity)
    Assertions.assertTrue(
      text.contains("abzüglich 3% Skonto bis zum $maturity"),
      "The discount sentence of the template, with percentage and maturity: $text",
    )
    Assertions.assertFalse(
      text.contains("isSkonto"),
      "The condition itself is resolved and gone from the document: $text",
    )
  }

  /**
   * Without a discount the template states its other sentence, i.e. `isSkonto=false` reaches Merlin as well.
   */
  @Test
  fun invoiceWordDocumentWithoutDiscountTest() {
    val invoice = discountInvoice().also {
      it.discountPercent = null
      it.discountMaturity = null
    }
    RechnungCalculator.calculate(invoice, useCaches = false)
    val text = documentText(invoiceService.getInvoiceWordDocument(invoice, null))
    val dueDate = DateTimeFormatter.instance().getFormattedDate(invoice.faelligkeit)
    Assertions.assertFalse(text.contains("Skonto"), "No discount, no discount text: $text")
    Assertions.assertTrue(text.contains("Überweisung des Gesamtbetrages bis zum $dueDate"), text)
  }

  /**
   * A cancellation invoice uses the template of the invoice: `isStorno=true` replaces the type by a heading
   * naming the cancelled invoice by number and date, and drops the payment sentence (discount or not).
   */
  @Test
  fun invoiceWordDocumentOfCancellationTest() {
    val original = discountInvoice()
    val cancellation = discountInvoice().also {
      it.nummer = null
      it.typ = RechnungTyp.CANCELLATION
      it.originalRechnung = original
      it.datum = LocalDate.of(2024, Month.JULY, 1)
    }
    RechnungCalculator.calculate(cancellation, useCaches = false)
    val text = documentText(invoiceService.getInvoiceWordDocument(cancellation, null))
    val originalDate = DateTimeFormatter.instance().getFormattedDate(original.datum)
    Assertions.assertTrue(text.contains("Stornorechnung zur Rechnung 12345 vom $originalDate"), text)
    Assertions.assertTrue(text.contains("12345-S"), "The document number of the cancellation: $text")
    Assertions.assertFalse(text.contains("Überweisung"), "No payment sentence: $text")
    Assertions.assertTrue(text.contains("Zusammenarbeit"), text)
    Assertions.assertFalse(text.contains("isStorno") || text.contains("isSkonto"), text)
  }

  /**
   * An ordinary invoice keeps its type heading, and no trace of the cancellation heading.
   */
  @Test
  fun invoiceWordDocumentIsNoCancellationTest() {
    val invoice = discountInvoice()
    RechnungCalculator.calculate(invoice, useCaches = false)
    val text = documentText(invoiceService.getInvoiceWordDocument(invoice, null))
    Assertions.assertFalse(text.contains("Stornorechnung"), text)
    Assertions.assertFalse(text.contains("Originalrechnung"), text)
    Assertions.assertTrue(text.contains("Überweisung"), text)
  }

  /**
   * The Word-to-PDF conversion the ZUGFeRD export relies on (see EInvoiceExportService.generateInvoicePdf).
   * xdocreport is compiled against com.lowagie:itext:2.1.7; a different com.lowagie.text implementation on the
   * classpath (OpenPDF, whose PdfPTable.addCell returns PdfPCell instead of void) fails here with a
   * NoSuchMethodError.
   */
  @Test
  fun invoiceWordDocumentConvertsToPdfTest() {
    val invoice = discountInvoice()
    RechnungCalculator.calculate(invoice, useCaches = false)
    val docx = invoiceService.getInvoiceWordDocument(invoice, null)
    Assertions.assertNotNull(docx, "The document is created.")
    val pdf = java.io.ByteArrayInputStream(docx!!.toByteArray()).use { istream ->
      de.micromata.merlin.word.WordDocument(istream, "invoice.docx").use { word ->
        java.io.ByteArrayOutputStream().use { baos ->
          fr.opensagres.poi.xwpf.converter.pdf.PdfConverter.getInstance()
            .convert(word.document, baos, fr.opensagres.poi.xwpf.converter.pdf.PdfOptions.create())
          baos.toByteArray()
        }
      }
    }
    Assertions.assertTrue(pdf.size > 4 && String(pdf, 0, 4, Charsets.US_ASCII) == "%PDF", "A PDF is produced.")
  }

  /**
   * The customer reference consists of lines "label: value": the template prints the label bold, the value
   * after the colon not, as for the order number. A line without colon keeps the format of the template.
   */
  @Test
  fun invoiceWordDocumentCustomerReferenceValuesNotBoldTest() {
    val invoice = discountInvoice()
    invoice.customerref1 = "Lieferantennummer: 1140300\r\nAnsprechpartnerin: Max Muster\nProjekt X"
    RechnungCalculator.calculate(invoice, useCaches = false)
    val document = invoiceService.getInvoiceWordDocument(invoice, null)
    Assertions.assertNotNull(document)
    java.io.ByteArrayInputStream(document!!.toByteArray()).use { istream ->
      XWPFDocument(istream).use { word ->
        val paragraph = word.paragraphs.first { it.text.contains("Lieferantennummer") }
        val runs = paragraph.runs.filter { !it.getText(0).isNullOrEmpty() }.associate { it.getText(0) to it.isBold }
        Assertions.assertEquals(true, runs["Lieferantennummer:"], "The label is bold.")
        Assertions.assertEquals(false, runs[" 1140300"], "The value is not bold.")
        Assertions.assertEquals(true, runs["Ansprechpartnerin:"])
        Assertions.assertEquals(false, runs[" Max Muster"])
        Assertions.assertEquals(true, runs["Projekt X"], "A line without colon keeps the template's format.")
        Assertions.assertFalse(paragraph.text.contains("Kundenreferenz") || paragraph.text.contains("@@"))
      }
    }
  }

  /**
   * A customer reference containing the internal marker of [InvoiceService.replaceLabelValueLines]: the marker is
   * dropped instead of being found again in the inserted runs, endlessly.
   */
  @Test
  fun invoiceWordDocumentCustomerReferenceWithMarkerTest() {
    val invoice = discountInvoice()
    invoice.customerref1 = "Ref: A@@pf-label-value@@B"
    RechnungCalculator.calculate(invoice, useCaches = false)
    val text: String = Assertions.assertTimeoutPreemptively(java.time.Duration.ofSeconds(30), org.junit.jupiter.api.function.ThrowingSupplier {
      documentText(invoiceService.getInvoiceWordDocument(invoice, null))
    })
    Assertions.assertTrue(text.contains("Ref: AB"), text)
  }

  @Test
  fun invoiceWordDocumentWithoutCustomerReferenceTest() {
    val invoice = discountInvoice()
    invoice.customerref1 = null
    RechnungCalculator.calculate(invoice, useCaches = false)
    val text = documentText(invoiceService.getInvoiceWordDocument(invoice, null))
    Assertions.assertFalse(text.contains("Kundenreferenz") || text.contains("@@"), text)
  }

  /**
   * The contact person (BT-56) is no line of the invoice address, the department is.
   */
  @Test
  fun invoiceWordDocumentAddressWithoutContactPersonTest() {
    val invoice = discountInvoice()
    invoice.kundeText = "ACME GmbH"
    invoice.customerContactPerson = "Erika Muster"
    invoice.customerContactDepartment = "Einkauf"
    RechnungCalculator.calculate(invoice, useCaches = false)
    val text = documentText(invoiceService.getInvoiceWordDocument(invoice, null))
    Assertions.assertTrue(text.contains("ACME GmbH"), text)
    Assertions.assertTrue(text.contains("Einkauf"), text)
    // The template prints the contact person as a line of its own, not in the address.
    Assertions.assertFalse(text.contains("Einkauf\nErika Muster") || text.contains("ACME GmbH\nErika Muster"), text)
    Assertions.assertTrue(text.contains("Ihr Ansprechpartner:\tErika Muster"), text)
  }

  /**
   * The packaged template prints the order number, the cost center and the contact person of the buyer if given,
   * and the VAT rate of the positions.
   */
  @Test
  fun invoiceWordDocumentAllReferencesTest() {
    val invoice = discountInvoice()
    invoice.customerOrderNumber = "PO-4711"
    invoice.customerCostCenter = "KST-0815"
    invoice.customerContactPerson = "Erika Muster"
    RechnungCalculator.calculate(invoice, useCaches = false)
    val text = documentText(invoiceService.getInvoiceWordDocument(invoice, null))
    Assertions.assertTrue(text.contains("Ihre Bestellnummer:\tPO-4711"), text)
    Assertions.assertTrue(text.contains("Ihre Kostenstelle:\tKST-0815"), text)
    Assertions.assertTrue(text.contains("Ihr Ansprechpartner:\tErika Muster"), text)
    Assertions.assertTrue(text.contains("+ 19% MwSt."), text)
    assertNoMarkup(text)
  }

  /**
   * Without order number, cost center and contact person, their lines vanish completely.
   */
  @Test
  fun invoiceWordDocumentWithoutReferencesTest() {
    val invoice = discountInvoice()
    RechnungCalculator.calculate(invoice, useCaches = false)
    val text = documentText(invoiceService.getInvoiceWordDocument(invoice, null))
    Assertions.assertFalse(text.contains("Bestellnummer"), text)
    Assertions.assertFalse(text.contains("Kostenstelle"), text)
    Assertions.assertFalse(text.contains("Ansprechpartner"), text)
    Assertions.assertFalse(text.contains("Unsere Referenz"), "No order assigned: $text")
    assertNoMarkup(text)
  }

  private fun assertNoMarkup(text: String) {
    Assertions.assertFalse(text.contains("\${") || text.contains("{if") || text.contains("{endif}"), text)
  }

  /**
   * A template may use the English names of the placeholders and German synonyms (see
   * [InvoiceService.VARIABLE_ALIASES]), in placeholders, conditions and the rows of the positions, the German
   * ones still work.
   */
  @Test
  fun invoiceTemplateWithEnglishPlaceholdersTest() {
    val invoice = discountInvoice()
    invoice.customerref1 = "Supplier number: 1140300"
    RechnungCalculator.calculate(invoice, useCaches = false)
    val text = XWPFDocument().use { word ->
      word.createParagraph().createRun().setText("Invoice \${invoiceNumber} of \${invoiceDate}")
      word.createParagraph().createRun().setText("Net \${netSum} / \${Nettosumme} / \${Zwischensumme}")
      word.createParagraph().createRun().setText("VAT \${vatRate}%: \${vatAmount}, gross \${grossSum}")
      word.createParagraph().createRun().setText("{if isDiscount=true}less \${discount} until \${discountDueDate}{endif}")
      word.createParagraph().createRun().setText("\${customerReference}")
      val table = word.createTable(2, 2)
      table.getRow(0).getCell(0).setText("\${table}Pos")
      table.getRow(0).getCell(1).setText("Text")
      table.getRow(1).getCell(0).setText("\${positionNumber}")
      table.getRow(1).getCell(1).setText("\${text}: \${quantity} x \${unitPrice} = \${amount}")
      de.micromata.merlin.word.WordDocument(word).use { document ->
        invoiceService.fillTemplate(document, invoice, null)
        documentText(document.asByteArrayOutputStream)
      }
    }
    val date = DateTimeFormatter.instance().getFormattedDate(invoice.datum)
    val maturity = DateTimeFormatter.instance().getFormattedDate(invoice.discountMaturity)
    val sep = java.text.DecimalFormatSymbols.getInstance().decimalSeparator
    val grouping = java.text.DecimalFormatSymbols.getInstance().groupingSeparator
    val net = "1${grouping}500${sep}00"
    Assertions.assertTrue(text.contains("Invoice 12345 of $date"), text)
    Assertions.assertTrue(text.contains("Net $net / $net / $net"), text)
    Assertions.assertTrue(text.contains("VAT 19%: 285${sep}00, gross 1${grouping}785${sep}00"), text)
    Assertions.assertTrue(text.contains("less 3% until $maturity"), text)
    Assertions.assertTrue(text.contains("Supplier number: 1140300"), text)
    Assertions.assertTrue(text.contains("Softwareentwicklung: 10${sep}00 x 150${sep}00 = $net"), text)
    Assertions.assertFalse(text.contains("\${") || text.contains("isDiscount") || text.contains("@@"), text)
  }

  private fun discountInvoice(): RechnungDO {
    return RechnungDO().also { invoice ->
      invoice.nummer = 12345
      invoice.typ = RechnungTyp.RECHNUNG
      invoice.datum = LocalDate.of(2024, Month.JUNE, 15)
      invoice.faelligkeit = LocalDate.of(2024, Month.JULY, 15)
      invoice.discountPercent = BigDecimal("3.00")
      invoice.discountMaturity = LocalDate.of(2024, Month.JUNE, 22)
      invoice.addPosition(RechnungsPositionDO().also { pos ->
        pos.text = "Softwareentwicklung"
        pos.menge = BigDecimal.TEN
        pos.einzelNetto = BigDecimal("150.00")
        pos.vat = BigDecimal("0.19")
      })
    }
  }

  private fun documentText(document: org.apache.commons.io.output.ByteArrayOutputStream?): String {
    Assertions.assertNotNull(document, "The document is created.")
    java.io.ByteArrayInputStream(document!!.toByteArray()).use { istream ->
      XWPFDocument(istream).use { word ->
        return XWPFWordExtractor(word).use { it.text }
      }
    }
  }

  private fun createInvoice(vararg vats: BigDecimal?): RechnungDO {
    val invoice = RechnungDO()
    vats.forEach { vat ->
      val pos = RechnungsPositionDO()
      pos.vat = vat
      invoice.addPosition(pos)
    }
    return invoice
  }

  @Test
  fun templateVariantsTest() {
    invoiceService.getTemplateVariants(arrayOf("test.docx", "test_Englisch.docx", "test_Deutsch.docx", "test_Commerzbank_Deutsch.docx"), "test").let {
      Assertions.assertEquals(4, it.size)
      Assertions.assertEquals("", it[0])
      Assertions.assertEquals("Commerzbank_Deutsch", it[1])
      Assertions.assertEquals("Deutsch", it[2])
      Assertions.assertEquals("Englisch", it[3])
    }
    // A file whose name only starts with the template name is no variant of it.
    invoiceService.getTemplateVariants(arrayOf("test.docx", "testOld.docx", "test_en.docx", "test_en.pdf"), "test").let {
      Assertions.assertArrayEquals(arrayOf("", "en"), it)
    }
    invoiceService.getTemplateVariants(arrayOf("test.docx"), "test").let {
      Assertions.assertEquals(1, it.size)
      Assertions.assertEquals("", it[0])
    }
  }

  @Test
  fun `quantity and unit price keep all their decimals`() {
    val sep = java.text.DecimalFormatSymbols.getInstance().decimalSeparator
    Assertions.assertEquals("2${sep}125", invoiceService.formatWithAllDecimals(BigDecimal("2.125")))
    Assertions.assertEquals("149${sep}70", invoiceService.formatWithAllDecimals(BigDecimal("149.7")))
    Assertions.assertEquals("10${sep}00", invoiceService.formatWithAllDecimals(BigDecimal("10")))
    Assertions.assertEquals("12${sep}345", invoiceService.formatWithAllDecimals(BigDecimal("12.34500")))
    Assertions.assertEquals("", invoiceService.formatWithAllDecimals(null))
  }
}
