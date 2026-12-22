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

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.projectforge.business.test.AbstractTestBase
import org.projectforge.business.user.UserGroupCache
import org.projectforge.feature.FeatureService
import org.projectforge.plugins.core.PluginAdminService
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.web.servlet.FilterRegistrationBean

/**
 * The host in the Spring context of ProjectForge with the app of the tests (`src/test/resources`, its settings by the
 * system properties of build.gradle.kts): a plugin of the plugin administration, its menu entry a feature, its roles by
 * the groups, its paths in the filter.
 */
class ExternalAppHostTest : AbstractTestBase() {
    @Autowired
    private lateinit var host: ExternalAppHost

    @Autowired
    private lateinit var pluginAdminService: PluginAdminService

    @Autowired
    private lateinit var featureService: FeatureService

    @Autowired
    private lateinit var userGroupCache: UserGroupCache

    @Test
    fun `the app of the tests is hosted`() {
        val plugin = pluginAdminService.availablePlugins.single { it.id == "testapp" }
        assertTrue(plugin is ExternalAppPlugin)
        assertEquals("Test app", plugin.info.name)
        assertTrue(pluginAdminService.isActive("testapp"), "all plugins active in the tests")
        assertTrue(featureService.isEnabled("testapp"))
        assertTrue(host.isActive("testapp"), "the plugin active, its feature on")

        val app = host.app("testapp") ?: throw AssertionError("testapp not hosted")
        assertEquals(AppMode.OFF, app.settings.mode)
        assertNull(host.endpoint("testapp"))
        assertNull(host.endpoint("unknown"))
        assertNull(host.providers.single { it.id == "app-testapp" }.status(), "off: no tile")

        val groupId = getGroupId(TEST_GROUP)
        val member = getUser(TEST_USER)
        assertTrue(userGroupCache.isUserMemberOfGroup(member.id, groupId))
        assertEquals(listOf("READER"), host.roles(app, member), "WRITER has no group")
        val admin = getUser(TEST_ADMIN_USER)
        assertTrue(!userGroupCache.isUserMemberOfGroup(admin.id, groupId))
        assertEquals(emptyList<String>(), host.roles(app, admin), "the admin role of ProjectForge alone grants nothing")
    }

    @Test
    fun `its paths go to the filter of the apps`() {
        @Suppress("UNCHECKED_CAST")
        val registration = applicationContext.getBean("externalAppFilter") as FilterRegistrationBean<ExternalAppFilter>
        assertTrue(registration.isEnabled)
        assertEquals(setOf("/testapp", "/testapp/*", "/rsApiKey/testapp", "/rsApiKey/testapp/*"), registration.urlPatterns.toSet())
        // Known to the LoggingFilter, not suspicious.
        assertTrue(ExternalAppRegistry.isKnownPath("/testapp"))
        assertTrue(ExternalAppRegistry.isKnownPath("/testapp/api/v1/me"))
        assertTrue(ExternalAppRegistry.isKnownPath("/rsApiKey/testapp/x"))
        assertTrue(!ExternalAppRegistry.isKnownPath("/testappx") && !ExternalAppRegistry.isKnownPath("/rsApiKey/other/x"))
    }
}
