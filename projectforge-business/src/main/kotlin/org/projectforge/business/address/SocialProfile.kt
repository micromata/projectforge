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

package org.projectforge.business.address

import com.fasterxml.jackson.annotation.JsonIgnore
import io.github.oshai.kotlinlogging.KotlinLogging
import org.projectforge.framework.json.JsonUtils

private val log = KotlinLogging.logger {}

/**
 * A social media profile of an address (or a business card): the network and the profile, as typed by the user —
 * an url (`https://www.linkedin.com/in/jane-doe`) or a handle (`jane-doe`, `@jane@mastodon.social`).
 * The profiles of an address are stored as json in [AddressDO.socialProfiles] ([read], [write]).
 */
class SocialProfile(
    var type: SocialProfileType = SocialProfileType.OTHER,
    var value: String? = null,
) {
    /** The link to the profile, null if the value is neither an http(s) url nor a handle of the network. */
    @get:JsonIgnore
    val href: String?
        get() = hrefOf(type, value)

    override fun equals(other: Any?): Boolean =
        other is SocialProfile && other.type == type && other.value == value

    override fun hashCode(): Int = 31 * type.hashCode() + (value?.hashCode() ?: 0)

    override fun toString(): String = "$type: $value"

    companion object {
        const val MAX_VALUE_LENGTH = 500
        const val MAX_ENTRIES = 20

        /** The length of the column [AddressDO.socialProfiles]: the json of [write] must fit in. */
        const val MAX_JSON_LENGTH = 10000

        private val HANDLE_REGEX = Regex("""^[\p{L}\p{N}._-]+$""")
        private val MASTODON_REGEX = Regex("""^@?([\p{L}\p{N}._-]+)@([A-Za-z0-9.-]+\.[A-Za-z]{2,})$""")
        private val URL_REGEX = Regex("""^https?://[^\s/$.?#][^\s]*$""", RegexOption.IGNORE_CASE)

        /** A domain without scheme, like `www.linkedin.com/in/jane`: a path or a known host is required. */
        private val SCHEMELESS_URL_REGEX = Regex("""^(www\.)?[A-Za-z0-9-]+(\.[A-Za-z0-9-]+)*\.[A-Za-z]{2,}/\S*$""")

        /**
         * The profiles of the given json (of [write]); entries without value are dropped, unknown networks are
         * [SocialProfileType.OTHER]. Not readable json gives an empty list (logged).
         */
        fun read(json: String?): List<SocialProfile> {
            if (json.isNullOrBlank()) {
                return emptyList()
            }
            return try {
                val list = JsonUtils.fromJson(json, List::class.java, failOnUnknownProps = false) ?: return emptyList()
                list.mapNotNull { entry ->
                    val map = entry as? Map<*, *> ?: return@mapNotNull null
                    val value = (map["value"] as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                    SocialProfile(SocialProfileType.of(map["type"] as? String), value)
                }
            } catch (ex: Exception) {
                log.error { "Social profiles not readable: ${ex.message}" }
                emptyList()
            }
        }

        /** The json of the given profiles: trimmed, the ones without value and duplicates dropped; null if none. */
        fun write(list: Collection<SocialProfile>?): String? {
            val cleaned = clean(list)
            if (cleaned.isEmpty()) {
                return null
            }
            return JsonUtils.toJson(cleaned.map { mapOf("type" to it.type.name, "value" to it.value) })
        }

        /**
         * Trimmed, the ones without value and duplicates dropped, in the given order. A duplicate is a profile of
         * the same network with the same link ([sameKey]): `jane-doe` and the url a vCard export made of it are one.
         */
        fun clean(list: Collection<SocialProfile>?): List<SocialProfile> {
            return list.orEmpty().mapNotNull { profile ->
                val value = profile.value?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                SocialProfile(profile.type, value)
            }.distinctBy { sameKey(it) }
        }

        /**
         * Identifies a profile regardless of its spelling: the network and its link (without scheme, `www.` and
         * a trailing slash, lower case), or the value if it has no link.
         */
        fun sameKey(profile: SocialProfile): String {
            val href = profile.href
            val id = if (href != null) {
                href.lowercase().removePrefix("https://").removePrefix("http://").removePrefix("www.").trimEnd('/')
            } else {
                profile.value?.trim()?.lowercase() ?: ""
            }
            return "${profile.type.name}|$id"
        }

        /** The ones of [offered] not in [existing] yet (see [sameKey]). */
        fun added(existing: Collection<SocialProfile>?, offered: Collection<SocialProfile>?): List<SocialProfile> {
            val keys = clean(existing).map { sameKey(it) }.toSet()
            return clean(offered).filter { sameKey(it) !in keys }
        }

        /**
         * The link to a profile: an http(s) url as it is, an url without scheme (`www.xing.com/profile/x`) with
         * `https://`, a handle expanded by the network (`jane-doe` → `https://www.linkedin.com/in/jane-doe`). Null
         * for anything else, e.g. a `javascript:` url: the value is free text and must never become such a link.
         */
        fun hrefOf(type: SocialProfileType, value: String?): String? {
            val str = value?.trim()
            if (str.isNullOrEmpty() || str.length > MAX_VALUE_LENGTH) {
                return null
            }
            if (URL_REGEX.matches(str)) {
                return str
            }
            if (SCHEMELESS_URL_REGEX.matches(str)) {
                return "https://$str"
            }
            if (type == SocialProfileType.MASTODON) {
                MASTODON_REGEX.matchEntire(str)?.let { match ->
                    return "https://${match.groupValues[2]}/@${match.groupValues[1]}"
                }
                return null
            }
            val handle = str.removePrefix("@")
            if (!HANDLE_REGEX.matches(handle)) {
                return null
            }
            return when (type) {
                SocialProfileType.LINKEDIN -> "https://www.linkedin.com/in/$handle"
                SocialProfileType.XING -> "https://www.xing.com/profile/$handle"
                SocialProfileType.INSTAGRAM -> "https://www.instagram.com/$handle"
                SocialProfileType.FACEBOOK -> "https://www.facebook.com/$handle"
                SocialProfileType.X -> "https://x.com/$handle"
                SocialProfileType.BLUESKY -> "https://bsky.app/profile/$handle"
                SocialProfileType.GITHUB -> "https://github.com/$handle"
                SocialProfileType.YOUTUBE -> "https://www.youtube.com/@$handle"
                SocialProfileType.TIKTOK -> "https://www.tiktok.com/@$handle"
                else -> null
            }
        }

        /**
         * The profiles as text, one per line, `<network>: <value>` (`linkedin: https://…`): the form the text
         * parser and the vCard import offer and compare them in. See [fromText].
         */
        fun toText(list: Collection<SocialProfile>?): String =
            clean(list).joinToString("\n") { "${it.type.key}: ${it.value}" }

        /**
         * The profiles of [toText]. A line without a known network in front is a profile of the network its url
         * points to ([SocialProfileType.ofUrl]), else [SocialProfileType.OTHER].
         */
        fun fromText(text: String?): List<SocialProfile> {
            return clean(text.orEmpty().lines().mapNotNull { rawLine ->
                val line = rawLine.trim().takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                TEXT_LINE_REGEX.matchEntire(line)?.let { match ->
                    SocialProfileType.entries.find { it.key == match.groupValues[1].lowercase() }?.let { type ->
                        return@mapNotNull SocialProfile(type, match.groupValues[2])
                    }
                }
                SocialProfile(SocialProfileType.ofUrl(line) ?: SocialProfileType.OTHER, line)
            })
        }

        /** The given profiles followed by the added ones they don't have yet (same network and value). */
        fun merge(existing: Collection<SocialProfile>?, added: Collection<SocialProfile>?): List<SocialProfile> =
            clean(existing.orEmpty() + added.orEmpty()).take(MAX_ENTRIES)

        private val TEXT_LINE_REGEX = Regex("""^([A-Za-z]+):\s+(.+)$""")

        /** True if the url (with or without scheme) has a path after its host, e.g. `linkedin.com/in/jane`. */
        fun hasPath(url: String?): Boolean {
            val str = url?.trim()?.removePrefix("https://")?.removePrefix("http://") ?: return false
            return str.substringAfter('/', "").trim('/').isNotEmpty()
        }

        /** The host of an url (with or without scheme), lowercase without `www.`; null if none. */
        internal fun hostOf(url: String?): String? {
            var str = url?.trim()?.lowercase() ?: return null
            str = str.removePrefix("https://").removePrefix("http://")
            val host = str.substringBefore('/').substringBefore('?').substringBefore('#').substringBefore(':')
            if (!host.contains('.') || host.any { it.isWhitespace() || it == '@' }) {
                return null
            }
            return host.removePrefix("www.")
        }
    }
}
