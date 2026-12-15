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

import de.micromata.merlin.utils.ReplaceUtils
import de.micromata.merlin.word.RunsProcessor
import de.micromata.merlin.word.WordDocument
import de.micromata.merlin.word.templating.Variables
import io.github.oshai.kotlinlogging.KotlinLogging
import org.apache.commons.io.output.ByteArrayOutputStream
import org.apache.commons.lang3.StringUtils
import org.apache.poi.xwpf.usermodel.XWPFDocument
import org.apache.poi.xwpf.usermodel.XWPFParagraph
import org.apache.poi.xwpf.usermodel.XWPFRun
import org.apache.poi.xwpf.usermodel.XWPFTable
import org.apache.poi.xwpf.usermodel.XWPFTableRow
import org.apache.xmlbeans.XmlException
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTRPr
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTRow
import org.projectforge.business.configuration.ConfigurationService
import org.projectforge.business.office.TemplateVariables
import org.projectforge.framework.i18n.I18nHelper
import org.projectforge.framework.persistence.user.api.ThreadLocalUserContext
import org.projectforge.framework.time.DateTimeFormatter
import org.projectforge.framework.time.PFDay
import org.projectforge.framework.utils.NumberHelper
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Value
import org.springframework.core.io.Resource
import org.springframework.stereotype.Service
import java.io.File
import java.io.IOException
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormat
import java.time.LocalDate
import java.util.*
import java.util.stream.Collectors

private val log = KotlinLogging.logger {}

/**
 * Created by blumenstein on 08.05.17.
 * Migrated by Kai Reinhard
 */
@Service
open class InvoiceService {
    @Autowired
    private lateinit var configurationService: ConfigurationService

    @Value("\${projectforge.invoiceTemplate}")
    protected open var customInvoiceTemplateName: String? = null

    /**
     * InvoiceTemplate.docx, InvoiceTemplate_Deutsch.docx, InvoiceTemplate_English results in ["", "Deutsch", "English"].
     */
    open fun getTemplateVariants(): Array<String> {
        val templateName = customInvoiceTemplateName
        if (templateName.isNullOrBlank()) {
            return arrayOf("")
        }
        val resourceDir = configurationService.resourceDirName
        val baseDir = File("$resourceDir/officeTemplates")
        return getTemplateVariants(baseDir.list(), customInvoiceTemplateName)
    }

    internal fun getTemplateVariants(files: Array<String>?, templateName: String?): Array<String> {
        if (templateName.isNullOrBlank()) {
            return arrayOf("")
        }
        val variants = mutableListOf<String>()
        files?.filter { it.startsWith(templateName) && it.endsWith(".docx") }?.forEach {
            val baseFilename = it.removePrefix(templateName).removeSuffix(".docx")
            if (baseFilename.isBlank()) {
                variants.add("")
            } else if (baseFilename.startsWith("_")) {
                variants.add(baseFilename.substring(1))
            } else {
                log.warn { "Language of invoice template '$it' not supported. Should be of form '$templateName.docx' or '${templateName}_xxxx.docx'." }
            }
        }
        return variants.sorted().toTypedArray()
    }

    open fun getInvoiceWordDocument(data: RechnungDO, variant: String?): ByteArrayOutputStream? {
        log.info { "Creating invoice document for invoice number ${data.nummer}." }
        return try {
            // The packaged template where the installation configured none: it is the fallback
            // `getOfficeTemplateFile` is called with anyway, and the only variant of an unconfigured
            // installation is the unnamed one (see getTemplateVariants). Without it the export threw an NPE
            // on the line below instead of producing the default document.
            val templateName = customInvoiceTemplateName?.takeIf { it.isNotEmpty() } ?: DEFAULT_TEMPLATE_NAME
            val variantSuffix = if (variant.isNullOrBlank()) "" else "_$variant"
            val invoiceTemplate = configurationService.getOfficeTemplateFile(
                "$templateName$variantSuffix.docx",
                "$DEFAULT_TEMPLATE_NAME.docx"
            )
            if (invoiceTemplate == null || !invoiceTemplate.exists()) {
                // No document rather than a broken one: the caller answers 404, as it does for an unknown
                // invoice - both mean "there is nothing to download".
                log.error { "Invoice template '$templateName$variantSuffix.docx' not found." }
                return null
            }
            // `filename` and not `file.name`: the packaged fallback is a classpath resource, and asking a
            // resource inside a jar for its file throws.
            WordDocument(invoiceTemplate.inputStream, invoiceTemplate.filename).use { document ->
                fillTemplate(document, data, variant)
                document.asByteArrayOutputStream
            }
        } catch (e: IOException) {
            log.error(e) { "Could not read invoice template" }
            null
        }
    }

