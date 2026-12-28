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
import org.projectforge.framework.access.AccessException
import org.projectforge.framework.access.OperationType
import org.springframework.beans.factory.annotation.Autowired

/**
 * Scripts off ([ScriptExecutor.disabled], the Hub mode): no script runs, nobody reads or writes them; on, the finance
 * group runs them (both halves).
 */
class ScriptsDisabledTest : AbstractTestBase() {
    @Autowired
    private lateinit var scriptDao: ScriptDao

    @Autowired
    private lateinit var myScriptDao: MyScriptDao

    @Test
    fun `no script runs while scripts are off`() {
        val finance = logon(TEST_FINANCE_USER)
        val script = ScriptDO().apply {
            type = ScriptDO.ScriptType.GROOVY
            scriptAsString = "1 + 1"
        }
        Assertions.assertEquals(2, scriptDao.execute(script, emptyList(), emptyMap(), null, ScriptLogger()).result)
        Assertions.assertTrue(scriptDao.hasInsertAccess(finance))
        Assertions.assertNotNull(GroovyExecutor().compileGroovy("return 1 + 1", false))
        Assertions.assertTrue(scriptDao.hasAccess(finance, script, null, OperationType.SELECT, false))
        try {
            ScriptExecutor.disabled = true
            Assertions.assertThrows(AccessException::class.java) {
                scriptDao.execute(script, emptyList(), emptyMap(), null, ScriptLogger())
            }
            Assertions.assertThrows(AccessException::class.java) {
                scriptDao.getEffectiveScript(script, emptyList(), emptyMap())
            }
            Assertions.assertFalse(scriptDao.hasInsertAccess(finance))
            Assertions.assertFalse(scriptDao.hasAccess(finance, script, null, OperationType.SELECT, false))
            Assertions.assertThrows(AccessException::class.java) {
                scriptDao.hasAccess(finance, script, null, OperationType.SELECT, true)
            }
            Assertions.assertFalse(myScriptDao.hasAccess(finance, null, null, OperationType.SELECT, false))
            // Nor a Groovy formula (the business assessment): compiling runs code already.
            Assertions.assertThrows(AccessException::class.java) { GroovyExecutor().compileGroovy("return 1 + 1", false) }
            // The templates of ProjectForge's own resources (pdf, mails) still render.
            Assertions.assertEquals("Hello Ann", GroovyExecutor().executeTemplate("Hello \${name}", mutableMapOf<String, Any>("name" to "Ann")))
        } finally {
            ScriptExecutor.disabled = false
        }
    }
}
