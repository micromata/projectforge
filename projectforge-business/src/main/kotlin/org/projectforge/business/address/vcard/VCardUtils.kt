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

package org.projectforge.business.address.vcard

import ezvcard.Ezvcard
import ezvcard.VCard
import ezvcard.parameter.AddressType
import ezvcard.parameter.EmailType
import ezvcard.parameter.TelephoneType
import ezvcard.property.*
import ezvcard.util.PartialDate
import io.github.oshai.kotlinlogging.KotlinLogging
import org.projectforge.business.address.AddressDO
import org.projectforge.business.address.AddressImageDO
import org.projectforge.business.address.FormOfAddress
import org.projectforge.business.address.ImageType
import org.projectforge.business.address.SocialProfile
import org.projectforge.business.address.SocialProfileType
import org.projectforge.framework.time.PFDateTime
import org.projectforge.framework.utils.PhoneNumberUtils
import java.io.ByteArrayInputStream
import java.io.IOException
import java.time.LocalDate
import java.util.*

private val log = KotlinLogging.logger {}

object VCardUtils {
    /** Year used by Apple Contacts for a birthday without year (also in vCard 3.0, which has no partial dates). */
    const val APPLE_NO_YEAR = 1604

    @JvmStatic
    fun buildVCard(
        addressDO: AddressDO,
        imageUrl: String? = null,
        imageType: ImageType? = null,
    ): VCard { //See: https://github.com/mangstadt/ez-vcard
        val vcard = VCard()
        val uid = Uid("urn:uuid:" + addressDO.uid)
        vcard.uid = uid
        vcard.setFormattedName(addressDO.fullName)
        val n = StructuredName()
        n.family = addressDO.name
        n.given = addressDO.firstName
        // Add title (academic title) to prefixes: "Dr.", "Prof.", etc.
        addressDO.title?.let { n.prefixes.add(it) }
        vcard.structuredName = n
        // Add form of address as custom property (not in prefixes to avoid display issues in iOS)
        addressDO.form?.let { vcard.addExtendedProperty("X-FORM-OF-ADDRESS", it.name) }
        //Home address
        val homeAddress = Address()
        homeAddress.types.add(AddressType.HOME)
        homeAddress.streetAddress = addressDO.privateAddressText
        homeAddress.extendedAddress = addressDO.privateAddressText2
        homeAddress.postalCode = addressDO.privateZipCode
        homeAddress.locality = addressDO.privateCity
        homeAddress.region = addressDO.privateState
        homeAddress.country = addressDO.privateCountry
        addressDO.communicationLanguage?.let { communicationLanguage ->
            val languageTag = communicationLanguage.toLanguageTag()
            // Use standard LANG property (works in V4.0)
            vcard.addLanguage(languageTag)
            vcard.structuredName.language = languageTag
            // Also add X-LANG custom property for V3.0 compatibility
            vcard.addExtendedProperty("X-LANG", languageTag)
        }
        //adr.setLabel("123 Main St.\nAlbany, NY 54321\nUSA");
        vcard.addAddress(homeAddress)
        vcard.addTelephoneNumber(addressDO.privatePhone, TelephoneType.HOME)
        vcard.addTelephoneNumber(addressDO.privateMobilePhone, TelephoneType.CELL, TelephoneType.HOME)
        vcard.addEmail(addressDO.privateEmail, EmailType.HOME)
        //Business address
        val businessAddress = Address()
        businessAddress.types.add(AddressType.WORK)
        businessAddress.streetAddress = addressDO.addressText
        businessAddress.extendedAddress = addressDO.addressText2
        businessAddress.postalCode = addressDO.zipCode
        businessAddress.locality = addressDO.city
        businessAddress.region = addressDO.state
        businessAddress.country = addressDO.country
        //adr.setLabel("123 Main St.\nAlbany, NY 54321\nUSA");
        vcard.addAddress(businessAddress)
        vcard.addTelephoneNumber(addressDO.businessPhone, TelephoneType.WORK)
        vcard.addTelephoneNumber(addressDO.mobilePhone, TelephoneType.CELL)
        vcard.addTelephoneNumber(addressDO.fax, TelephoneType.FAX, TelephoneType.WORK)
        vcard.addEmail(addressDO.email, EmailType.WORK)
        val organisation = Organization()
        organisation.values.add(addressDO.organization ?: "")
        organisation.values.add(addressDO.division ?: "")
        vcard.addOrganization(organisation)
        // Position/title as separate TITLE property
        addressDO.positionText?.let { vcard.addTitle(it) }
        //Postal address
        val postalAddress = Address()
        postalAddress.types.add(AddressType.POSTAL)
        postalAddress.streetAddress = addressDO.postalAddressText
        postalAddress.extendedAddress = addressDO.postalAddressText2
        postalAddress.postalCode = addressDO.postalZipCode
        postalAddress.locality = addressDO.postalCity
        postalAddress.region = addressDO.postalState
        postalAddress.country = addressDO.postalCountry
        vcard.addAddress(postalAddress)
        addressDO.birthday?.let { birthday ->
            if (addressDO.birthdayYearUnknown) {
                vcard.birthday = Birthday(PartialDate.builder().month(birthday.monthValue).date(birthday.dayOfMonth).build())
            } else {
                // PartialDate is not supported in V3.0, using java.util.Date:
                vcard.birthday = Birthday(birthday)
            }
        }
        vcard.addUrl(addressDO.website)
        addSocialProfiles(vcard, addressDO.readSocialProfiles())
        vcard.addNote(addressDO.comment?.trim())
        // Add birthName as custom property
        addressDO.birthName?.let { vcard.addExtendedProperty("X-BIRTHNAME", it) }
        // Add PGP public key as base64-encoded binary data
        addressDO.publicKey?.let { keyText ->
            // Store as binary data (ez-vcard will base64-encode it automatically)
            val keyData = keyText.toByteArray(Charsets.UTF_8)
            val keyProperty = Key(keyData, ezvcard.parameter.KeyType.PGP)
            vcard.addKey(keyProperty)
        }
        // Add PGP fingerprint as custom property
        addressDO.fingerprint?.let { vcard.addExtendedProperty("X-PGP-FPR", it) }
        // Handle photo - support both URL and embedded image from transient attribute
        if (imageUrl != null) {
            log.debug { "Adding PHOTO URL to VCard for ${addressDO.id}: $imageUrl (type: $imageType)" }
            Photo(imageUrl, (imageType ?: ImageType.PNG).asVCardImageType()).let {
                vcard.addPhoto(it)
            }
        } else {
            // Check for embedded image from AddressImageDO in transient attributes
            addressDO.transientImage?.let { imageData ->
                imageData.image?.let { imageBytes ->
                    log.debug { "Adding embedded PHOTO to VCard for ${addressDO.id} (type: ${imageData.imageType})" }
                    Photo(imageBytes, (imageData.imageType ?: ImageType.PNG).asVCardImageType()).let {
                        vcard.addPhoto(it)
                    }
                }
            }
            if (addressDO.transientImage == null) {
                log.debug { "No PHOTO added to VCard for ${addressDO.id} (${addressDO.fullName})" }
            }
        }
        return vcard
    }