    /**
     * Fills the given invoice template with the data of the invoice: the rows of the positions and all
     * placeholders, by their German names and their aliases (see [VARIABLE_ALIASES]).
     */
    internal fun fillTemplate(document: WordDocument, data: RechnungDO, variant: String?) {
        // The stored fields alone, and not `discountZahlungsZielInTagen`: that one is transient and derived
        // (see AbstractRechnungDO.recalculate), so an invoice just loaded from the database carries no
        // discount term at all. Wicket happens to hold one because its edit page recalculates the invoice
        // before building the form, and it is that accident the condition used to rest on - every other
        // caller (the REST export, the ZUGFeRD conversion) printed an invoice whose discount text was
        // silently dropped. Since the term is nothing but the days between the two dates, requiring the
        // dates says the same thing for everybody.
        val isSkonto = data.datum != null && data.discountMaturity != null && data.discountPercent != null
        val variables = TemplateVariables(VARIABLE_ALIASES)
        variables.put("table", "") // Marker for finding table (should be removed).
        variables.put("Rechnungsadresse", buildFullCustomerAddress(data))
        val type = if (variant.isNullOrEmpty()) {
            I18nHelper.getLocalizedMessage(data.typ?.i18nKey)
        } else {
            val locale = Locale.of(variant)
            I18nHelper.getLocalizedMessage(locale, data.typ?.i18nKey)
        }
        variables.put("Typ", type)
        variables.put("Kundenreferenz", data.customerref1)
        // The order number (BT-13) and the cost center (BT-19) of the e-invoice, so the document states what
        // its XML does. Always set, empty where missing, with a flag for the template's `{if …}`.
        val orderNumber = data.customerOrderNumber?.trim().orEmpty()
        val costCenter = (data.customerCostCenter ?: (data.konto ?: data.kunde?.konto)?.costCenter)?.trim().orEmpty()
        variables.put("Bestellnummer", orderNumber)
        variables.put("isBestellnummer", orderNumber.isNotEmpty())
        variables.put("Kostenstelle", costCenter)
        variables.put("isKostenstelle", costCenter.isNotEmpty())
        // Our supplier number at the customer, the seller identifier of the e-invoice (BT-29).
        // A blank one on the invoice falls back to the account, as in the e-invoice (EInvoiceExportService.buildSeller).
        val supplierNumber = data.customerSupplierNumber?.trim()?.ifEmpty { null }
            ?: (data.konto ?: data.kunde?.konto)?.supplierNumber?.trim().orEmpty()
        variables.put("Lieferantennummer", supplierNumber)
        variables.put("isLieferantennummer", supplierNumber.isNotEmpty())
        // The contact person of the buyer (BT-56), from the same source as the e-invoice.
        val contactPerson = (data.customerContactPerson ?: (data.konto ?: data.kunde?.konto)?.contactPerson)
            ?.trim().orEmpty()
        variables.put("Ansprechpartner", contactPerson)
        variables.put("isAnsprechpartner", contactPerson.isNotEmpty())
        val orderNumbers = data.positionenExcludingDeleted.stream()
            .filter { pos: RechnungsPositionDO -> pos.auftragsPosition != null && pos.auftragsPosition!!.auftrag != null }
            .map { pos: RechnungsPositionDO -> pos.auftragsPosition!!.auftrag!!.nummer.toString() }
            .distinct()
            .collect(Collectors.joining(", "))
        variables.put("Auftragsnummer", orderNumbers)
        variables.put("isAuftragsnummer", orderNumbers.isNotEmpty())
        variables.put("VORNAME_NACHNAME", ThreadLocalUserContext.loggedInUser?.getFullname()?.uppercase() ?: "")
        variables.put("Rechnungsnummer", data.belegNummer ?: "")
        variables.put("Rechnungsdatum", DateTimeFormatter.instance().getFormattedDate(data.datum))
        variables.put("Faelligkeit", DateTimeFormatter.instance().getFormattedDate(data.faelligkeit))
        variables.put("Anlage", getReplacementForAttachment(data))
        variables.put("isSkonto", isSkonto)
        // A cancellation invoice shares the template of the invoice: the template asks for `isStorno` and
        // names the cancelled invoice by number and date. Set for every invoice (empty where there is no
        // original), so a variable used outside of the condition is never left unreplaced.
        variables.put("isStorno", data.typ == RechnungTyp.CANCELLATION)
        variables.put("Originalrechnungsnummer", data.originalRechnung?.nummer?.toString() ?: "")
        variables.put(
            "Originalrechnungsdatum",
            DateTimeFormatter.instance().getFormattedDate(data.originalRechnung?.datum)
        )
        if (isSkonto) {
            variables.put("Skonto", formatBigDecimal(data.discountPercent!!.stripTrailingZeros()) + "%")
            variables.put(
                "Faelligkeit_Skonto",
                DateTimeFormatter.instance().getFormattedDate(data.discountMaturity)
            )
        }
        variables.put("Zwischensumme", formatCurrencyAmount(data.info.netSum))
        variables.put("MwSt", formatCurrencyAmount(data.info.vatAmount))
        val sharedVat = extractSharedVat(data)
        if (sharedVat != null) {
            variables.put("MwStSatz", formatBigDecimal(sharedVat.multiply(NumberHelper.HUNDRED).stripTrailingZeros()))
        } else {
            variables.put("MwStSatz", "??????????")
        }
        variables.put("Gesamtbetrag", formatCurrencyAmount(data.info.grossSum))
        generatePosTableRows(document.document, data)
        variables.aliasesOf("Kundenreferenz").forEach {
            replaceLabelValueLines(document.document, it, data.customerref1)
        }
        document.process(variables)
    }

