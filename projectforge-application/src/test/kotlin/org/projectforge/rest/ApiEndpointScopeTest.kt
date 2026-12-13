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


package org.projectforge.rest

import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test
import org.projectforge.rest.api.ApiKeyScopeRequired
import org.projectforge.rest.api.ApiMeRest
import org.projectforge.rest.api.ApiPaths
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider
import org.springframework.core.annotation.AnnotatedElementUtils
import org.springframework.core.type.filter.AnnotationTypeFilter
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/**
 * Every endpoint of the api ([ApiPaths.V1]) declares the scope it needs ([ApiKeyScopeRequired]). The
 * ApiKeyScopeInterceptor refuses an endpoint without one anyway (deny by default), this test tells the developer
 * before a client does. And no endpoint outside the api pretends to be one: an api key isn't accepted there.
 * The paths of the platform contract ([ApiPaths.PLATFORM]) are no api of api keys: they authenticate by the tokens
 * of the Micromata Hub, so only the endpoints of the module projectforge-m-hub may be there.
 *
 * Runs here and not in projectforge-rest because this module has all plugins on its class path.
 */
class ApiEndpointScopeTest {
    @Test
    fun allApiEndpointsDeclareScope() {
        val provider = ClassPathScanningCandidateComponentProvider(false)
        provider.addIncludeFilter(AnnotationTypeFilter(RestController::class.java))
        val missing = mutableListOf<String>()
        val misplaced = mutableListOf<String>()
        val platformOutsideHub = mutableListOf<String>()
        val apiClasses = mutableListOf<Class<*>>()
        provider.findCandidateComponents("org.projectforge").forEach { definition ->
            val clazz = Class.forName(definition.beanClassName)
            val classPaths = AnnotatedElementUtils.findMergedAnnotation(clazz, RequestMapping::class.java)?.path
                ?.toList()?.ifEmpty { null } ?: listOf("")
            val classScope = AnnotatedElementUtils.findMergedAnnotation(clazz, ApiKeyScopeRequired::class.java)
            clazz.methods.filter { !it.isSynthetic && !it.isBridge }.forEach { method ->
                val mapping = AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping::class.java)
                    ?: return@forEach
                val methodPaths = mapping.path.toList().ifEmpty { listOf("") }
                val paths = classPaths.flatMap { c -> methodPaths.map { m -> "$c/$m".replace("//", "/") } }
                if (paths.any { ApiPaths.isPlatformPath(it) || it == ApiPaths.PLATFORM }) {
                    if (!clazz.name.startsWith("org.projectforge.m_hub.") || scope(method, classScope) != null) {
                        platformOutsideHub.add("${clazz.name}#${method.name} $paths")
                    }
                    return@forEach
                }
                val isApi = paths.any { it.startsWith("${ApiPaths.V1}/") || it == ApiPaths.V1 }
                val scope = scope(method, classScope)
                if (isApi) {
                    apiClasses.add(clazz)
                    if (scope == null) missing.add("${clazz.name}#${method.name} $paths")
                } else if (scope != null) {
                    misplaced.add("${clazz.name}#${method.name} $paths")
                }
            }
        }
        Assertions.assertTrue(apiClasses.contains(ApiMeRest::class.java), "Scanning found no api endpoint, broken?")
        Assertions.assertTrue(missing.isEmpty(), "Api endpoints without @ApiKeyScopeRequired:\n${missing.joinToString("\n")}")
        Assertions.assertTrue(
            platformOutsideHub.isEmpty(),
            "Endpoints below ${ApiPaths.PLATFORM} (no api keys there) outside org.projectforge.m_hub, or with a scope:\n" +
                    platformOutsideHub.joinToString("\n"),
        )
        Assertions.assertTrue(
            misplaced.isEmpty(),
            "@ApiKeyScopeRequired outside ${ApiPaths.V1} (api keys are accepted only there):\n${misplaced.joinToString("\n")}",
        )
    }

    private fun scope(method: java.lang.reflect.Method, classScope: ApiKeyScopeRequired?): ApiKeyScopeRequired? =
        AnnotatedElementUtils.findMergedAnnotation(method, ApiKeyScopeRequired::class.java) ?: classScope
}
