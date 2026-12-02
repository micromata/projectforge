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

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.projectforge.business.address.vcard.VCardUtils
import org.projectforge.business.test.TestSetup
import java.nio.charset.StandardCharsets

class SocialProfileTest {
    @Test
    fun `json is written without blank entries and duplicates and read again`() {
        val address = AddressDO()
        address.writeSocialProfiles(
            listOf(
                SocialProfile(SocialProfileType.LINKEDIN, " jane-doe "),
                SocialProfile(SocialProfileType.XING, " "),
                SocialProfile(SocialProfileType.LINKEDIN, "jane-doe"),
                SocialProfile(SocialProfileType.INSTAGRAM, "https://www.instagram.com/jane"),
            )
        )
        assertEquals(
            listOf(
                SocialProfile(SocialProfileType.LINKEDIN, "jane-doe"),
                SocialProfile(SocialProfileType.INSTAGRAM, "https://www.instagram.com/jane"),
            ),
            address.readSocialProfiles(),
        )
        address.writeSocialProfiles(emptyList())
        assertNull(address.socialProfiles)
        // Unknown networks are OTHER, not readable json is no profile.
        assertEquals(
            listOf(SocialProfile(SocialProfileType.OTHER, "x")),
            SocialProfile.read("""[{"type":"UNKNOWN","value":"x"},{"type":"LINKEDIN"}]"""),
        )
        assertTrue(SocialProfile.read("{no json").isEmpty())
    }

    @Test
    fun `href of urls and handles`() {
        fun href(type: SocialProfileType, value: String) = SocialProfile.hrefOf(type, value)
        assertEquals("https://www.linkedin.com/in/jane-doe", href(SocialProfileType.LINKEDIN, "jane-doe"))
        assertEquals("https://www.linkedin.com/in/jane-doe", href(SocialProfileType.LINKEDIN, "@jane-doe"))
        assertEquals("https://www.xing.com/profile/Jane_Doe", href(SocialProfileType.XING, "Jane_Doe"))
        assertEquals("https://www.youtube.com/@jane", href(SocialProfileType.YOUTUBE, "jane"))
        assertEquals("https://bsky.app/profile/jane.bsky.social", href(SocialProfileType.BLUESKY, "jane.bsky.social"))
        assertEquals("https://mastodon.social/@jane", href(SocialProfileType.MASTODON, "@jane@mastodon.social"))
        assertEquals("http://example.org/jane", href(SocialProfileType.OTHER, "http://example.org/jane"))
        assertEquals("https://www.xing.com/profile/x", href(SocialProfileType.XING, "www.xing.com/profile/x"))
        // No link for anything else:
        assertNull(href(SocialProfileType.OTHER, "jane"))
        assertNull(href(SocialProfileType.MASTODON, "jane"))
        assertNull(href(SocialProfileType.LINKEDIN, "javascript:alert(1)"))
        assertNull(href(SocialProfileType.LINKEDIN, "jane doe"))
        assertNull(href(SocialProfileType.OTHER, "javascript://example.org/%0aalert(1)"))
    }

    @Test
    fun `text form and network of urls`() {
        val list = listOf(
            SocialProfile(SocialProfileType.LINKEDIN, "jane-doe"),
            SocialProfile(SocialProfileType.OTHER, "https://example.org/jane"),
        )
        val text = SocialProfile.toText(list)
        assertEquals("linkedin: jane-doe\nother: https://example.org/jane", text)
        assertEquals(list, SocialProfile.fromText(text))
        assertEquals(
            listOf(SocialProfile(SocialProfileType.XING, "https://www.xing.com/profile/Jane")),
            SocialProfile.fromText("https://www.xing.com/profile/Jane"),
        )
        assertEquals(SocialProfileType.LINKEDIN, SocialProfileType.ofUrl("https://de.linkedin.com/in/jane"))
        assertEquals(SocialProfileType.X, SocialProfileType.ofUrl("twitter.com/jane"))
        assertNull(SocialProfileType.ofUrl("https://www.example.org"))
        assertEquals(SocialProfileType.X, SocialProfileType.of("twitter"))
        assertEquals(
            list + SocialProfile(SocialProfileType.GITHUB, "jane"),
            SocialProfile.merge(list, listOf(SocialProfile(SocialProfileType.LINKEDIN, "jane-doe"), SocialProfile(SocialProfileType.GITHUB, "jane"))),
        )
    }

