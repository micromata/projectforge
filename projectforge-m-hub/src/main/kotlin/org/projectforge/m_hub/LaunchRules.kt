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

/**
 * The rules of the launch (contract 6.1), the cases of `golden/launch-token.json` (`targets`, `origins`).
 */
object LaunchRules {
    /** The longest target accepted. */
    const val MAX_TARGET = 2048

    /** The longest body of the form accepted. */
    const val MAX_BODY = 8 * 1024

    /**
     * The location of the target of a launch below the base path [base]: the target if it is a path of the product
     * (the base path followed by `/`, printable ASCII without `//`, `\`, a segment `..` or a percent-encoded `.`, `/`
     * or `\`, at most [MAX_TARGET] bytes), else the start page (no open redirect).
     */
    fun target(base: String, target: String?): String {
        val start = base.removeSuffix("/") + "/"
        if (target == null || target.length > MAX_TARGET || !target.startsWith(start) || target.contains("//") ||
            target.contains('\\')
        ) return start
        // A control character, white space or a character beyond ASCII.
        if (target.any { it <= ' ' || it.code >= 0x7f }) return start
        val lower = target.lowercase()
        if (lower.contains("%2e") || lower.contains("%2f") || lower.contains("%5c")) return start
        val path = target.substringBefore('?').substringBefore('#')
        if (path.split('/').contains("..")) return start
        return target
    }

    /**
     * Whether the form is posted from a page of the platform: its `Origin` one of [origins] (compared exactly, one
     * header only); without one, only `Sec-Fetch-Site: same-origin`.
     */
    fun fromPlatform(originHeaders: List<String>, secFetchSite: String?, origins: Collection<String>): Boolean {
        if (originHeaders.isNotEmpty()) return originHeaders.size == 1 && originHeaders[0] in origins
        return secFetchSite == "same-origin"
    }

    /**
     * The fields of a form (`application/x-www-form-urlencoded`) of the body only, never of the url; null if malformed.
     */
    fun parseForm(body: String): Map<String, List<String>>? {
        val fields = LinkedHashMap<String, MutableList<String>>()
        if (body.isEmpty()) return fields
        for (pair in body.split('&')) {
            if (pair.isEmpty()) continue
            val name = decode(pair.substringBefore('=')) ?: return null
            val value = decode(if (pair.contains('=')) pair.substringAfter('=') else "") ?: return null
            fields.getOrPut(name) { mutableListOf() }.add(value)
        }
        return fields
    }

    /** Whether the query string has the parameter [name] (the token never comes by the url). */
    fun queryHas(queryString: String?, name: String): Boolean =
        queryString?.split('&')?.any { decode(it.substringBefore('=')) == name } == true

    private fun decode(s: String): String? = try {
        java.net.URLDecoder.decode(s, Charsets.UTF_8)
    } catch (ex: IllegalArgumentException) {
        null
    }
}
