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

import io.github.oshai.kotlinlogging.KotlinLogging
import org.projectforge.framework.persistence.api.impl.CustomResultFilter

private val log = KotlinLogging.logger {}

class AuftragFakturiertFilter(val values: List<AuftragFakturiertFilterStatus>) : CustomResultFilter<AuftragDO> {
    private val cutoff = OrderInfo.invoiceCutoff()

    override fun match(list: MutableList<AuftragDO>, element: AuftragDO): Boolean {
        if (values.isEmpty() || values.contains(AuftragFakturiertFilterStatus.ALL)) {
            return true
        }
        // A snapshot order carries its own state, the cache only knows the current one.
        val orderInfo = if (element.info.snapshotDate != null) element.info else AuftragsCache.instance.getOrderInfo(element)
        return values.any { status ->
            when (status) {
                AuftragFakturiertFilterStatus.FAKTURIERT -> orderInfo.isVollstaendigFakturiert
                AuftragFakturiertFilterStatus.ZU_FAKTURIEREN -> orderInfo.isToBeInvoicedBy(cutoff)
                AuftragFakturiertFilterStatus.ZU_FAKTURIEREN_FOLGEMONATE -> orderInfo.isToBeInvoicedAfter(cutoff)
                AuftragFakturiertFilterStatus.NICHT_FAKTURIERT -> !orderInfo.isVollstaendigFakturiert
                AuftragFakturiertFilterStatus.FAKTURIERT_MIT_RESTBETRAG -> orderInfo.vollstaendigFakturiertMitRestbetrag
                AuftragFakturiertFilterStatus.ALL -> true
            }
        }
    }

    companion object {
        fun create(valuesAsStrings: Array<String>): AuftragFakturiertFilter {
            val values = valuesAsStrings.mapNotNull {
                try {
                    AuftragFakturiertFilterStatus.valueOf(it)
                } catch (ex: Exception) {
                    log.error { "Ignore unknown value '$it' of type ${AuftragFakturiertFilterStatus::class.java.name}." }
                    null
                }
            }
            return AuftragFakturiertFilter(values)
        }
    }
}
