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
import org.junit.jupiter.api.Test
import org.projectforge.business.test.AbstractTestBase
import org.projectforge.rest.dto.Konto
import org.projectforge.ui.ValidationError
import java.math.BigDecimal

class KontoEntityRestValidationTest : AbstractTestBase() {
    private fun errorFieldsOf(dto: Konto): List<String?> {
        val errors = mutableListOf<ValidationError>()
        KontoEntityRest.validatePaymentTerms(errors, dto)
        return errors.map { it.fieldId }
    }

    @Test
    fun `complete payment terms and none at all are valid`() {
        assertEquals(emptyList<String?>(), errorFieldsOf(Konto()))
        assertEquals(
            emptyList<String?>(),
            errorFieldsOf(Konto(paymentTermDays = 30, discountPercent = BigDecimal("2.5"), discountTermDays = 10)),
        )
        assertEquals(emptyList<String?>(), errorFieldsOf(Konto(paymentTermDays = 0)))
    }

    @Test
    fun `negative days, a discount beyond 0 to 100 percent and half a discount are refused`() {
        assertEquals(listOf<String?>("paymentTermDays"), errorFieldsOf(Konto(paymentTermDays = -1)))
        assertEquals(
            listOf<String?>("discountPercent"),
            errorFieldsOf(Konto(discountPercent = BigDecimal("101"), discountTermDays = 10)),
        )
        assertEquals(
            listOf<String?>("discountPercent"),
            errorFieldsOf(Konto(discountPercent = BigDecimal("-1"), discountTermDays = 10)),
        )
        assertEquals(listOf<String?>("discountTermDays"), errorFieldsOf(Konto(discountPercent = BigDecimal("2"))))
        assertEquals(listOf<String?>("discountPercent"), errorFieldsOf(Konto(discountTermDays = 10)))
    }
}
