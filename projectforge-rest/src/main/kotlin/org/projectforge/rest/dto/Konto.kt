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

package org.projectforge.rest.dto

import org.projectforge.business.fibu.KontoDO
import org.projectforge.business.fibu.KontoStatus
import java.math.BigDecimal

class Konto(
  id: Long? = null,
  var nummer: Int? = null,
  var bezeichnung: String? = null,
  var description: String? = null,
  var status: KontoStatus? = null,
  var vatId: String? = null,
  var street: String? = null,
  var zipCode: String? = null,
  var city: String? = null,
  var country: String? = null,
  var leitwegId: String? = null,
  var eInvoiceEmail: String? = null,
  var contactEmail: String? = null,
  var contactPerson: String? = null,
  var contactDepartment: String? = null,
  var costCenter: String? = null,
  var sellerBankAccountName: String? = null,
  var supplierNumber: String? = null,
  var paymentTermDays: Int? = null,
  var discountPercent: BigDecimal? = null,
  var discountTermDays: Int? = null,
) : BaseDTODisplayObject<KontoDO>(id) {

  /**
   * @see copyFromMinimal
   */
  constructor(src: KontoDO) : this() {
    this.copyFromMinimal(src)
  }
}
