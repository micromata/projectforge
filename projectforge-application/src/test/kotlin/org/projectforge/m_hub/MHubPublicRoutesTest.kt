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

package org.projectforge.m_hub

import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test
import org.projectforge.rest.core.AccessChecked
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider
import org.springframework.core.annotation.AnnotatedElementUtils
import org.springframework.core.type.filter.AnnotationTypeFilter
import org.springframework.util.ReflectionUtils
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/**
 * The routes of ProjectForge without a session in the Hub mode (contract 14.8, "Routes without a session": each route
 * with method and path in one table, pinned by the tests): every endpoint below `/rsPublic` or `/export` or declared
 * `PUBLIC` ([AccessChecked]) is listed in [ROUTES_FILE] as `on` (served in the Hub mode), `off` (`404`,
 * [MHubOffRoutes]) or `direct` (an endpoint of the Hub mode direct, `404` in the mode connector by itself). A new public
 * endpoint fails here until it is listed, and the list of [MHubOffRoutes] must answer exactly the `off` ones.
 *
 * Runs here and not in projectforge-m-hub because this module has all plugins on its class path.
 */
class MHubPublicRoutesTest {
    @Test
    fun `every route without a session is listed with its state in the Hub mode`() {
        val listed = readRoutes()
        val found = collectPublicRoutes()
        Assertions.assertEquals(
            found.joinToString("\n"), listed.keys.joinToString("\n"),
            "The routes without a session (found) and those of $ROUTES_FILE (listed) differ: list each with its state.",
        )
    }

    @Test
    fun `the off routes are those of the list, and only those`() {
        readRoutes().forEach { (route, state) ->
            val (method, path) = route.split(' ')
            val sample = path.replace("{", "x").replace("}", "x")
            val methods = if (method == "*") listOf("GET", "POST", "PUT", "DELETE") else listOf(method)
            methods.forEach { m ->
                Assertions.assertEquals(state == "off", MHubOffRoutes.isOff(m, sample), "$m $path: $state")
            }
        }
        // Not tricked by case or a trailing slash.
        Assertions.assertTrue(MHubOffRoutes.isOff("POST", "/rspublic/NEXTLOGIN/"))
        Assertions.assertTrue(MHubOffRoutes.isOff("GET", "/rsPublic/SETUP/status"))
        Assertions.assertFalse(MHubOffRoutes.isOff("GET", "/rsPublic/nextLogin/status"))
    }

    private fun collectPublicRoutes(): Set<String> {
        val provider = ClassPathScanningCandidateComponentProvider(false)
        provider.addIncludeFilter(AnnotationTypeFilter(RestController::class.java))
        val result = sortedSetOf<String>()
        provider.findCandidateComponents("org.projectforge").forEach { definition ->
            val clazz = Class.forName(definition.beanClassName)
            val classPaths = AnnotatedElementUtils.findMergedAnnotation(clazz, RequestMapping::class.java)?.path
                ?.takeIf { it.isNotEmpty() } ?: arrayOf("")
            val classPublic = AnnotatedElementUtils.findMergedAnnotation(clazz, AccessChecked::class.java)
                ?.value?.startsWith("PUBLIC") == true
            ReflectionUtils.getUniqueDeclaredMethods(clazz).forEach { method ->
                val mapping = AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping::class.java)
                    ?: return@forEach
                val access = AnnotatedElementUtils.findMergedAnnotation(method, AccessChecked::class.java)?.value
                val public = access?.startsWith("PUBLIC") ?: classPublic
                val methods = mapping.method.map { it.name }.ifEmpty { listOf("*") }
                for (classPath in classPaths) {
                    for (methodPath in mapping.path.ifEmpty { arrayOf("") }) {
                        val path = join(classPath, methodPath)
                        if (public || path.startsWith("/rsPublic/") || path.startsWith("/export/")) {
                            methods.forEach { result.add("$it $path") }
                        }
                    }
                }
            }
        }
        Assertions.assertTrue(result.size > 20, "Scanning found only ${result.size} routes, broken class path?")
        return result
    }

    private fun join(classPath: String, methodPath: String): String {
        val path = "/" + listOf(classPath, methodPath).map { it.trim('/') }.filter { it.isNotEmpty() }.joinToString("/")
        return path
    }

    /** The routes of [ROUTES_FILE]: `METHOD path state reason…`, `#` comments. */
    private fun readRoutes(): Map<String, String> {
        val stream = javaClass.getResourceAsStream("/$ROUTES_FILE")
            ?: throw IllegalStateException("$ROUTES_FILE not found on the class path.")
        val result = sortedMapOf<String, String>()
        stream.bufferedReader().useLines { lines ->
            lines.map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.forEach { line ->
                val parts = line.split(Regex("\\s+"), limit = 4)
                Assertions.assertTrue(parts.size == 4 && parts[2] in STATES, "A line of $ROUTES_FILE: $line")
                Assertions.assertNull(result.put("${parts[0]} ${parts[1]}", parts[2]), "Twice: $line")
            }
        }
        return result
    }

    companion object {
        private const val ROUTES_FILE = "m-hub-public-routes.txt"
        private val STATES = setOf("on", "off", "direct")
    }
}
