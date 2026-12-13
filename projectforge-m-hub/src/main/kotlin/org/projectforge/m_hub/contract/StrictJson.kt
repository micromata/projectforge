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

package org.projectforge.m_hub.contract

import tools.jackson.core.JacksonException
import tools.jackson.core.JsonParser
import tools.jackson.core.JsonToken
import tools.jackson.core.ObjectReadContext
import tools.jackson.core.json.JsonFactory
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

/**
 * A JSON value of a token, a JWK Set or a call of the platform contract, as strict as the contract needs it
 * (docs/platform-contract.md, section 3.1): an object never has a member twice, an integer keeps its text (so that
 * `-0` and `1.0` can be refused and `7` equals `"7"`), and the input is valid UTF-8.
 */
sealed interface JsonValue {
    data class Obj(val members: Map<String, JsonValue>) : JsonValue
    data class Arr(val elements: List<JsonValue>) : JsonValue
    data class Str(val value: String) : JsonValue

    /** A number with its text as written; [integral] for a JSON integer (no fraction, no exponent). */
    data class Num(val text: String, val integral: Boolean) : JsonValue
    data class Bool(val value: Boolean) : JsonValue
    data object Null : JsonValue
}

class JsonFormatException(message: String) : Exception(message)

/**
 * The strict JSON reader of the contract.
 */
object StrictJson {
    /** The deepest nesting of arrays and objects accepted in a token. */
    const val TOKEN_MAX_DEPTH = 8

    private val factory: JsonFactory = JsonFactory.builder().build()

    /**
     * Decodes [data] as one JSON value (an object or anything else), [maxDepth] the deepest nesting of arrays and
     * objects accepted. Invalid UTF-8, a member twice, data after the value or a deeper nesting is an error.
     */
    fun parse(data: ByteArray, maxDepth: Int = Int.MAX_VALUE): JsonValue {
        val text = decodeUtf8(data)
        try {
            factory.createParser(ObjectReadContext.empty(), text).use { parser ->
                val first = parser.nextToken() ?: throw JsonFormatException("no JSON value")
                val value = read(parser, first, 0, maxDepth)
                if (parser.nextToken() != null) {
                    throw JsonFormatException("data after the value")
                }
                return value
            }
        } catch (ex: JacksonException) {
            throw JsonFormatException("not JSON: ${ex.originalMessage}")
        }
    }

    /** Decodes [data] as a JSON object, see [parse]. */
    fun parseObject(data: ByteArray, maxDepth: Int = Int.MAX_VALUE): JsonValue.Obj =
        parse(data, maxDepth) as? JsonValue.Obj ?: throw JsonFormatException("not a JSON object")

    /** Decodes [data] as UTF-8, refusing every byte sequence that isn't (it would become U+FFFD). */
    fun decodeUtf8(data: ByteArray): String {
        try {
            return StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(data))
                .toString()
        } catch (ex: CharacterCodingException) {
            throw JsonFormatException("not UTF-8")
        }
    }

    private fun read(parser: JsonParser, token: JsonToken, depth: Int, maxDepth: Int): JsonValue {
        return when (token) {
            JsonToken.START_OBJECT -> {
                if (depth + 1 > maxDepth) throw JsonFormatException("nested too deep")
                val members = LinkedHashMap<String, JsonValue>()
                while (true) {
                    val next = parser.nextToken() ?: throw JsonFormatException("unexpected end")
                    if (next == JsonToken.END_OBJECT) break
                    if (next != JsonToken.PROPERTY_NAME) throw JsonFormatException("a member name expected")
                    val name = parser.currentName()
                    val valueToken = parser.nextToken() ?: throw JsonFormatException("unexpected end")
                    val value = read(parser, valueToken, depth + 1, maxDepth)
                    if (members.put(name, value) != null) {
                        throw JsonFormatException("the member \"${Rules.short(name)}\" twice")
                    }
                }
                JsonValue.Obj(members)
            }

            JsonToken.START_ARRAY -> {
                if (depth + 1 > maxDepth) throw JsonFormatException("nested too deep")
                val elements = ArrayList<JsonValue>()
                while (true) {
                    val next = parser.nextToken() ?: throw JsonFormatException("unexpected end")
                    if (next == JsonToken.END_ARRAY) break
                    elements.add(read(parser, next, depth + 1, maxDepth))
                }
                JsonValue.Arr(elements)
            }

            JsonToken.VALUE_STRING -> JsonValue.Str(parser.string)
            JsonToken.VALUE_NUMBER_INT -> JsonValue.Num(parser.string, integral = true)
            JsonToken.VALUE_NUMBER_FLOAT -> JsonValue.Num(parser.string, integral = false)
            JsonToken.VALUE_TRUE -> JsonValue.Bool(true)
            JsonToken.VALUE_FALSE -> JsonValue.Bool(false)
            JsonToken.VALUE_NULL -> JsonValue.Null
            else -> throw JsonFormatException("unexpected $token")
        }
    }
}
