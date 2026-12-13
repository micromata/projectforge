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

package org.projectforge.menu.builder

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.projectforge.framework.persistence.user.entities.PFUserDO
import org.projectforge.menu.MenuItem

/** [MenuItemDef.newWindow] reaches the menu items the client gets, and only where it is set. */
class MenuItemNewWindowTest {
    private val context = MenuCreatorContext(PFUserDO(), translate = false)

    @Test
    fun `an entry opening a new window`() {
        val def = MenuItemDef("pluginWeb", "plugin.web", url = "pluginweb/").apply { newWindow = true }
        assertEquals(true, def.createMenu(null, context).newWindow)
        assertEquals(true, MenuItem(def).newWindow)
    }

    @Test
    fun `an entry of this window`() {
        // Null, not false: the field isn't sent (Jackson NON_NULL), as before.
        val def = MenuItemDef("calendar", "calendar", url = "next/calendar")
        assertNull(def.createMenu(null, context).newWindow)
        assertNull(MenuItem(def).newWindow)
    }
}