    @JvmStatic
    @JvmOverloads
    fun buildVCardByteArray(
        addressDO: AddressDO,
        vCardVersion: VCardVersion = VCardVersion.V_4_0,
        imageUrl: String? = null,
        imageType: ImageType? = null,
    ): ByteArray { //See: https://github.com/mangstadt/ez-vcard
        return buildVCardString(
            addressDO,
            vCardVersion,
            imageUrl,
            imageType
        ).toByteArray()
    }

    @JvmStatic
    @JvmOverloads
    fun buildVCardString(
        addressDO: AddressDO,
        vCardVersion: VCardVersion = VCardVersion.V_4_0,
        imageUrl: String? = null,
        imageType: ImageType? = null,
    ): String { //See: https://github.com/mangstadt/ez-vcard
        val vcard = buildVCard(addressDO, imageUrl, imageType)
        var vcardString = Ezvcard.write(vcard).version(vCardVersion.ezVCardType).go()
        val noYearBirthday = addressDO.birthday?.takeIf { addressDO.birthdayYearUnknown }
        if (noYearBirthday != null && vCardVersion == VCardVersion.V_3_0) {
            // vCard 3.0 has no partial dates: use the convention of Apple (year 1604 and X-APPLE-OMIT-YEAR).
            vcardString = vcardString.replace(
                Regex("(?m)^BDAY:.*$"),
                "BDAY;X-APPLE-OMIT-YEAR=$APPLE_NO_YEAR:%d-%02d-%02d".format(
                    APPLE_NO_YEAR, noYearBirthday.monthValue, noYearBirthday.dayOfMonth
                )
            )
        }
        // Fix TYPE parameter for iOS compatibility: Apple expects uppercase (TYPE=JPEG, TYPE=PNG)
        // but ez-vcard generates lowercase (TYPE=jpeg, TYPE=png)
        vcardString = vcardString.replace("TYPE=jpeg", "TYPE=JPEG", ignoreCase = false)
        vcardString = vcardString.replace("TYPE=png", "TYPE=PNG", ignoreCase = false)
        vcardString = vcardString.replace("TYPE=gif", "TYPE=GIF", ignoreCase = false)
        return vcardString
    }

