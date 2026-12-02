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

package org.projectforge.rest.dto

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.projectforge.business.address.AddressDO
import org.projectforge.business.address.AddressbookDO
import org.projectforge.business.address.SocialProfile
import org.projectforge.business.address.SocialProfileType
import org.projectforge.framework.persistence.user.entities.PFUserDO
import org.projectforge.business.test.AbstractTestBase

class AddressDtoTest : AbstractTestBase() {

    @Test
    fun dtoTest() {
        val src = AddressDO()
        src.firstName = "Kai"
        src.uid = "42"
        src.id = 1
        val addressbook = AddressbookDO()
        val user = PFUserDO()
        user.id = 3
        user.username = "kai"
        user.email = "email"
        addressbook.id = 8
        addressbook.description = "Description"
        addressbook.title = "Title"
        addressbook.owner = user
        src.add(addressbook)
        src.writeSocialProfiles(listOf(SocialProfile(SocialProfileType.LINKEDIN, "kai")))
        val dest = Address()
        dest.copyFrom(src)

        assertEquals("Kai", dest.firstName)
        assertEquals(1, dest.id)
        assertEquals(1, dest.addressbookList?.size)
        // Json in the entity, a list in the DTO:
        assertEquals(listOf(SocialProfile(SocialProfileType.LINKEDIN, "kai")), dest.socialProfiles)
        dest.socialProfiles!!.add(SocialProfile(SocialProfileType.XING, " Kai_R "))

        val addressDO = AddressDO()
        dest.copyTo(addressDO)
        assertEquals("Kai", addressDO.firstName)
        assertEquals(1, addressDO.id)
        assertEquals(1, addressDO.addressbookList?.size)
        assertEquals(
            listOf(SocialProfile(SocialProfileType.LINKEDIN, "kai"), SocialProfile(SocialProfileType.XING, "Kai_R")),
            addressDO.readSocialProfiles(),
        )
        // Not posted (null): the stored profiles stay.
        dest.socialProfiles = null
        dest.copyTo(addressDO)
        assertEquals(2, addressDO.readSocialProfiles().size)
        dest.socialProfiles = mutableListOf()
        dest.copyTo(addressDO)
        assertEquals(null, addressDO.socialProfiles)
    }

    @Test
    fun `vCard import flags only profiles it adds`() {
        val stored = org.projectforge.rest.address.importer.AddressImportDTO(socialProfiles = "linkedin: jane-doe")
        val sameAsUrl = org.projectforge.rest.address.importer.AddressImportDTO(
            socialProfiles = "linkedin: https://www.linkedin.com/in/jane-doe",
        )
        val map = mutableMapOf<String, Any>()
        sameAsUrl.buildOldDiffValues(map, stored)
        assertEquals(null, map["read.socialProfiles"])
        val none = org.projectforge.rest.address.importer.AddressImportDTO()
        none.buildOldDiffValues(map, stored)
        assertEquals(null, map["read.socialProfiles"])
        val more = org.projectforge.rest.address.importer.AddressImportDTO(socialProfiles = "github: jane")
        more.buildOldDiffValues(map, stored)
        assertEquals("linkedin: jane-doe", map["read.socialProfiles"])
    }
}
