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
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.anyString
import org.mockito.Mockito
import org.projectforge.business.test.AbstractTestBase
import org.projectforge.business.user.ProjectForgeGroup
import org.projectforge.business.user.UserRightId
import org.projectforge.business.user.UserRightValue
import org.projectforge.feature.FeatureService
import org.projectforge.menu.Menu
import org.projectforge.plugins.core.PluginAdminService
import org.springframework.context.ApplicationContext
import org.springframework.test.util.ReflectionTestUtils

/**
 * Top-level groups of plugins in the main menu ([MenuCreator.registerTopLevel]).
 *
 * Each test uses a [MenuCreator] of its own (with the beans of the test context, but a [FeatureService] of its own),
 * so the menu of the shared context stays as it is.
 */
class MenuCreatorTopLevelTest : AbstractTestBase() {
    /**
     * @param activePlugins The plugins regarded as active.
     * @param disabledFeatures `projectforge.features.disabled`.
     */
    private fun createMenuCreator(
        activePlugins: Set<String> = setOf(PLUGIN_ID),
        disabledFeatures: String? = null,
    ): MenuCreator {
        val menuCreator = MenuCreator()
        applicationContext.autowireCapableBeanFactory.autowireBean(menuCreator)
        val pluginAdminService = Mockito.mock(PluginAdminService::class.java)
        Mockito.`when`(pluginAdminService.availablePlugins).thenReturn(emptyList())
        Mockito.`when`(pluginAdminService.isActive(anyString())).thenAnswer { it.getArgument<String>(0) in activePlugins }
        val context = Mockito.mock(ApplicationContext::class.java)
        Mockito.`when`(context.getBean(MenuCreator::class.java)).thenReturn(menuCreator)
        Mockito.`when`(context.getBean(PluginAdminService::class.java)).thenReturn(pluginAdminService)
        val featureService = FeatureService()
        ReflectionTestUtils.setField(featureService, "applicationContext", context)
        ReflectionTestUtils.setField(featureService, "disabledConfig", disabledFeatures)
        ReflectionTestUtils.setField(menuCreator, "featureService", featureService)
        return menuCreator
    }

    /** Registers the group [GROUP_ID] of the plugin [PLUGIN_ID] with an entry for everybody and one for admins. */
    private fun MenuCreator.registerPluginGroup(after: String? = null): MenuItemDef {
        return registeringPlugin(PLUGIN_ID) {
            registerTopLevel(MenuItemDef(GROUP_ID, "plugin.menu"), after).also {
                register(GROUP_ID, MenuItemDef(PUBLIC_ENTRY_ID, "plugin.public", url = "next/testTopLevel"))
                register(
                    GROUP_ID,
                    MenuItemDef(
                        ADMIN_ENTRY_ID, "plugin.admin", url = "next/testTopLevelAdmin",
                        requiredGroups = arrayOf(ProjectForgeGroup.ADMIN_GROUP),
                    ),
                )
            }
        }
    }

    private fun MenuCreator.topLevelIds(): List<String> {
        val ids = mutableListOf<String>()
        forEachMenuItemDef { menuItemDef, ancestorIds ->
            if (ancestorIds.isEmpty() && menuItemDef.children != null) ids.add(menuItemDef.id)
        }
        return ids
    }

    private fun MenuCreator.buildFor(username: String): Menu {
        val user = logon(username)
        return build(MenuCreatorContext(user, translate = false))
    }

    private fun Menu.group(id: String) = menuItems.find { it.id == id }

    @Test
    fun `placed before MISC by default, or behind a given group, in the order of registration`() {
        val menuCreator = createMenuCreator()
        val coreIds = menuCreator.topLevelIds()
        assertEquals(MenuItemDefId.MISC.id, coreIds.last())
        menuCreator.registerTopLevel(MenuItemDef("GROUP_A", "a"))
        menuCreator.registerTopLevel(MenuItemDef("GROUP_B", "b"))
        menuCreator.registerTopLevel(MenuItemDef("GROUP_C", "c"), MenuItemDefId.COMMON)
        menuCreator.registerTopLevel(MenuItemDef("GROUP_D", "d"), MenuItemDefId.COMMON.id)
        menuCreator.registerTopLevel(MenuItemDef("GROUP_E", "e"), "UNKNOWN_GROUP")
        // Placed behind the groups, but the groups have no entries (no children): add some to list them.
        listOf("GROUP_A", "GROUP_B", "GROUP_C", "GROUP_D", "GROUP_E").forEach {
            menuCreator.register(it, MenuItemDef("${it}_ENTRY", "entry", url = "next/x"))
        }
        val expected = listOf(MenuItemDefId.COMMON.id, "GROUP_C", "GROUP_D") +
                coreIds.drop(1).dropLast(1) + listOf("GROUP_A", "GROUP_B", "GROUP_E", MenuItemDefId.MISC.id)
        assertEquals(expected, menuCreator.topLevelIds())
        // Kept on refresh:
        menuCreator.refresh()
        assertEquals(expected, menuCreator.topLevelIds())
        assertNotNull(menuCreator.findById("GROUP_A_ENTRY"))
    }