    /**
     * Replaces `${variable}` by the given lines of the form "label: value" (e.g. the customer reference
     * "Lieferantennummer: 1140300\nProjekt: NORA"): the label up to and including the first colon keeps the
     * format of the placeholder, the rest of the line is not bold. merlin would write the whole value into the
     * run of the placeholder, so every value inherited the bold of the template's labels. A line without colon
     * keeps the format of the placeholder completely.
     */
    internal fun replaceLabelValueLines(document: XWPFDocument, variable: String, value: String?) {
        val placeholder = Regex("\\$\\{\\s*${Regex.escape(variable)}\\s*}")
        val paragraphs = document.paragraphs +
                document.tables.flatMap { tbl -> tbl.rows.flatMap { row -> row.tableCells.flatMap { it.paragraphs } } }
        // Without the marker: a value containing it would be found again in the inserted runs, endlessly.
        val text = value?.replace(LABEL_VALUE_MARKER, "")
        paragraphs.filter { placeholder.containsMatchIn(RunsProcessor(it).text) }.forEach { paragraph ->
            // Lets merlin join the runs the placeholder is split into ("$", "{Kundenreferenz}") to one marker.
            RunsProcessor(paragraph).replace(Variables().also { it.put(variable, LABEL_VALUE_MARKER) })
            while (true) {
                val runIndex = paragraph.runs.indexOfFirst { it.getText(0)?.contains(LABEL_VALUE_MARKER) == true }
                if (runIndex < 0) {
                    break
                }
                insertLabelValueRuns(paragraph, runIndex, text)
            }
        }
    }