    @JvmStatic
    fun buildAddressDO(vcard: VCard): AddressDO {
        val address = AddressDO()
        address.uid = vcard.uid?.value
        address.name = vcard.structuredName?.family
        address.firstName = vcard.structuredName?.given
        // Parse form of address from X-FORM-OF-ADDRESS property (preferred method)
        vcard.getExtendedProperty("X-FORM-OF-ADDRESS")?.value?.let { formValue ->
            try {
                address.form = FormOfAddress.valueOf(formValue)
            } catch (e: IllegalArgumentException) {
                // Invalid enum value, will try parsing from prefixes below
            }
        }
        // Parse prefixes: form (salutation) and title (academic title)
        // This provides fallback compatibility with VCards that store form in prefixes
        vcard.structuredName?.prefixes?.forEach { prefix ->
            val parsedForm = parseFormOfAddress(prefix)
            if (parsedForm != null) {
                // Only set form from prefix if not already set from X-FORM-OF-ADDRESS
                if (address.form == null) {
                    address.form = parsedForm
                }
            } else {
                // Not a known form, treat as title (academic title like "Dr.", "Prof.")
                address.title = prefix
            }
        }
        for (vcardAddress in vcard.addresses) {
            if (vcardAddress.types.contains(AddressType.HOME)) {
                address.privateAddressText = vcardAddress.streetAddress
                address.privateAddressText2 = vcardAddress.extendedAddress
                address.privateZipCode = vcardAddress.postalCode
                address.privateCity = vcardAddress.locality
                address.privateState = vcardAddress.region
                address.privateCountry = vcardAddress.country
            }
            if (vcardAddress.types.contains(AddressType.WORK)) {
                address.addressText = vcardAddress.streetAddress
                address.addressText2 = vcardAddress.extendedAddress
                address.zipCode = vcardAddress.postalCode
                address.city = vcardAddress.locality
                address.state = vcardAddress.region
                address.country = vcardAddress.country
            }
            if (vcardAddress.types.contains(AddressType.POSTAL)) {
                address.postalAddressText = vcardAddress.streetAddress
                address.postalAddressText2 = vcardAddress.extendedAddress
                address.postalZipCode = vcardAddress.postalCode
                address.postalCity = vcardAddress.locality
                address.postalState = vcardAddress.region
                address.postalCountry = vcardAddress.country
            }
        }
        for (telephone in vcard.telephoneNumbers) {
            if (telephone.types.contains(TelephoneType.HOME)) {
                if (telephone.types.contains(TelephoneType.CELL)) {
                    address.privateMobilePhone = PhoneNumberUtils.normalizePhoneNumber(telephone.text)
                } else {
                    address.privatePhone = PhoneNumberUtils.normalizePhoneNumber(telephone.text)
                }
            } else {
                when {
                    telephone.types.contains(TelephoneType.FAX) -> {
                        address.fax = PhoneNumberUtils.normalizePhoneNumber(telephone.text)
                    }

                    telephone.types.contains(TelephoneType.CELL) -> {
                        address.mobilePhone = PhoneNumberUtils.normalizePhoneNumber(telephone.text)
                    }

                    else -> {
                        address.businessPhone = PhoneNumberUtils.normalizePhoneNumber(telephone.text)
                    }
                }
            }
        }
        for (email in vcard.emails) {
            if (email.types.contains(EmailType.HOME)) {
                address.privateEmail = email.value
            } else {
                address.email = email.value
            }
        }
        address.website = if (vcard.urls != null && vcard.urls.size > 0) vcard.urls[0].value else null
        val birthday = vcard.birthday
        val partialDate = birthday?.partialDate
        if (partialDate != null) {
            val year = partialDate.year
            val month = partialDate.month
            val date = partialDate.date
            if (month != null && date != null) {
                address.birthdayYearUnknown = year == null
                address.birthday = LocalDate.of(year ?: AddressDO.BIRTHDAY_PLACEHOLDER_YEAR, month, date)
            } else {
                address.birthday = null // Can't be stored without month and day.
            }
        } else {
            val day = PFDateTime.fromTemporalOrNull(birthday?.date)?.localDate
            // Apple Contacts exports a birthday without year as 1604 (BDAY;X-APPLE-OMIT-YEAR=1604:1604-05-12).
            val yearUnknown = day != null && (day.year == APPLE_NO_YEAR ||
                    birthday?.getParameter("X-APPLE-OMIT-YEAR") != null)
            address.birthdayYearUnknown = yearUnknown
            address.birthday = if (yearUnknown) day?.withYear(AddressDO.BIRTHDAY_PLACEHOLDER_YEAR) else day
        }
        for (note in vcard.notes) {
            var noteValue = note.value ?: ""
            // Remove "CLASS: WORK" that ProjectForge adds during export to avoid false change detection
            // Case 1: "\nCLASS: WORK" at the end (after actual note text)
            noteValue = noteValue.replace("\nCLASS: WORK", "")
            // Case 2: Only "CLASS: WORK" without any note text
            if (noteValue.trim() == "CLASS: WORK") {
                noteValue = ""
            }
            noteValue = noteValue.trim()
            if (noteValue.isNotBlank()) {
                address.comment = ((address.comment ?: "") + noteValue + " ").trim()
            }
        }
        vcard.photos.firstOrNull { it.data != null }?.let { photo ->
            address.setTransientImage(AddressImageDO().also {
                it.image = photo.data
                photo.contentType?.let { contentType ->
                    it.imageType = ImageType.from(contentType) ?: ImageType.PNG
                }
            })
        }
        if (vcard.organization?.values?.isNotEmpty() == true) {
            when (vcard.organization.values.size) {
                3 -> {
                    // Legacy support: old exports had positionText as 3rd value
                    address.positionText = vcard.organization.values[2]
                    address.division = vcard.organization.values[1]
                    address.organization = vcard.organization.values[0]
                }

                2 -> {
                    address.division = vcard.organization.values[1]
                    address.organization = vcard.organization.values[0]
                }

                1 -> address.organization = vcard.organization.values[0]
            }
        }
        // Parse positionText from TITLE property (preferred over ORG 3rd value)
        vcard.titles.firstOrNull()?.let { title ->
            address.positionText = title.value
        }
        address.writeSocialProfiles(readSocialProfiles(vcard))
        // Parse birthName from custom property
        vcard.getExtendedProperty("X-BIRTHNAME")?.let { extProp ->
            address.birthName = extProp.value
        }
        // Parse PGP public key from KEY property (base64-decoded binary data)
        vcard.keys.firstOrNull()?.let { key ->
            // ez-vcard stores keys - just take the first one and assume it's a PGP key
            // Decode from binary data back to text
            address.publicKey = key.data?.toString(Charsets.UTF_8) ?: key.text
        }
        // Parse PGP fingerprint from custom property
        vcard.getExtendedProperty("X-PGP-FPR")?.let { extProp ->
            address.fingerprint = extProp.value
        }
        // Parse communicationLanguage from X-LANG (V3.0) or LANG property (V4.0)
        val languageTag = vcard.getExtendedProperty("X-LANG")?.value
            ?: vcard.languages.firstOrNull()?.value
        languageTag?.let { tag ->
            try {
                address.communicationLanguage = Locale.forLanguageTag(tag)
            } catch (e: Exception) {
                log.warn(e) { "Failed to parse language tag: $tag" }
            }
        }
        return address
    }

