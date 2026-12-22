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
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import org.projectforge.menu.builder.MenuItemDefId
import org.springframework.mock.env.MockEnvironment
import java.io.File
import java.net.URLClassLoader

/** The descriptor of an app, its settings of the installation, and the apps found on the class path. */
class ExternalAppDescriptorTest {
    @TempDir
    lateinit var dir: File

    private val valid = mapOf(
        "id" to "myapp",
        "name" to "My App",
        "description" to "Does things.",
        "i18n.bundle" to "MyAppI18nResources",
        "title.key" to "myapp.title",
        "menu.group" to "ADMINISTRATION",
        "roles" to "READER, WRITER",
        "machine.prefix" to "/rsApiKey/myapp/",
        "machine.public" to "scripts/server.sh",
        "binary" to "myapp/bin/myapp",
    )

    private fun read(values: Map<String, String?>): ExternalAppDescriptor {
        val text = values.filterValues { it != null }.entries.joinToString("\n") { "${it.key}=${it.value}" }
        return ExternalAppDescriptor.read(text.byteInputStream(), "test")
    }

    @Test
    fun `a descriptor is read`() {
        val descriptor = read(valid)
        assertEquals("myapp", descriptor.id)
        assertEquals("/myapp", descriptor.prefix)
        assertEquals("My App", descriptor.name)
        assertEquals("MyAppI18nResources", descriptor.i18nBundle)
        assertEquals("myapp.title", descriptor.titleKey)
        assertEquals(MenuItemDefId.ADMINISTRATION, descriptor.menuGroup)
        assertEquals(listOf("READER", "WRITER"), descriptor.roles)
        assertEquals("/rsApiKey/myapp/", descriptor.machinePrefix)
        assertEquals(listOf("scripts/server.sh"), descriptor.machinePublic)
        assertEquals("myapp/bin/myapp", descriptor.binary)
        val minimal = read(mapOf("id" to "myapp", "name" to "My App", "title.key" to "myapp.title", "binary" to "myapp"))
        assertEquals(MenuItemDefId.MISC, minimal.menuGroup)
        assertEquals(emptyList<String>(), minimal.roles)
        assertNull(minimal.machinePrefix)
        assertNull(minimal.i18nBundle)
        assertEquals("", minimal.description)
    }

    @Test
    fun `an invalid descriptor is refused, naming the setting`() {
        for ((name, value) in listOf(
            "id" to null, "id" to "MyApp", "id" to "a", "id" to "my-app", "id" to "rs", "id" to "next", "id" to "rsapikey", "id" to "usersync", "id" to "principals", "id" to "photos",
            "name" to null, "name" to "x".repeat(201), "title.key" to null, "title.key" to "a key",
            "i18n.bundle" to "../x", "menu.group" to "NOT_A_GROUP", "roles" to "reader", "roles" to "READER,READER",
            "machine.prefix" to "/rs/myapp/", "machine.prefix" to "/rsApiKey/myapp", "machine.prefix" to "/rsApiKey/../",
            "machine.public" to "../x", "binary" to null, "binary" to "/abs/myapp", "binary" to "myapp/../x",
        )) {
            val ex = assertThrows<IllegalArgumentException>("$name=$value") { read(valid + (name to value)) }
            assertTrue(ex.message!!.startsWith("test: $name "), ex.message)
        }
        val ex = assertThrows<IllegalArgumentException> { read(valid - "machine.prefix") }
        assertTrue(ex.message!!.contains("machine.public without machine.prefix"), ex.message)
    }

    @Test
    fun `the settings of an installation`() {
        val descriptor = read(valid)
        val defaults = ExternalAppSettings.of(descriptor, MockEnvironment())
        assertEquals(AppMode.MANAGED, defaults.mode)
        assertNull(defaults.binary)
        assertEquals(ExternalAppSettings.DEFAULT_START_TIMEOUT_SECONDS, defaults.startTimeoutSeconds)
        assertEquals(emptyMap<String, String>(), defaults.roles)

        val environment = MockEnvironment()
            .withProperty("projectforge.app.myapp.mode", "External")
            .withProperty("projectforge.app.myapp.url", "https://user:pw@myapp.example.org")
            .withProperty("projectforge.app.myapp.tokenSecret", "the-secret")
            .withProperty("projectforge.app.myapp.startTimeoutSeconds", "60")
            .withProperty("projectforge.app.myapp.roles.READER", " readers ")
            .withProperty("projectforge.app.myapp.roles.OTHER", "others")
            .withProperty("projectforge.app.myapp.machine.allowedNetworks", "10.8.0.0/16")
        val settings = ExternalAppSettings.of(descriptor, environment)
        assertEquals(AppMode.EXTERNAL, settings.mode)
        assertEquals(60, settings.startTimeoutSeconds)
        assertEquals(mapOf("READER" to "readers"), settings.roles, "the roles of the descriptor only")
        assertEquals("10.8.0.0/16", settings.machineAllowedNetworks)
        assertTrue(!settings.toString().contains("the-secret") && !settings.toString().contains("pw"), settings.toString())

        for ((name, value) in listOf("mode" to "on", "mode" to "external", "startTimeoutSeconds" to "0", "startTimeoutSeconds" to "x")) {
            assertThrows<IllegalArgumentException>("$name=$value") {
                ExternalAppSettings.of(descriptor, MockEnvironment().withProperty("projectforge.app.myapp.$name", value))
            }
        }
        assertEquals(AppMode.OFF, ExternalAppSettings.of(descriptor, MockEnvironment().withProperty("projectforge.app.myapp.mode", "off")).mode)
    }

    @Test
    fun `the apps on the class path, one per id and machine prefix`() {
        fun jar(name: String, values: Map<String, String>): File = File(dir, name).also {
            File(it, ExternalAppDescriptor.PATH).apply { parentFile.mkdirs() }
                .writeText(values.entries.joinToString("\n") { e -> "${e.key}=${e.value}" })
        }
        val dirs = listOf(
            jar("a", valid),
            jar("b", valid + ("name" to "Twice")), // The same id.
            jar("c", valid + mapOf("id" to "otherapp")), // The same machine prefix.
            jar("d", valid + mapOf("id" to "thirdapp", "machine.prefix" to "/rsApiKey/third/")),
            jar("e", valid + ("id" to "Invalid")),
        )
        val apps = URLClassLoader(dirs.map { it.toURI().toURL() }.toTypedArray(), null).use { ExternalAppRegistry.discover(it) }
        assertEquals(listOf("myapp", "thirdapp"), apps.map { it.id })
        assertEquals("My App", apps.first().info.name)
    }
}
