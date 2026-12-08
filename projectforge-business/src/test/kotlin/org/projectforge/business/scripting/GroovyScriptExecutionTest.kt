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


package org.projectforge.business.scripting

import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test
import org.projectforge.business.test.AbstractTestBase
import org.springframework.beans.factory.annotation.Autowired

/**
 * Compiles and runs Groovy scripts through the scripting engine, incl. the auto imports of [ScriptExecutor]. Guards
 * Groovy upgrades: scripts stored in the database must keep compiling (Groovy 5 e.g. imports java.time.* by default).
 */
class GroovyScriptExecutionTest : AbstractTestBase() {
    @Autowired
    private lateinit var scriptDao: ScriptDao

    @Test
    fun `script with auto imports, closures and bindings`() {
        logon(TEST_FINANCE_USER)
        val result = execute(
            """
            import java.math.RoundingMode

            def filter = new TimesheetFilter() // Auto import of org.projectforge.business.timesheet
            def status = EmployeeStatus.FEST_ANGESTELLTER
            def date = LocalDate.of(2026, Month.DECEMBER, 9)
            def duration = Duration.ofMinutes(90) // java.time.Duration: a default import since Groovy 5
            def sum = [1.5, 2.25].collect { new BigDecimal(it) }.sum().setScale(1, RoundingMode.HALF_UP)
            log.info("${'$'}{date.format(DateTimeFormatter.ISO_LOCAL_DATE)}: ${'$'}sum, ${'$'}{duration.toMinutes()} min, ${'$'}status")
            assert taskTree != null && filter != null
            "${'$'}{date.year}-${'$'}{sum}-${'$'}{-7 % 3}"
            """.trimIndent()
        )
        assertSuccess("auto imports", result)
        Assertions.assertEquals("2026-3.8--1", result.result.toString())
    }

    @Test
    fun `duplicate imports of a script are tolerated`() {
        logon(TEST_FINANCE_USER)
        // E.g. two included snippets with the same imports, or an auto import written with other white space (and so
        // added a second time). Groovy 5.0 accepts duplicates of the same class, like Groovy 4.
        val result = execute(
            """
            import java.util.concurrent.TimeUnit
            import java.util.concurrent.TimeUnit;
            import  java.math.BigDecimal

            TimeUnit.MINUTES.toSeconds(2) + BigDecimal.ONE.intValue()
            """.trimIndent()
        )
        assertSuccess("duplicate imports", result)
        Assertions.assertEquals(121L, (result.result as Number).toLong())
    }

    @Test
    fun `commented out import doesn't suppress the auto import`() {
        logon(TEST_FINANCE_USER)
        // The auto import was skipped before if the script contained its text anywhere, e.g. in a comment.
        val result = execute(
            """
            // import org.projectforge.business.timesheet.*

            new TimesheetFilter().getClass().simpleName
            """.trimIndent()
        )
        assertSuccess("commented out import", result)
        Assertions.assertEquals("TimesheetFilter", result.result)
    }

    @Test
    fun `compile error is reported`() {
        logon(TEST_FINANCE_USER)
        val result = execute("def x = ")
        Assertions.assertNotNull(result.exception, "Compile error expected.")
    }

    private fun execute(source: String): ScriptExecutionResult {
        val script = ScriptDO().apply {
            type = ScriptDO.ScriptType.GROOVY
            scriptAsString = source
        }
        return scriptDao.execute(script, emptyList(), emptyMap(), null, ScriptLogger())
    }

    private fun assertSuccess(name: String, result: ScriptExecutionResult) {
        Assertions.assertNull(result.exception, "$name: ${result.exception}")
        Assertions.assertFalse(result.scriptLogger.hasErrors, "$name: ${messages(result)}")
        Assertions.assertNotNull(result.result, "$name: no result. ${messages(result)}")
    }

    private fun messages(result: ScriptExecutionResult): String {
        return result.scriptLogger.messages.joinToString("\n") { "${it.level}: ${it.message}" }
    }
}