    private fun insertLabelValueRuns(paragraph: XWPFParagraph, runIndex: Int, value: String?) {
        val run = paragraph.runs[runIndex]
        val text = run.getText(0)
        val pos = text.indexOf(LABEL_VALUE_MARKER)
        run.setText(text.substring(0, pos), 0)
        var insertAt = runIndex + 1
        fun newRun(text: String?, bold: Boolean = true): XWPFRun {
            val newRun = paragraph.insertNewRun(insertAt++)
            run.ctr.rPr?.let { newRun.ctr.rPr = it.copy() as CTRPr }
            if (!bold) {
                newRun.ctr.rPr?.let { rPr -> repeat(rPr.sizeOfBCsArray()) { rPr.removeBCs(0) } }
                newRun.isBold = false
            }
            text?.let { newRun.setText(it, 0) }
            return newRun
        }
        value?.replace("\r\n", "\n")?.split('\n')?.forEachIndexed { index, line ->
            if (index > 0) {
                newRun(null).addBreak()
            }
            val colon = line.indexOf(':')
            if (colon < 0) {
                newRun(line)
            } else {
                newRun(line.substring(0, colon + 1))
                if (colon + 1 < line.length) {
                    newRun(line.substring(colon + 1), bold = false)
                }
            }
        }
        val tail = text.substring(pos + LABEL_VALUE_MARKER.length)
        if (tail.isNotEmpty()) {
            newRun(tail)
        }
    }

    /**
     * @return The VAT (percentage) of the positions of the given invoice if all positions have the same VAT, otherwise null.
     */
    internal fun extractSharedVat(data: RechnungDO): BigDecimal? {
        var sharedVat: BigDecimal? = null // Will only be set, if vat of all positions are equal.
        // Excluding deleted positions: they don't appear in the document, so their VAT must not decide the
        // rate it prints (a deleted position without VAT used to turn the rate into '??????????').
        data.positionenExcludingDeleted.let {
            for (pos in it) {
                if (pos.vat == null) {
                    // At least one position has no VAT amount! Can't determine VAT.
                    return null
                }
                if (sharedVat == null) {
                    sharedVat = pos.vat
                } else if (sharedVat != pos.vat) {
                    // At least one position has no VAT amount! Can't determine VAT.
                    return null
                }
            }
        }
        return sharedVat
    }

    private fun buildFullCustomerAddress(data: RechnungDO): String {
        val lines = listOfNotNull(
            (data.konto?.bezeichnung ?: data.kunde?.konto?.bezeichnung ?: data.kunde?.name ?: data.kundeText)?.takeIf { it.isNotBlank() },
            // Not the contact person: the buyer contact (BT-56) is no part of the postal address, it is stated by
            // the e-invoice, and a template may print it via `${Ansprechpartner}`.
            data.customerContactDepartment?.takeIf { it.isNotBlank() },
            data.customerAddress?.takeIf { it.isNotBlank() },
            listOfNotNull(
                data.customerZipCode?.takeIf { it.isNotBlank() },
                data.customerCity?.takeIf { it.isNotBlank() },
            ).joinToString(" ").takeIf { it.isNotBlank() },
            data.customerCountry?.takeIf { it.isNotBlank() && it != "DE" },
        )
        return lines.joinToString("\r\n")
    }

    private fun getReplacementForAttachment(data: RechnungDO): String {
        return if (!StringUtils.isEmpty(data.attachment)) {
            I18nHelper.getLocalizedMessage("fibu.attachment") + ":\r\n" + data.attachment
        } else {
            ""
        }
    }

    private fun formatCurrencyAmount(value: BigDecimal?): String {
        value ?: return ""
        return formatBigDecimal(value.setScale(2, RoundingMode.HALF_UP))
    }

