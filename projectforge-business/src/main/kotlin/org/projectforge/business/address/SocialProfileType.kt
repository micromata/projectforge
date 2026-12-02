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

import org.projectforge.common.i18n.I18nEnum

/**
 * The networks of a social media profile of an address ([SocialProfile]). [vCardType] is the type parameter of
 * the vCard property `X-SOCIALPROFILE` (as Apple Contacts writes it).
 */
enum class SocialProfileType(val key: String, val vCardType: String) : I18nEnum {
    LINKEDIN("linkedin", "linkedin"),
    XING("xing", "xing"),
    INSTAGRAM("instagram", "instagram"),
    FACEBOOK("facebook", "facebook"),
    X("x", "twitter"),
    MASTODON("mastodon", "mastodon"),
    BLUESKY("bluesky", "bluesky"),
    GITHUB("github", "github"),
    YOUTUBE("youtube", "youtube"),
    TIKTOK("tiktok", "tiktok"),
    OTHER("other", "other");

    override val i18nKey: String
        get() = "address.socialProfile.type.$key"

    companion object {
        /** The type of a stored name or a vCard type parameter (case-insensitive); unknown or blank: [OTHER]. */
        fun of(value: String?): SocialProfileType {
            val str = value?.trim()?.lowercase()
            if (str.isNullOrEmpty()) {
                return OTHER
            }
            return entries.find { it.name.lowercase() == str || it.key == str || it.vCardType == str }
                ?: when (str) {
                    "x.com", "twitter.com" -> X
                    "bsky" -> BLUESKY
                    else -> OTHER
                }
        }

        /** The network a profile url points to (by its host), null if none known. */
        fun ofUrl(url: String?): SocialProfileType? {
            val host = SocialProfile.hostOf(url) ?: return null
            return HOSTS.entries.find { (suffix, _) -> host == suffix || host.endsWith(".$suffix") }?.value
        }

        private val HOSTS = linkedMapOf(
            "linkedin.com" to LINKEDIN,
            "xing.com" to XING,
            "instagram.com" to INSTAGRAM,
            "facebook.com" to FACEBOOK,
            "x.com" to X,
            "twitter.com" to X,
            "bsky.app" to BLUESKY,
            "github.com" to GITHUB,
            "youtube.com" to YOUTUBE,
            "tiktok.com" to TIKTOK,
        )
    }
}
