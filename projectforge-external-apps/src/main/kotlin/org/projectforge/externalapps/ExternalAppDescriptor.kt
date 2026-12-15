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

import org.projectforge.menu.builder.MenuItemDefId
import java.io.InputStream
import java.util.Properties

/**
 * What ProjectForge needs to know of an external app (dev-docs/external-apps.md): `META-INF/projectforge/app.properties`
 * in its jar, found on the class path ([ExternalAppRegistry]). Whatever only the app needs is in its own settings file.
 *
 * - `id`: `[a-z][a-z0-9]{1,30}`, not a path of ProjectForge nor the id of another plugin: the pages below `/<id>/`, the settings
 *   `projectforge.app.<id>.*`, the plugin id (plugin administration, `projectforge.plugins.ensure-active`,
 *   `projectforge.features.disabled`), the audience of its tokens, the data below `<base dir>/apps/<id>/`.
 * - `name`, `description`: the plugin administration.
 * - `i18n.bundle` (optional): a resource bundle of the jar; `title.key`: the menu entry and the tile of the system status.
 * - `menu.group`: the menu group ([MenuItemDefId], `MISC` by default); the entry opens `/<id>/` in a window of its own.
 * - `roles`: the names of the roles (comma separated), each given to the members of a group of ProjectForge
 *   (`projectforge.app.<id>.roles.<role>`).
 * - `machine.prefix` (optional): a path below `/rsApiKey/`, passed through to `/apikey/v1/` of the app (calls with a key);
 *   `machine.public` (optional): paths below it the app answers to a GET without a key.
 * - `binary`: the binaries in the jar, `<binary>-<os>-<arch>.gz` with its `.sha256`, `version.txt` beside them.
 */
class ExternalAppDescriptor(
    val id: String,
    val name: String,
    val description: String,
    val i18nBundle: String?,
    val titleKey: String,
    val menuGroup: MenuItemDefId,
    val roles: List<String>,
    val machinePrefix: String?,
    val machinePublic: List<String>,
    val binary: String,
) {
    /** The path of the pages below the origin of ProjectForge, without the slash at the end. */
    val prefix: String
        get() = "/$id"

    override fun toString(): String = "ExternalAppDescriptor(id=$id, name=$name, roles=$roles, machinePrefix=$machinePrefix, binary=$binary)"

    companion object {
        const val PATH = "META-INF/projectforge/app.properties"

        private val ID = Regex("""[a-z][a-z0-9]{1,30}""")

        /** First segments of ProjectForge's own paths (lower case): never the id of an app. */
        private val RESERVED_IDS = setOf(
            "rs", "rspublic", "rsapikey", "next", "wa", "react", "secure", "public", "export", "carddav", "actuator",
            "error", "static", "assets", "images", "styles", "fonts", "scripts", "api", "login", "logout", "oauth2",
            "saml2", "idp", "setup", "healthz", "readyz", "directory", "apps", "photos",
        )

        /** Prefixes of paths the CardDAV filter takes (`CardDavFilter.handledByCardDavFilter`: e.g. a PUT below `users`). */
        private val RESERVED_ID_PREFIXES = listOf("users", "principals")

        private val ROLE = Regex("""[A-Z][A-Z0-9_]{0,63}""")
        private val KEY = Regex("""[A-Za-z0-9_][A-Za-z0-9_.-]{0,199}""")
        private val BUNDLE = Regex("""[A-Za-z0-9_][A-Za-z0-9_.]{0,199}""")
        private val MACHINE_PREFIX = Regex("""/rsApiKey(/[A-Za-z0-9_-]+)+/""")
        private val BINARY = Regex("""[A-Za-z0-9_-][A-Za-z0-9._-]*(/[A-Za-z0-9_-][A-Za-z0-9._-]*)*""")
        private const val MAX_TEXT = 200

        /** Reads a descriptor; an [IllegalArgumentException] naming [source] and the setting if it isn't valid. */
        fun read(input: InputStream, source: String): ExternalAppDescriptor {
            val properties = Properties()
            input.use { properties.load(it.reader(Charsets.UTF_8)) }
            fun value(name: String): String? = properties.getProperty(name)?.trim()?.takeIf { it.isNotEmpty() }
            fun fail(name: String, why: String): Nothing = throw IllegalArgumentException("$source: $name $why.")
            fun required(name: String): String = value(name) ?: fail(name, "missing")
            fun text(name: String): String = required(name).also {
                if (it.length > MAX_TEXT || it.any { c -> c.isISOControl() }) fail(name, "not a short text")
            }
            fun list(name: String): List<String> = value(name)?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()

            val id = required("id")
            if (!ID.matches(id) || id in RESERVED_IDS || RESERVED_ID_PREFIXES.any { id.startsWith(it) }) {
                fail("id", "not of [a-z][a-z0-9]{1,30} or a path of ProjectForge")
            }
            val roles = list("roles")
            roles.firstOrNull { !ROLE.matches(it) }?.let { fail("roles", "with a name not of [A-Z][A-Z0-9_]*: ${it.take(70)}") }
            if (roles.size != roles.distinct().size) fail("roles", "with a name twice")
            val machinePrefix = value("machine.prefix")
            if (machinePrefix != null && !MACHINE_PREFIX.matches(machinePrefix)) fail("machine.prefix", "not a path /rsApiKey/.../")
            val machinePublic = list("machine.public")
            if (machinePublic.isNotEmpty() && machinePrefix == null) fail("machine.public", "without machine.prefix")
            machinePublic.firstOrNull { AppProxies.plainPath(it) == null }?.let { fail("machine.public", "with a path not plain") }
            val binary = required("binary")
            if (!BINARY.matches(binary) || binary.split('/').any { it == "." || it == ".." }) fail("binary", "not a plain path of the jar")
            val bundle = value("i18n.bundle")
            if (bundle != null && !BUNDLE.matches(bundle)) fail("i18n.bundle", "not the name of a resource bundle")
            val titleKey = required("title.key")
            if (!KEY.matches(titleKey)) fail("title.key", "not an i18n key")
            val group = value("menu.group") ?: MenuItemDefId.MISC.name
            val menuGroup = MenuItemDefId.entries.firstOrNull { it.name == group } ?: fail("menu.group", "not a menu group of ProjectForge")
            return ExternalAppDescriptor(
                id = id,
                name = text("name"),
                description = value("description")?.let { text("description") } ?: "",
                i18nBundle = bundle,
                titleKey = titleKey,
                menuGroup = menuGroup,
                roles = roles,
                machinePrefix = machinePrefix,
                machinePublic = machinePublic,
                binary = binary,
            )
        }
    }
}