    /**
     * At least 2 decimals, but every significant one: 2.125 -> "2,125", 149.7 -> "149,70", 10 -> "10,00".
     */
    internal fun formatWithAllDecimals(value: BigDecimal?): String {
        value ?: return ""
        val scale = maxOf(2, value.stripTrailingZeros().scale())
        return DecimalFormat("#,##0." + "0".repeat(scale)).format(value.setScale(scale))
    }

    private fun formatBigDecimal(value: BigDecimal?): String {
        value ?: return ""
        val df = when {
            value.scale() == 0 -> DecimalFormat("#,##0")
            value.scale() == 1 -> DecimalFormat("#,##0.0")
            value.scale() == 2 -> DecimalFormat("#,##0.00")
            else -> DecimalFormat("#,###.#")
        }
        return df.format(value)
    }

    private fun getPeriodOfPerformance(position: RechnungsPositionDO, invoice: RechnungDO): String {
        val begin: LocalDate?
        val end: LocalDate?
        if (position.periodOfPerformanceType == PeriodOfPerformanceType.OWN) {
            begin = position.periodOfPerformanceBegin
            end = position.periodOfPerformanceEnd
        } else {
            begin = invoice.periodOfPerformanceBegin
            end = invoice.periodOfPerformanceEnd
        }
        return DateTimeFormatter.instance().getFormattedDate(begin) + " - " + DateTimeFormatter.instance()
            .getFormattedDate(end)
    }

    private fun generatePosTableRows(templateDocument: XWPFDocument, invoice: RechnungDO): XWPFTable? {
        var posTbl: XWPFTable? = null
        for (tbl in templateDocument.tables) {
            val cell = tbl.getRow(0).getCell(0)
            cell.paragraphs?.let { paragraphs ->
                for (paragraph in paragraphs) {
                    val runsProcessor = RunsProcessor(paragraph)
                    if (runsProcessor.text.contains("\${table}")) {
                        posTbl = tbl
                        break
                    }
                }
            }
        }
        if (posTbl == null) {
            log.error { "Table with marker '\${table}' in first row and first column not found. Can't process invoice positions." }
            return null
        }
        var rowCounter = 2
        // Excluding deleted positions: a deleted position is no line of the invoice, and its `info` (read for
        // the amount of the row) is never filled by [RechnungCalculator] - it threw instead of printing a row.
        for (position in invoice.positionenExcludingDeleted) {
            createInvoicePositionRow(posTbl, rowCounter++, invoice, position)
        }
        posTbl.removeRow(1)
        return posTbl
    }

    private fun createInvoicePositionRow(
        posTbl: XWPFTable?,
        rowCounter: Int,
        invoice: RechnungDO,
        position: RechnungsPositionDO
    ) {
        try {
            val sourceRow = posTbl!!.getRow(1)
            val ctrow = CTRow.Factory.parse(sourceRow.ctRow.newInputStream())
            val newRow = XWPFTableRow(ctrow, posTbl)
            val variables = TemplateVariables(VARIABLE_ALIASES)
            variables.put("id", position.number.toString())
            variables.put("Posnummer", position.number.toString())
            variables.put("Text", position.text)
            variables.put("Leistungszeitraum", getPeriodOfPerformance(position, invoice))
            // Unrounded, as in the e-invoice: a quantity of 2.125 printed as 2.13 wouldn't add up to the amount.
            variables.put("Menge", formatWithAllDecimals(position.menge))
            variables.put("Einzelpreis", formatWithAllDecimals(position.einzelNetto))
            variables.put("Betrag", formatCurrencyAmount(position.info.netSum))
            for (cell in newRow.tableCells) {
                for (cellParagraph in cell.paragraphs) {
                    RunsProcessor(cellParagraph).replace(variables)
                }
            }
            posTbl.addRow(newRow, rowCounter)
        } catch (ex: IOException) {
            log.error(ex) { "Error while trying to copy row: " + ex.message }
        } catch (ex: XmlException) {
            log.error(ex) { "Error while trying to copy row: " + ex.message }
        }
    }