    /**
     * Adds the profiles as `X-SOCIALPROFILE;TYPE=<network>:<url>`, as Apple Contacts writes and reads them. The link
     * of the profile is written (a handle expanded), the value as typed if it has none (e.g. a handle of another network).
     */
    @JvmStatic
    fun addSocialProfiles(vcard: VCard, profiles: Collection<SocialProfile>) {
        SocialProfile.clean(profiles).forEach { profile ->
            val property = vcard.addExtendedProperty(X_SOCIALPROFILE, profile.href ?: profile.value)
            property.parameters.type = profile.type.vCardType
        }
    }

    /**
     * The profiles of `X-SOCIALPROFILE` (Apple Contacts) and `SOCIALPROFILE` (RFC 9554): the network by the type
     * parameter, else by the host of the url; unknown networks are [SocialProfileType.OTHER].
     */
    @JvmStatic
    fun readSocialProfiles(vcard: VCard): List<SocialProfile> {
        val properties = vcard.getExtendedProperties(X_SOCIALPROFILE) + vcard.getExtendedProperties(SOCIALPROFILE)
        return SocialProfile.clean(properties.mapNotNull { property ->
            // Apple writes the user name as parameter (x-user) and an url like "x-apple:jane" if it has no profile url.
            val value = property.value?.trim()?.takeIf { it.isNotEmpty() && !it.startsWith("x-apple:") }
                ?: property.parameters.get("X-USER")?.firstOrNull()?.trim()
                ?: return@mapNotNull null
            // RFC 9554 names the network by SERVICE-TYPE, Apple by TYPE.
            val typeParam = property.parameters.get("SERVICE-TYPE")?.firstOrNull() ?: property.parameters.type
            val type = SocialProfileType.of(typeParam).takeIf { it != SocialProfileType.OTHER }
                ?: SocialProfileType.ofUrl(value)
                ?: SocialProfileType.OTHER
            SocialProfile(type, value)
        }).take(SocialProfile.MAX_ENTRIES)
    }

