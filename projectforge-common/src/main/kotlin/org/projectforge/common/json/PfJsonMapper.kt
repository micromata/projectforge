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

package org.projectforge.common.json

import com.fasterxml.jackson.annotation.JsonAutoDetect
import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.PropertyAccessor
import tools.jackson.core.StreamReadConstraints
import tools.jackson.core.StreamWriteConstraints
import tools.jackson.core.json.JsonFactory
import tools.jackson.databind.MapperFeature
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.KotlinFeature
import tools.jackson.module.kotlin.KotlinModule

/**
 * The starting point of every Jackson mapper of ProjectForge.
 *
 * Jackson 3 changed many defaults (alphabetical property order, enums by `toString()`, dates as ISO strings,
 * `null` for primitives fails, final fields are no longer set, unknown properties are ignored, ...). ProjectForge
 * keeps the behaviour of Jackson 2 everywhere, so neither the REST api (next, React, the app) nor the JSON stored in
 * the database (user prefs, order book snapshots, polls, ...) changes. The fixtures of `Jackson2WireFormatTest` and
 * `RestJsonWireFormatTest` pin that.
 *
 * A mapper adds its own configuration (visibility, inclusion, modules) to [builder]; don't use
 * `JsonMapper.builder()`, `JsonMapper()` or `jacksonObjectMapper()`, they come with the defaults of Jackson 3.
 */
object PfJsonMapper {
    /** The maximum nesting depth of Jackson 2 (Jackson 3: 500) for reading and writing. */
    const val MAX_NESTING_DEPTH = 1000

    /**
     * A builder with the defaults of Jackson 2: [JsonMapper.builderWithJackson2Defaults], plus what that one leaves
     * at the Jackson 3 default: two mapper features and the maximum nesting depth ([MAX_NESTING_DEPTH]). The maximum
     * length of a string stays at Jackson 3's (100 MB, Jackson 2: 20 MB). No modules, see [kotlinModule].
     */
    @JvmStatic
    fun builder(): JsonMapper.Builder =
        JsonMapper.builder(
            JsonFactory.builderWithJackson2Defaults()
                .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(MAX_NESTING_DEPTH).build())
                .streamWriteConstraints(StreamWriteConstraints.builder().maxNestingDepth(MAX_NESTING_DEPTH).build())
                .build()
        )
            .configureForJackson2()
            .enable(MapperFeature.DEFAULT_VIEW_INCLUSION)
            .disable(MapperFeature.ALLOW_VOID_VALUED_PROPERTIES)

    /**
     * The Kotlin module as in Jackson 2: the module of Jackson 3 enables [KotlinFeature.SingletonSupport] and
     * [KotlinFeature.StrictNullChecks] by default.
     */
    @JvmStatic
    fun kotlinModule(): KotlinModule =
        KotlinModule.Builder()
            .disable(KotlinFeature.SingletonSupport)
            .disable(KotlinFeature.StrictNullChecks)
            .build()

    /**
     * Shared mapper without modules and configuration (a mapper is immutable and thread-safe in Jackson 3): for
     * trees ([JsonMapper.readTree], `createObjectNode`) and plain maps, lists and strings.
     */
    @JvmStatic
    val plain: JsonMapper = builder().build()

    /** Like [plain], with the [kotlinModule]: for Kotlin classes without any further configuration. */
    @JvmStatic
    val kotlin: JsonMapper = builder().addModule(kotlinModule()).build()
}

/**
 * Only fields are (de)serialized, whatever their visibility; getters and setters are ignored. Was
 * `mapper.setVisibility(PropertyAccessor.ALL, NONE)` + `setVisibility(PropertyAccessor.FIELD, ANY)` in Jackson 2.
 */
fun JsonMapper.Builder.fieldsOnly(): JsonMapper.Builder =
    changeDefaultVisibility {
        it.withVisibility(PropertyAccessor.ALL, JsonAutoDetect.Visibility.NONE)
            .withVisibility(PropertyAccessor.FIELD, JsonAutoDetect.Visibility.ANY)
    }

/**
 * The default inclusion of properties and of the contents of maps and references. Was
 * `setDefaultPropertyInclusion(include)` / `setSerializationInclusion(include)` in Jackson 2 (both set value and
 * content inclusion).
 */
fun JsonMapper.Builder.inclusion(include: JsonInclude.Include): JsonMapper.Builder =
    changeDefaultPropertyInclusion { JsonInclude.Value.construct(include, include) }