    @Test
    fun `a duplicate id is not registered twice`() {
        val menuCreator = createMenuCreator()
        val existing = menuCreator.findById(MenuItemDefId.MISC)
        assertSame(existing, menuCreator.registerTopLevel(MenuItemDef(MenuItemDefId.MISC.id, "misc")))
        val group = menuCreator.registerTopLevel(MenuItemDef(GROUP_ID, "group"))
        assertSame(group, menuCreator.registerTopLevel(MenuItemDef(GROUP_ID, "other")))
        assertEquals(1, menuCreator.topLevelIds().count { it == MenuItemDefId.MISC.id })
    }

    @Test
    fun `group and entries belong to the plugin`() {
        val menuCreator = createMenuCreator()
        menuCreator.registerPluginGroup()
        assertEquals(PLUGIN_ID, menuCreator.getPluginId(GROUP_ID))
        assertEquals(PLUGIN_ID, menuCreator.getPluginId(PUBLIC_ENTRY_ID))
        assertEquals(PLUGIN_ID, menuCreator.getPluginId(ADMIN_ENTRY_ID))
        assertNull(menuCreator.getPluginId(MenuItemDefId.MISC.id))
        val menu = menuCreator.buildFor(ADMIN)
        val group = menu.group(GROUP_ID)
        assertNotNull(group, "Shown for the admin.")
        assertEquals(listOf(PUBLIC_ENTRY_ID, ADMIN_ENTRY_ID), group!!.subMenu!!.map { it.id })
    }

    @Test
    fun `an ordinary user sees only the entries he has access to`() {
        val menuCreator = createMenuCreator()
        menuCreator.registerPluginGroup()
        val group = menuCreator.buildFor(TEST_USER).group(GROUP_ID)
        assertNotNull(group)
        assertEquals(listOf(PUBLIC_ENTRY_ID), group!!.subMenu!!.map { it.id }, "Not the entry of the admins.")
        val admin = menuCreator.buildFor(ADMIN).group(GROUP_ID)
        assertTrue(admin!!.subMenu!!.any { it.id == ADMIN_ENTRY_ID }, "Allowed for the admin.")
    }

    @Test
    fun `a group without visible entries is not shown`() {
        val menuCreator = createMenuCreator()
        menuCreator.registeringPlugin(PLUGIN_ID) {
            menuCreator.registerTopLevel(MenuItemDef(GROUP_ID, "plugin.menu"))
            menuCreator.register(
                GROUP_ID,
                MenuItemDef(
                    ADMIN_ENTRY_ID, "plugin.admin", url = "next/testTopLevelAdmin",
                    requiredGroups = arrayOf(ProjectForgeGroup.ADMIN_GROUP),
                ),
            )
            menuCreator.register(
                GROUP_ID,
                MenuItemDef(
                    "TEST_TOP_LEVEL_HR", "plugin.hr", url = "next/testTopLevelHr",
                    requiredUserRightId = UserRightId.HR_EMPLOYEE,
                    requiredUserRightValues = arrayOf(UserRightValue.READONLY, UserRightValue.READWRITE),
                ),
            )
        }
        assertNull(menuCreator.buildFor(TEST_USER).group(GROUP_ID), "No entry for the user, no group.")
        assertNotNull(menuCreator.buildFor(ADMIN).group(GROUP_ID))
        // A group without any entry at all:
        menuCreator.registerTopLevel(MenuItemDef("EMPTY_GROUP", "empty"))
        assertNull(menuCreator.buildFor(ADMIN).group("EMPTY_GROUP"))
    }

    @Test
    fun `hidden if the plugin is not active`() {
        val menuCreator = createMenuCreator(activePlugins = emptySet())
        menuCreator.registerPluginGroup()
        val menu = menuCreator.buildFor(ADMIN)
        assertNull(menu.group(GROUP_ID))
        assertFalse(menu.getAllDescendants().any { it.id == PUBLIC_ENTRY_ID })
    }

    @Test
    fun `hidden if the plugin or the group is switched off`() {
        listOf(PLUGIN_ID, GROUP_ID).forEach { disabled ->
            val menuCreator = createMenuCreator(disabledFeatures = disabled)
            menuCreator.registerPluginGroup()
            val menu = menuCreator.buildFor(ADMIN)
            assertNull(menu.group(GROUP_ID), "projectforge.features.disabled=$disabled")
            assertFalse(menu.getAllDescendants().any { it.id == PUBLIC_ENTRY_ID })
            assertNotNull(menu.group(MenuItemDefId.MISC.id), "The core stays.")
        }
        // Only one entry switched off: the group stays with the other one.
        val menuCreator = createMenuCreator(disabledFeatures = PUBLIC_ENTRY_ID)
        menuCreator.registerPluginGroup()
        assertEquals(listOf(ADMIN_ENTRY_ID), menuCreator.buildFor(ADMIN).group(GROUP_ID)!!.subMenu!!.map { it.id })
    }

    companion object {
        private const val PLUGIN_ID = "testTopLevelPlugin"
        private const val GROUP_ID = "TEST_TOP_LEVEL"
        private const val PUBLIC_ENTRY_ID = "TEST_TOP_LEVEL_PUBLIC"
        private const val ADMIN_ENTRY_ID = "TEST_TOP_LEVEL_ADMIN"
    }
}