    private const val X_SOCIALPROFILE = "X-SOCIALPROFILE"
    private const val SOCIALPROFILE = "SOCIALPROFILE"

    /**
     * Parse a localized form of address string back to FormOfAddress enum.
     * E.g. "Herr" -> PERSON_MALE, "Frau" -> PERSON_FEMALE, "Firma" -> ORGANIZATION
     * Also accepts enum names directly (e.g., "PERSON_MALE").
     * Checks against all available locales (de, en), not just the user's current locale.
     */
    @JvmStatic
    fun parseFormOfAddress(value: String?): FormOfAddress? {
        if (value.isNullOrBlank()) return null

        return try {
            // Try parsing as enum name first
            FormOfAddress.valueOf(value)
        } catch (e: IllegalArgumentException) {
            // If that fails, try matching by localized display name across all supported locales
            FormOfAddress.values().firstOrNull { form ->
                org.projectforge.business.user.UserLocale.I18NSERVICE_LANGUAGES.any { locale ->
                    org.projectforge.framework.i18n.I18nHelper.getLocalizedMessage(locale, form.i18nKey) == value
                }
            }
        }
    }

    @JvmStatic
    fun parseVCardsFromByteArray(vcardByteArray: ByteArray?): List<VCard> {
        vcardByteArray ?: return emptyList()
        ByteArrayInputStream(vcardByteArray).use { stream ->
            try {
                return Ezvcard.parse(stream).all()
            } catch (e: IOException) {
                log.error(e) { "An exception occurred while parsing vcard from byte array: " + e.message }
                return emptyList()
            }
        }
    }

    @JvmStatic
    fun parseVCardsFromString(vcardString: String?): List<VCard> {
        vcardString ?: return emptyList()
        try {
            return Ezvcard.parse(vcardString).all()
        } catch (e: IOException) {
            log.error(e) { "An exception occurred while parsing vcard from byte array: " + e.message }
            return emptyList()
        }
    }

    @JvmStatic
    fun parseFromByteArray(vcardByteArray: ByteArray?): List<AddressDO> {
        vcardByteArray ?: return emptyList()
        ByteArrayInputStream(vcardByteArray).use { stream ->
            try {
                return Ezvcard.parse(stream).all().map { buildAddressDO(it) }
            } catch (e: IOException) {
                log.error(e) { "An exception occurred while parsing vcard from byte array: " + e.message }
                return emptyList()
            }
        }
    }
}