    open fun getInvoiceFilename(invoice: RechnungDO?): String {
        val suffix = ".docx"
        if (invoice == null) {
            return suffix
        }
        //Rechnungsnummer_Kunde_Projekt_Betreff(mit Unterstrichen statt Leerzeichen)_Datum(2017-07-04)
        val number = invoice.belegNummer ?: ""
        val customerName = invoice.konto?.bezeichnung ?: invoice.kunde?.konto?.bezeichnung ?: invoice.kunde?.name ?: invoice.kundeText
        var customer = if (!customerName.isNullOrBlank()) "_$customerName" else ""
        val project = if (invoice.projekt != null) "_" + invoice.projekt!!.name else ""
        val subject = if (invoice.betreff != null) "_" + invoice.betreff else ""
        val invoiceDate = "_" + PFDay.fromOrNow(invoice.datum).isoString
        return StringUtils.abbreviate(
            ReplaceUtils.encodeFilename(number + customer + project + subject + invoiceDate, true),
            "...", FILENAME_MAXLENGTH
        ) + suffix
    }

    companion object {
        private const val FILENAME_MAXLENGTH = 100 // Higher values result in filename issues in Safari 13-

        /** The template shipped in `resources/officeTemplates`, used where the installation configured none. */
        private const val DEFAULT_TEMPLATE_NAME = "InvoiceTemplate"

        /** Temporary text of a placeholder replaced by [replaceLabelValueLines]. */
        private const val LABEL_VALUE_MARKER = "@@pf-label-value@@"

        /**
         * The other names of the placeholders (by their German names): English ones, so an English template may
         * use `${netSum}`, and German synonyms such as `Nettosumme`. Documented in the user guide
         * (invoice_template), keep both in sync.
         */
        internal val VARIABLE_ALIASES: Map<String, List<String>> = mapOf(
            "Rechnungsadresse" to listOf("invoiceAddress"),
            "Typ" to listOf("type"),
            "Kundenreferenz" to listOf("customerReference"),
            "Bestellnummer" to listOf("purchaseOrderNumber"),
            "isBestellnummer" to listOf("isPurchaseOrderNumber"),
            "Kostenstelle" to listOf("costCenter"),
            "isKostenstelle" to listOf("isCostCenter"),
            "Lieferantennummer" to listOf("supplierNumber"),
            "isLieferantennummer" to listOf("isSupplierNumber"),
            "Ansprechpartner" to listOf("contactPerson"),
            "isAnsprechpartner" to listOf("isContactPerson"),
            "Auftragsnummer" to listOf("orderNumber"),
            "isAuftragsnummer" to listOf("isOrderNumber"),
            "VORNAME_NACHNAME" to listOf("FIRSTNAME_LASTNAME"),
            "Rechnungsnummer" to listOf("invoiceNumber"),
            "Rechnungsdatum" to listOf("invoiceDate"),
            "Faelligkeit" to listOf("dueDate"),
            "Anlage" to listOf("attachment"),
            "isSkonto" to listOf("isDiscount"),
            "Skonto" to listOf("discount"),
            "Faelligkeit_Skonto" to listOf("discountDueDate"),
            "isStorno" to listOf("isCancellation"),
            "Originalrechnungsnummer" to listOf("originalInvoiceNumber"),
            "Originalrechnungsdatum" to listOf("originalInvoiceDate"),
            "Zwischensumme" to listOf("netSum", "Nettosumme"),
            "MwSt" to listOf("vatAmount"),
            "MwStSatz" to listOf("vatRate"),
            "Gesamtbetrag" to listOf("grossSum", "Bruttosumme"),
            // Positions:
            "Posnummer" to listOf("positionNumber"),
            "Text" to listOf("text"),
            "Leistungszeitraum" to listOf("periodOfPerformance"),
            "Menge" to listOf("quantity"),
            "Einzelpreis" to listOf("unitPrice"),
            "Betrag" to listOf("amount"),
        )
    }
}
