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

package org.projectforge.plugins.datatransfer

import org.projectforge.PageRoutes
import org.projectforge.business.admin.SystemStatistics
import org.projectforge.business.configuration.ConfigurationService
import org.projectforge.files.store.FileStore
import org.projectforge.menu.Menu
import org.projectforge.menu.MenuItem
import org.projectforge.menu.builder.MenuCreator
import org.projectforge.menu.builder.MenuItemDef
import org.projectforge.menu.builder.MenuItemDefId
import org.projectforge.plugins.core.AbstractPlugin
import org.projectforge.plugins.core.PluginAdminService
import org.projectforge.plugins.datatransfer.rest.DataTransferArea
import org.projectforge.plugins.datatransfer.rest.DataTransferAreaEntityRest
import org.projectforge.rest.config.JacksonConfiguration
import org.projectforge.framework.SpringBeans
import org.projectforge.framework.persistence.user.api.ThreadLocalUserContext
import java.io.File

/**
 * Your plugin initialization. Register all your components such as i18n files, data-access object etc.
 *
 * @author Kai Reinhard
 */
class DataTransferPlugin :
    AbstractPlugin(
        ID,
        PluginAdminService.PLUGIN_DATA_TRANSFER_ID,
        "Data transfer tool for sharing files with other users or customers."
    ) {

    override fun initialize() {
        val dataTransferAreaEntityRest = SpringBeans.get(DataTransferAreaEntityRest::class.java)
        val dataTransferAreaDao = SpringBeans.get(DataTransferAreaDao::class.java)
        val menuCreator = SpringBeans.get(MenuCreator::class.java)
        val systemStatistics = SpringBeans.get(SystemStatistics::class.java)
        val readStateService = SpringBeans.get(DataTransferReadStateService::class.java)
        // The areas with uploads of others the logged-in observer didn't see yet.
        fun unread() = ThreadLocalUserContext.loggedInUserId?.let { readStateService.getUnread(it) }
        // Files of data transfer areas are stored by the file store in the file system (not in the data base):
        SpringBeans.get(FileStore::class.java).registerFileSystemPath(
            dataTransferAreaEntityRest.attachmentsPath!!,
            File(SpringBeans.get(ConfigurationService::class.java).applicationHomeDir, FILE_SYSTEM_DIR),
        )

        // Register it:
        register(dataTransferAreaDao::class.java, dataTransferAreaDao, "plugins.datatransfer")

        menuCreator.register(
            MenuItemDefId.MISC,
            MenuItemDef(
                info.id,
                "plugins.datatransfer.menu",
                PageRoutes.listUrl(DataTransferUtils.ROUTE),
                badgeCounter = { unread()?.areas },
                badgeTooltipKey = "plugins.datatransfer.unread.tooltip",
            )
        )

        menuCreator.registerPluginMenu(
            "DataTransferPersonalBox",
            "plugins.datatransfer.personalBox",
            DataTransferUtils.areaViewPath(DataTransferUtils.PERSONAL_BOX_ID),
            featureRestPaths = listOf("datatransferpersonalfiles"), // DataTransferPersonalBoxRest
            badgeCounter = { if (unread()?.personalBox == true) 1 else null },
        )

        // All the i18n stuff:
        addResourceBundle(RESOURCE_BUNDLE_NAME)

        // Will only delivered to client but has to be ignored on sending back from client.
        JacksonConfiguration.registerAllowedUnknownProperties(
            DataTransferArea::class.java,
            "externalLink",
            "externalAccessEnabled",
            "lastUpdateTimeAgo",
        )

        systemStatistics.registerStatisticsBuilder(
            DataTransferStatisticsBuilder()
        )
    }

    /** The external access to an area (see DataTransferPublicNextRest). */
    override val featureNextRoutes: List<String>
        get() = listOf("public/${DataTransferUtils.ROUTE}")

    override fun createDefaultFavoriteMenu(menu: Menu, allMenuItems: List<MenuItem>) {
        if (allMenuItems.any { it.id == info.id }) {
            // DataTransfer menu already set in user's favorite menu.
            return
        }
        val menuCreator = SpringBeans.get(MenuCreator::class.java)
        menu.add(menuCreator.findById(PluginAdminService.PLUGIN_DATA_TRANSFER_ID))
    }

    companion object {
        const val ID = PluginAdminService.PLUGIN_DATA_TRANSFER_ID
        const val RESOURCE_BUNDLE_NAME = "DataTransferI18nResources"

        /**
         * Directory (relative to the application home dir) for the files of the data transfer areas.
         */
        const val FILE_SYSTEM_DIR = "datatransfer"
    }
}