    @Test
    fun `vCard export and import`() {
        TestSetup.init()
        val address = AddressDO()
        address.name = "Doe"
        address.firstName = "Jane"
        address.writeSocialProfiles(
            listOf(
                SocialProfile(SocialProfileType.LINKEDIN, "jane-doe"),
                SocialProfile(SocialProfileType.OTHER, "jane"),
            )
        )
        val vcardString = VCardUtils.buildVCardString(address, org.projectforge.business.address.vcard.VCardVersion.V_3_0)
        assertTrue(vcardString.contains("X-SOCIALPROFILE;TYPE=linkedin:https://www.linkedin.com/in/jane-doe"), vcardString)
        assertTrue(vcardString.contains("X-SOCIALPROFILE;TYPE=other:jane"), vcardString)
        val parsed = VCardUtils.parseFromByteArray(vcardString.toByteArray(StandardCharsets.UTF_8)).single()
        assertEquals(
            listOf(
                SocialProfile(SocialProfileType.LINKEDIN, "https://www.linkedin.com/in/jane-doe"),
                SocialProfile(SocialProfileType.OTHER, "jane"),
            ),
            parsed.readSocialProfiles(),
        )
    }

    @Test
    fun `re-import of an exported vCard doesn't double a profile typed as user name`() {
        TestSetup.init()
        val address = AddressDO()
        address.name = "Doe"
        address.writeSocialProfiles(listOf(SocialProfile(SocialProfileType.LINKEDIN, "jane-doe")))
        val vcardString = VCardUtils.buildVCardString(address, org.projectforge.business.address.vcard.VCardVersion.V_3_0)
        val parsed = VCardUtils.parseFromByteArray(vcardString.toByteArray(StandardCharsets.UTF_8)).single()
        val merged = SocialProfile.merge(address.readSocialProfiles(), parsed.readSocialProfiles())
        assertEquals(listOf(SocialProfile(SocialProfileType.LINKEDIN, "jane-doe")), merged)
        assertTrue(SocialProfile.added(address.readSocialProfiles(), parsed.readSocialProfiles()).isEmpty())
        // Another network with the same name is another profile:
        assertEquals(
            listOf(SocialProfile(SocialProfileType.XING, "jane-doe")),
            SocialProfile.added(address.readSocialProfiles(), listOf(SocialProfile(SocialProfileType.XING, "jane-doe"))),
        )
        assertTrue(SocialProfile.hasPath("https://www.linkedin.com/in/jane"))
        assertTrue(!SocialProfile.hasPath("github.com"))
        assertTrue(!SocialProfile.hasPath("https://github.com/"))
    }

    @Test
    fun `vCard import of Apple Contacts and RFC 9554`() {
        val vcf = """
            BEGIN:VCARD
            VERSION:3.0
            N:Doe;Jane;;;
            FN:Jane Doe
            X-SOCIALPROFILE;type=linkedin;x-user=jane-doe:http://www.linkedin.com/in/jane-doe
            X-SOCIALPROFILE;type=twitter;x-user=janedoe:x-apple:janedoe
            X-SOCIALPROFILE:https://github.com/janedoe
            END:VCARD
        """.trimIndent().replace("\n", "\r\n")
        val parsed = VCardUtils.parseFromByteArray(vcf.toByteArray(StandardCharsets.UTF_8)).single()
        assertEquals(
            listOf(
                SocialProfile(SocialProfileType.LINKEDIN, "http://www.linkedin.com/in/jane-doe"),
                SocialProfile(SocialProfileType.X, "janedoe"),
                SocialProfile(SocialProfileType.GITHUB, "https://github.com/janedoe"),
            ),
            parsed.readSocialProfiles(),
        )
        val vcf4 = """
            BEGIN:VCARD
            VERSION:4.0
            FN:Jane Doe
            SOCIALPROFILE;SERVICE-TYPE=Mastodon:https://mastodon.social/@jane
            END:VCARD
        """.trimIndent().replace("\n", "\r\n")
        val parsed4 = VCardUtils.parseFromByteArray(vcf4.toByteArray(StandardCharsets.UTF_8)).single()
        assertEquals(
            listOf(SocialProfile(SocialProfileType.MASTODON, "https://mastodon.social/@jane")),
            parsed4.readSocialProfiles(),
        )
    }

    @Test
    fun `text parser takes profile urls as social profiles, not as website`() {
        val result = AddressTextParser.parseAddressText(
            """
            Jane Doe
            Example GmbH
            www.example.com
            https://www.linkedin.com/in/jane-doe
            """.trimIndent()
        )
        assertEquals("www.example.com", result.website)
        assertEquals("linkedin: https://www.linkedin.com/in/jane-doe", result.socialProfiles)

        // Website and profile in one line; a mention of a network without path is no profile.
        val line = AddressTextParser.parseAddressText(
            """
            Jane Doe
            www.acme.de | linkedin.com/company/acme
            Contributor at github.com
            """.trimIndent()
        )
        assertEquals("www.acme.de", line.website)
        assertEquals("linkedin: linkedin.com/company/acme", line.socialProfiles)
    }
}
