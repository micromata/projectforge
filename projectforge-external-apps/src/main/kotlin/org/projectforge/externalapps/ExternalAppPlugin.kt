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

package org.projectforge.externalapps

import org.projectforge.framework.SpringBeans
import org.projectforge.menu.builder.MenuCreator
import org.projectforge.menu.builder.MenuItemDef
import org.projectforge.plugins.core.AbstractPlugin

/**
 * An external app as a plugin of ProjectForge: switched on and off in the plugin administration (taking effect on a
 * restart, as for every plugin), by `projectforge.plugins.ensure-active` and `projectforge.features.disabled` with its
 * id; its menu entry opening its pages
 * (`/<id>/`) in a window of its own. No tables, no Flyway: its data are the app's.
 */
class ExternalAppPlugin(val descriptor: ExternalAppDescriptor) :
    AbstractPlugin(descriptor.id, descriptor.name, descriptor.description) {

    override fun initialize() {
        descriptor.i18nBundle?.let { addResourceBundle(it) }
        val menu = MenuItemDef(descriptor.id, descriptor.titleKey, "${descriptor.id}/").also { it.newWindow = true }
        SpringBeans.get(MenuCreator::class.java).register(descriptor.menuGroup, menu)
    }

    override fun flywayInit() {
    }
}
