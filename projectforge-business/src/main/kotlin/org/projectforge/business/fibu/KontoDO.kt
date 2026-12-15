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

import org.apache.commons.lang3.builder.HashCodeBuilder
import org.hibernate.search.mapper.pojo.mapping.definition.annotation.Indexed
import org.projectforge.common.anots.PropertyInfo
import org.projectforge.framework.DisplayNameCapable
import org.projectforge.framework.persistence.entities.DefaultBaseDO
import java.math.BigDecimal
import java.util.*
import jakarta.persistence.*
import io.github.oshai.kotlinlogging.KotlinLogging
import org.hibernate.search.mapper.pojo.bridge.mapping.annotation.ValueBridgeRef
import org.hibernate.search.mapper.pojo.mapping.definition.annotation.FullTextField
import org.hibernate.search.mapper.pojo.mapping.definition.annotation.GenericField
import org.projectforge.business.common.NumberToStringValueBridge

/**
 * DATEV-Konto
 */
@Entity
@Indexed
@Table(name = "T_FIBU_KONTO", uniqueConstraints = [UniqueConstraint(columnNames = ["nummer"])])
@NamedQueries(
        NamedQuery(name = KontoDO.FIND_BY_NUMMER, query = "from KontoDO where nummer=:nummer"))
open class KontoDO : DefaultBaseDO(), DisplayNameCapable {

    override val displayName: String
        @Transient
        get() = "$nummer - $bezeichnung"

    @PropertyInfo(i18nKey = "fibu.konto.nummer")
    @GenericField(valueBridge = ValueBridgeRef(type = NumberToStringValueBridge::class))
    @get:Column(name = "nummer", nullable = false)
    open var nummer: Int? = null

    @PropertyInfo(i18nKey = "fibu.konto.bezeichnung")
    @FullTextField
    @get:Column(length = 255, nullable = false)
    open var bezeichnung: String? = null

    @PropertyInfo(i18nKey = "description")
    @FullTextField
    @get:Column(name = "description", length = 4000, nullable = true)
    open var description: String? = null

    @PropertyInfo(i18nKey = "status")
    @GenericField // was: @FullTextField(analyze = Analyze.NO)
    @get:Enumerated(EnumType.STRING)
    @get:Column(length = 10)
    open var status: KontoStatus? = null

    @PropertyInfo(i18nKey = "fibu.konto.vatId")
    @get:Column(name = "vat_id", length = 20)
    open var vatId: String? = null

    @PropertyInfo(i18nKey = "fibu.konto.street")
    @get:Column(length = 255)
    open var street: String? = null

    @PropertyInfo(i18nKey = "fibu.konto.zipCode")
    @get:Column(name = "zip_code", length = 10)
    open var zipCode: String? = null

    @PropertyInfo(i18nKey = "fibu.konto.city")
    @get:Column(length = 100)
    open var city: String? = null

    @PropertyInfo(i18nKey = "fibu.konto.country")
    @get:Column(length = 2)
    open var country: String? = null

    @PropertyInfo(i18nKey = "fibu.konto.leitwegId")
    @get:Column(name = "leitweg_id", length = 50)
    open var leitwegId: String? = null

    @PropertyInfo(i18nKey = "fibu.konto.eInvoiceEmail")
    @get:Column(name = "e_invoice_email", length = 255)
    open var eInvoiceEmail: String? = null

    @PropertyInfo(i18nKey = "fibu.konto.contactEmail")
    @get:Column(name = "contact_email", length = 255)
    open var contactEmail: String? = null

    @PropertyInfo(i18nKey = "fibu.konto.contactPerson")
    @get:Column(name = "contact_person", length = 255)
    open var contactPerson: String? = null

    @PropertyInfo(i18nKey = "fibu.konto.contactDepartment")
    @get:Column(name = "contact_department", length = 255)
    open var contactDepartment: String? = null

    @PropertyInfo(i18nKey = "fibu.konto.costCenter")
    @get:Column(name = "cost_center", length = 255)
    open var costCenter: String? = null

    @PropertyInfo(i18nKey = "fibu.konto.sellerBankAccountName")
    @get:Column(name = "seller_bank_account_name", length = 100)
    open var sellerBankAccountName: String? = null

    /**
     * Our supplier number at the customer: the identifier the customer has assigned to us as its supplier, sent
     * as the seller identifier of the e-invoice (BT-29). Copied into a new invoice (`RechnungDO.customerSupplierNumber`).
     */
    @PropertyInfo(i18nKey = "fibu.konto.supplierNumber", tooltip = "fibu.konto.supplierNumber.tooltip")
    @get:Column(name = "supplier_number", length = 100)
    open var supplierNumber: String? = null

    /**
     * The payment term agreed with the customer in days. A new invoice of this account takes it over where it has
     * none (its due date is the invoice date plus these days).
     */
    @PropertyInfo(i18nKey = "fibu.konto.paymentTermDays")
    @get:Column(name = "payment_term_days")
    open var paymentTermDays: Int? = null

    /** The cash discount (Skonto) agreed with the customer in percent, together with [discountTermDays]. */
    @PropertyInfo(i18nKey = "fibu.konto.discountPercent")
    @get:Column(name = "discount_percent", precision = 19, scale = 2)
    open var discountPercent: BigDecimal? = null

    /** The days within which the [discountPercent] may be deducted. */
    @PropertyInfo(i18nKey = "fibu.konto.discountTermDays")
    @get:Column(name = "discount_term_days")
    open var discountTermDays: Int? = null

    /**
     * Formats the account as string: "[nummer] [title]", e. g. "11000 ACME GmbH"
     */
    fun formatKonto(): String {
        return formatKonto(this)
    }

    override fun equals(other: Any?): Boolean {
        if (other is KontoDO) {
            return if (!Objects.equals(this.nummer, other.nummer)) {
                false
            } else Objects.equals(this.bezeichnung, other.bezeichnung)
        }
        return false
    }

    override fun hashCode(): Int {
        val hcb = HashCodeBuilder()
        hcb.append(this.nummer)
        hcb.append(this.bezeichnung)
        return hcb.toHashCode()
    }

    companion object {
        internal const val FIND_BY_NUMMER = "KontoDO_FindByNummer"

        /**
         * Formats the account as string: "[nummer] [title]", e. g. "11000 ACME GmbH"
         *
         * @param konto
         */
        fun formatKonto(konto: KontoDO): String {
            return konto.nummer.toString() + " " + konto.bezeichnung
        }
    }
}
