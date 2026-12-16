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

package org.projectforge.plugins.core

/**
 * Plugins not found by the [java.util.ServiceLoader] (a class of their own each), but made at runtime: e.g. the
 * external apps (`projectforge-external-apps`), one plugin per descriptor on the class path. A Spring bean; its
 * [plugins] join the available plugins of the [PluginAdminService] (activation, plugin administration, features).
 */
interface PluginProvider {
    val plugins: List<AbstractPlugin>
}
