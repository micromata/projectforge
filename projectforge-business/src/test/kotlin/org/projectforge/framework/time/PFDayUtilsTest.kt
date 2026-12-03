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

package org.projectforge.framework.time

import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.projectforge.business.test.TestSetup
import java.math.BigDecimal
import java.time.LocalDate
import java.time.Month

class PFDayUtilsTest {

    @Test
    fun fiscalYearTest() {
        // Fiscal year beginning in November.
        checkFiscalYear(LocalDate.of(2026, Month.OCTOBER, 31), 11, LocalDate.of(2025, Month.NOVEMBER, 1), LocalDate.of(2026, Month.OCTOBER, 31))
        checkFiscalYear(LocalDate.of(2026, Month.NOVEMBER, 1), 11, LocalDate.of(2026, Month.NOVEMBER, 1), LocalDate.of(2027, Month.OCTOBER, 31))
        checkFiscalYear(LocalDate.of(2026, Month.DECEMBER, 31), 11, LocalDate.of(2026, Month.NOVEMBER, 1), LocalDate.of(2027, Month.OCTOBER, 31))
        checkFiscalYear(LocalDate.of(2027, Month.JANUARY, 1), 11, LocalDate.of(2026, Month.NOVEMBER, 1), LocalDate.of(2027, Month.OCTOBER, 31))
        // Ending in a leap year's February.
        checkFiscalYear(LocalDate.of(2024, Month.FEBRUARY, 29), 3, LocalDate.of(2023, Month.MARCH, 1), LocalDate.of(2024, Month.FEBRUARY, 29))
        // Start month 1: the calendar year, exactly as getBeginOfYear/getEndOfYear.
        listOf(LocalDate.of(2026, Month.JANUARY, 1), LocalDate.of(2026, Month.OCTOBER, 31), LocalDate.of(2026, Month.DECEMBER, 31)).forEach { date ->
            checkFiscalYear(date, 1, PFDayUtils.getBeginOfYear(date), PFDayUtils.getEndOfYear(date))
        }
        Assertions.assertThrows(IllegalArgumentException::class.java) { PFDayUtils.getBeginOfFiscalYear(LocalDate.now(), 0) }
        Assertions.assertThrows(IllegalArgumentException::class.java) { PFDayUtils.getBeginOfFiscalYear(LocalDate.now(), 13) }
    }

    private fun checkFiscalYear(date: LocalDate, startMonth: Int, begin: LocalDate, end: LocalDate) {
        assertEquals(begin, PFDayUtils.getBeginOfFiscalYear(date, startMonth), "Begin of fiscal year of $date (start month $startMonth).")
        assertEquals(end, PFDayUtils.getEndOfFiscalYear(date, startMonth), "End of fiscal year of $date (start month $startMonth).")
    }

    @Test
    fun numberOfWorkingDaysTest() {
        assertBigDecimal(0.5, PFDayUtils.getNumberOfWorkingDays(LocalDate.of(2019, Month.DECEMBER, 24), LocalDate.of(2019, Month.DECEMBER, 24)))
        assertBigDecimal(0.5, PFDayUtils.getNumberOfWorkingDays(LocalDate.of(2019, Month.DECEMBER, 31), LocalDate.of(2019, Month.DECEMBER, 31)))
        assertBigDecimal(1.0, PFDayUtils.getNumberOfWorkingDays(LocalDate.of(2019, Month.DECEMBER, 30), LocalDate.of(2019, Month.DECEMBER, 30)))
        assertBigDecimal(3.0, PFDayUtils.getNumberOfWorkingDays(LocalDate.of(2019, Month.DECEMBER, 24), LocalDate.of(2019, Month.DECEMBER, 31)))
    }

    @Test
    fun nextWorkingDayTest() {
        checkNextWorkingDay(LocalDate.of(2020, Month.JANUARY, 10), 2020, Month.JANUARY, 10)
        checkNextWorkingDay(LocalDate.of(2020, Month.JANUARY, 11), 2020, Month.JANUARY, 13)
        checkNextWorkingDay(LocalDate.of(2019, Month.DECEMBER, 25), 2019, Month.DECEMBER, 27)
    }

    private fun checkNextWorkingDay(date: LocalDate, year: Int, month: Month, dayOfMonth: Int) {
        checkDate(PFDayUtils.getNextWorkingDay(date), year, month, dayOfMonth)
        checkDate(PFDayUtils.getNextWorkingDay(PFDay.from(date)).localDate, year, month, dayOfMonth)

    }

    private fun checkDate(date: LocalDate, year: Int, month: Month, dayOfMonth: Int) {
        assertEquals(year, date.year, "Year check failed.")
        assertEquals(month, date.month, "Month check failed.")
        assertEquals(dayOfMonth, date.dayOfMonth, "Day check failed.")
    }

    private fun assertBigDecimal(expected: Double, actual: BigDecimal, msg: String = "") {
        Assertions.assertEquals(expected, actual.toDouble(), msg)
    }

    companion object {
        @BeforeAll
        @JvmStatic
        fun setup() {
            TestSetup.init()
        }
    }
}
