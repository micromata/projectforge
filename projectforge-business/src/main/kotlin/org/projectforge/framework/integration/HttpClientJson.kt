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

package org.projectforge.framework.integration

import org.projectforge.common.json.PfJsonMapper
import org.springframework.http.client.ClientHttpRequestFactory
import org.springframework.http.converter.HttpMessageConverter
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestTemplate
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.MapperFeature
import tools.jackson.databind.json.JsonMapper

/**
 * The JSON of the clients of remote systems (Keycloak, Authentik, Sipgate, the gateway, ...) that are built without
 * Spring Boot's `RestTemplateBuilder`.
 *
 * Their default converter used Spring's Jackson 2 default (`Jackson2ObjectMapperBuilder`): the defaults of Jackson 2,
 * unknown properties ignored, no default view inclusion, the Kotlin, java.time and parameter names modules. Spring 7's
 * default converter for Jackson 3 comes with the defaults of Jackson 3 (enums by `toString()`, `null` for primitives
 * fails, ...); this keeps the former behaviour (see [PfJsonMapper]).
 */
object HttpClientJson {
    @JvmStatic
    val mapper: JsonMapper = PfJsonMapper.builder()
        .addModule(PfJsonMapper.kotlinModule())
        .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
        .disable(MapperFeature.DEFAULT_VIEW_INCLUSION)
        .enable(MapperFeature.DETECT_PARAMETER_NAMES)
        .build()

    /** A [RestTemplate] with the [mapper] instead of Spring's default one. */
    @JvmStatic
    fun restTemplate(requestFactory: ClientHttpRequestFactory): RestTemplate =
        RestTemplate(requestFactory).also { replaceJsonConverter(it.messageConverters) }

    /** A [RestClient.Builder] with the [mapper] instead of Spring's default one. */
    @JvmStatic
    fun restClientBuilder(): RestClient.Builder =
        RestClient.builder().messageConverters { replaceJsonConverter(it) }

    private fun replaceJsonConverter(converters: MutableList<HttpMessageConverter<*>>) {
        val index = converters.indexOfFirst { it is JacksonJsonHttpMessageConverter }
        val converter = JacksonJsonHttpMessageConverter(mapper)
        if (index >= 0) converters[index] = converter else converters.add(converter)
    }
}
