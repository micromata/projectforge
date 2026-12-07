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

package org.projectforge.rest.address.importer

import com.fasterxml.jackson.annotation.JsonIgnore
import jakarta.persistence.Transient
import io.github.oshai.kotlinlogging.KotlinLogging
import org.projectforge.business.address.AddressDO
import org.projectforge.business.address.AddressImageDO
import org.projectforge.business.address.FormOfAddress
import org.projectforge.business.address.ImageType
import org.projectforge.business.address.MailingAddress
import org.projectforge.business.address.SocialProfile
import org.projectforge.common.StringMatchUtils
import org.projectforge.rest.dto.BaseDTO
import org.projectforge.rest.importer.ImportPairEntry
import java.time.LocalDate
import java.util.*
import kotlin.reflect.KProperty

private val log = KotlinLogging.logger {}

/**
 * Serializable image data container for VCard import.
 * Contains both full-size image and preview thumbnail.
 * Not sent to client (property using this class is marked with @JsonIgnore).
 */
data class AddressImage(
    val bytes: ByteArray,
    val imageType: ImageType = ImageType.PNG,
    val previewBytes: ByteArray? = null
) : java.io.Serializable {
    companion object {
        private const val serialVersionUID = 2L  // Incremented due to schema change
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false

        other as AddressImage

        if (!bytes.contentEquals(other.bytes)) return false
        if (imageType != other.imageType) return false
        if (previewBytes != null) {
            if (other.previewBytes == null) return false
            if (!previewBytes.contentEquals(other.previewBytes)) return false
        } else if (other.previewBytes != null) {
            return false
        }

        return true
    }

    override fun hashCode(): Int {
        var result = bytes.contentHashCode()
        result = 31 * result + imageType.hashCode()
        result = 31 * result + (previewBytes?.contentHashCode() ?: 0)
        return result
    }
}

/**
 * Data Transfer Object for importing addresses from VCF files.
 * Supports all major address fields including business and private contact information.
 */
class AddressImportDTO(
    var name: String? = null,
    var firstName: String? = null,
    var organization: String? = null,
    var division: String? = null,
    var positionText: String? = null,
    var title: String? = null,
    var form: FormOfAddress? = null,
    var birthName: String? = null,
    var birthday: LocalDate? = null,
    var birthdayYearUnknown: Boolean = false,

    // Business contact
    var email: String? = null,
    var businessPhone: String? = null,
    var mobilePhone: String? = null,
    var fax: String? = null,

    // Private contact
    var privateEmail: String? = null,
    var privatePhone: String? = null,
    var privateMobilePhone: String? = null,

    // Business address
    var addressText: String? = null,
    var addressText2: String? = null,
    var zipCode: String? = null,
    var city: String? = null,
    var country: String? = null,
    var state: String? = null,

    // Private address
    var privateAddressText: String? = null,
    var privateAddressText2: String? = null,
    var privateZipCode: String? = null,
    var privateCity: String? = null,
    var privateCountry: String? = null,
    var privateState: String? = null,

    // Postal address
    var postalAddressText: String? = null,
    var postalAddressText2: String? = null,
    var postalZipCode: String? = null,
    var postalCity: String? = null,
    var postalCountry: String? = null,
    var postalState: String? = null,

    // Other fields
    var website: String? = null,
    /** The social profiles as text (SocialProfile.toText), compared and offered like the other fields. */
    var socialProfiles: String? = null,
    var communicationLanguage: Locale? = null,
    var fingerprint: String? = null,
    var publicKey: String? = null,
    var comment: String? = null,
    var uid: String? = null,
) : BaseDTO<AddressDO>(), ImportPairEntry.Modified<AddressImportDTO> {

    /**
     * Import errors that occurred during parsing.
     * Stored in DTO to survive the reconcile process (which recreates PairEntries).
     */
    private val errors = mutableListOf<String>()

    /**
     * Transient attributes for storing temporary data (e.g., images).
     */
    private val transientAttributes = mutableMapOf<String, Any>()

    /**
     * Image data from VCard import (session-serializable but not sent to client).
     */
    @JsonIgnore
    var addressImage: AddressImage? = null

    /**
     * Adds an error message to this import entity.
     */
    fun addError(errorMessage: String) {
        errors.add(errorMessage)
    }

    /**
     * Gets all error messages as a list.
     */
    fun getErrors(): List<String> = errors.toList()

    /**
     * Sets a transient attribute.
     */
    fun setTransientAttribute(key: String, value: Any) {
        transientAttributes[key] = value
    }

    /**
     * Gets a transient attribute.
     */
    fun getTransientAttribute(key: String): Any? {
        return transientAttributes[key]
    }

    /**
     * Sets the transient image data for VCard import.
     * Processes the image using ImageService to shrink and create preview.
     * @param image The image data from VCard
     * @param imageService The ImageService for image processing
     */
    fun setTransientImage(image: AddressImageDO?, imageService: org.projectforge.business.image.ImageService) {
        if (image?.image != null) {
            try {
                // Shrink image to maximum file size (100KB)
                val maxSizeBytes = 100L * org.projectforge.Constants.KB
                val imageResult = imageService.shrinkToMaxFileSize(image.image!!, maxSizeBytes)

                // Create preview thumbnail (50x50px)
                val previewBytes = imageService.resizeImagePreserveRatio(
                    imageResult.bytes,
                    50,
                    50,
                    imageResult.imageType
                )

                this.addressImage = AddressImage(
                    bytes = imageResult.bytes,
                    imageType = imageResult.imageType,
                    previewBytes = previewBytes
                )
                log.debug { "Processed image for VCard import: ${imageResult.bytes.size} bytes (${imageResult.imageType}), preview: ${previewBytes?.size ?: 0} bytes" }
            } catch (e: Exception) {
                log.error(e) { "Error processing image for VCard import: ${e.message}" }
                // Fallback: Use original image without processing
                this.addressImage = AddressImage(
                    bytes = image.image!!,
                    imageType = image.imageType ?: ImageType.PNG,
                    previewBytes = null
                )
            }
        }
    }

    /**
     * Gets the transient image data for VCard import.
     */
    @get:Transient
    val transientImage: AddressImageDO?
        get() {
            val img = addressImage ?: return null
            return AddressImageDO().also {
                it.image = img.bytes
                it.imageType = img.imageType
            }
        }

    /**
     * Returns formatted business address as multi-line string.
     * Note: @Transient prevents DB persistence, but Jackson will still serialize this for JSON.
     */
    @get:Transient
    @get:com.fasterxml.jackson.annotation.JsonProperty
    val formattedBusinessAddress: String
        get() = MailingAddress.format(addressText, addressText2, zipCode, city, country, state)

    /**
     * Returns formatted private address as multi-line string.
     * Note: @Transient prevents DB persistence, but Jackson will still serialize this for JSON.
     */
    @get:Transient
    @get:com.fasterxml.jackson.annotation.JsonProperty
    val formattedPrivateAddress: String
        get() = MailingAddress.format(privateAddressText, privateAddressText2, privateZipCode, privateCity, privateCountry, privateState)

    /**
     * Returns formatted postal address as multi-line string.
     * Note: @Transient prevents DB persistence, but Jackson will still serialize this for JSON.
     */
    @get:Transient
    @get:com.fasterxml.jackson.annotation.JsonProperty
    val formattedPostalAddress: String
        get() = MailingAddress.format(postalAddressText, postalAddressText2, postalZipCode, postalCity, postalCountry, postalState)

    /**
     * Returns formatted email addresses as multi-line string with labels.
     * Format: "geschäftlich: abc@def.de\nprivat: xyz@example.com"
     * Note: @Transient prevents DB persistence, but Jackson will still serialize this for JSON.
     */
    @get:Transient
    @get:com.fasterxml.jackson.annotation.JsonProperty
    val formattedEmails: String
        get() {
            val lines = mutableListOf<String>()

            email?.trim()?.takeIf { it.isNotBlank() }?.let {
                lines.add("${org.projectforge.framework.i18n.translate("address.business")}: $it")
            }
            privateEmail?.trim()?.takeIf { it.isNotBlank() }?.let {
                lines.add("${org.projectforge.framework.i18n.translate("address.private")}: $it")
            }

            return lines.joinToString("\n")
        }

    /**
     * Returns formatted phone numbers as multi-line string with labels.
     * Format: "geschäftlich: +49...\nmobil: +49...\nprivat: +49...\nprivat mobil: +49..."
     * Note: @Transient prevents DB persistence, but Jackson will still serialize this for JSON.
     */
    @get:Transient
    @get:com.fasterxml.jackson.annotation.JsonProperty
    val formattedPhones: String
        get() {
            val lines = mutableListOf<String>()

            businessPhone?.trim()?.takeIf { it.isNotBlank() }?.let {
                lines.add("${org.projectforge.framework.i18n.translate("address.phoneType.business.short")}: $it")
            }
            mobilePhone?.trim()?.takeIf { it.isNotBlank() }?.let {
                lines.add("${org.projectforge.framework.i18n.translate("address.phoneType.mobile.short")}: $it")
            }
            privatePhone?.trim()?.takeIf { it.isNotBlank() }?.let {
                lines.add("${org.projectforge.framework.i18n.translate("address.phoneType.private.short")}: $it")
            }
            privateMobilePhone?.trim()?.takeIf { it.isNotBlank() }?.let {
                lines.add("${org.projectforge.framework.i18n.translate("address.phoneType.privateMobile.short")}: $it")
            }

            return lines.joinToString("\n")
        }

    override val properties: Array<KProperty<*>>
        get() = arrayOf(
            AddressDO::name,
            AddressDO::firstName,
            AddressDO::organization,
            AddressDO::division,
            AddressDO::positionText,
            AddressDO::title,
            // AddressDO::form, // Excluded from comparison - VCards typically don't contain form of address
            AddressDO::birthName,
            AddressDO::birthday,
            AddressDO::birthdayYearUnknown,
            AddressDO::email,
            AddressDO::businessPhone,
            AddressDO::mobilePhone,
            AddressDO::fax,
            AddressDO::privateEmail,
            AddressDO::privatePhone,
            AddressDO::privateMobilePhone,
            AddressDO::addressText,
            AddressDO::addressText2,
            AddressDO::zipCode,
            AddressDO::city,
            AddressDO::country,
            AddressDO::state,
            AddressDO::privateAddressText,
            AddressDO::privateAddressText2,
            AddressDO::privateZipCode,
            AddressDO::privateCity,
            AddressDO::privateCountry,
            AddressDO::privateState,
            AddressDO::postalAddressText,
            AddressDO::postalAddressText2,
            AddressDO::postalZipCode,
            AddressDO::postalCity,
            AddressDO::postalCountry,
            AddressDO::postalState,
            AddressDO::website,
            // Not socialProfiles: they are only added, see buildOldDiffValues.
            AddressDO::communicationLanguage,
            AddressDO::fingerprint,
            AddressDO::publicKey,
            AddressDO::comment,
        )

    override fun copyFrom(src: AddressDO) {
        super.copyFrom(src)
        this.name = src.name
        this.firstName = src.firstName
        this.organization = src.organization
        this.division = src.division
        this.positionText = src.positionText
        this.title = src.title
        this.form = src.form
        this.birthName = src.birthName
        this.birthday = src.birthday
        this.birthdayYearUnknown = src.birthdayYearUnknown
        this.email = src.email
        this.businessPhone = src.businessPhone
        this.mobilePhone = src.mobilePhone
        this.fax = src.fax
        this.privateEmail = src.privateEmail
        this.privatePhone = src.privatePhone
        this.privateMobilePhone = src.privateMobilePhone
        this.addressText = src.addressText
        this.addressText2 = src.addressText2
        this.zipCode = src.zipCode
        this.city = src.city
        this.country = src.country
        this.state = src.state
        this.privateAddressText = src.privateAddressText
        this.privateAddressText2 = src.privateAddressText2
        this.privateZipCode = src.privateZipCode
        this.privateCity = src.privateCity
        this.privateCountry = src.privateCountry
        this.privateState = src.privateState
        this.postalAddressText = src.postalAddressText
        this.postalAddressText2 = src.postalAddressText2
        this.postalZipCode = src.postalZipCode
        this.postalCity = src.postalCity
        this.postalCountry = src.postalCountry
        this.postalState = src.postalState
        this.website = src.website
        this.socialProfiles = SocialProfile.toText(src.readSocialProfiles()).ifBlank { null }
        this.communicationLanguage = src.communicationLanguage
        this.fingerprint = src.fingerprint
        this.publicKey = src.publicKey
        this.comment = src.comment
        this.uid = src.uid
    }

    /** The profiles of this vCard (text) missing in the given ones (text, see SocialProfile.toText). */
    fun addedSocialProfiles(existingText: String?): List<SocialProfile> =
        SocialProfile.added(SocialProfile.fromText(existingText), SocialProfile.fromText(socialProfiles))

    override fun copyTo(dest: AddressDO) {
        if (this.id != null) dest.id = this.id
        dest.name = this.name
        dest.firstName = this.firstName
        dest.organization = this.organization
        dest.division = this.division
        dest.positionText = this.positionText
        dest.title = this.title
        dest.form = this.form
        dest.birthName = this.birthName
        dest.birthday = this.birthday
        dest.birthdayYearUnknown = this.birthdayYearUnknown
        dest.email = this.email
        dest.businessPhone = this.businessPhone
        dest.mobilePhone = this.mobilePhone
        dest.fax = this.fax
        dest.privateEmail = this.privateEmail
        dest.privatePhone = this.privatePhone
        dest.privateMobilePhone = this.privateMobilePhone
        dest.addressText = this.addressText
        dest.addressText2 = this.addressText2
        dest.zipCode = this.zipCode
        dest.city = this.city
        dest.country = this.country
        dest.state = this.state
        dest.privateAddressText = this.privateAddressText
        dest.privateAddressText2 = this.privateAddressText2
        dest.privateZipCode = this.privateZipCode
        dest.privateCity = this.privateCity
        dest.privateCountry = this.privateCountry
        dest.privateState = this.privateState
        dest.postalAddressText = this.postalAddressText
        dest.postalAddressText2 = this.postalAddressText2
        dest.postalZipCode = this.postalZipCode
        dest.postalCity = this.postalCity
        dest.postalCountry = this.postalCountry
        dest.postalState = this.postalState
        dest.website = this.website
        // Added to the stored ones, none removed: a vCard of a client not knowing them would delete them otherwise.
        dest.writeSocialProfiles(SocialProfile.merge(dest.readSocialProfiles(), SocialProfile.fromText(this.socialProfiles)))
        dest.communicationLanguage = this.communicationLanguage
        dest.fingerprint = this.fingerprint
        dest.publicKey = this.publicKey
        dest.comment = this.comment
        dest.uid = this.uid
    }

    override fun buildOldDiffValues(map: MutableMap<String, Any>, old: AddressImportDTO) {
        // The import only adds profiles (copyTo): a change only if the vCard has ones the stored address lacks.
        if (addedSocialProfiles(old.socialProfiles).isNotEmpty()) {
            map["read.socialProfiles"] = old.socialProfiles ?: ""
        }
        // Add formatted addresses to diff if they differ
        val newBusinessAddr = this.formattedBusinessAddress
        val oldBusinessAddr = old.formattedBusinessAddress
        if (newBusinessAddr != oldBusinessAddr) {
            map["read.formattedBusinessAddress"] = oldBusinessAddr
        }

        val newPrivateAddr = this.formattedPrivateAddress
        val oldPrivateAddr = old.formattedPrivateAddress
        if (newPrivateAddr != oldPrivateAddr) {
            map["read.formattedPrivateAddress"] = oldPrivateAddr
        }

        val newPostalAddr = this.formattedPostalAddress
        val oldPostalAddr = old.formattedPostalAddress
        if (newPostalAddr != oldPostalAddr) {
            map["read.formattedPostalAddress"] = oldPostalAddr
        }

        // Add formatted emails to diff if they differ
        val newEmails = this.formattedEmails
        val oldEmails = old.formattedEmails
        if (newEmails != oldEmails) {
            map["read.formattedEmails"] = oldEmails
        }

        // Add formatted phones to diff if they differ
        val newPhones = this.formattedPhones
        val oldPhones = old.formattedPhones
        if (newPhones != oldPhones) {
            map["read.formattedPhones"] = oldPhones
        }
    }

    /**
     * Calculate matching score with an existing AddressDO for import reconciliation.
     * Higher score means better match. Score 0 means no match.
     *
     * Matching criteria (in order of importance):
     * - **Required**: Name + FirstName must match
     *   - Exact match: +50 points
     *   - Normalized match: +40 points
     *   - High similarity (>80%): +30 points
     * - **Additional scoring** (when multiple candidates exist):
     *   - Organization match: +20 points
     *   - Email match: +15 points
     *   - Phone match: +10 points
     *
     * Minimum score threshold: 50 points for a valid match
     *
     * @param logErrors If true, logs errors when calculation fails
     */
    fun matchScore(dbAddress: AddressDO, logErrors: Boolean = false): Int {
        var score = 0

        // Stage 1: Name + FirstName matching (REQUIRED)
        val nameScore = calculateNameMatchScore(dbAddress)
        if (nameScore < 30) {
            // Name doesn't match sufficiently, no match possible
            if (logErrors && nameScore > 0) {
                log.debug { "Name match too weak: Import='${this.name}/${this.firstName}' vs DB='${dbAddress.name}/${dbAddress.firstName}', score=$nameScore" }
            }
            return 0
        }
        score += nameScore

        // Stage 2: Additional scoring for disambiguation
        val organizationScore = calculateOrganizationMatchScore(dbAddress)
        val emailScore = calculateEmailMatchScore(dbAddress)
        val phoneScore = calculatePhoneMatchScore(dbAddress)

        score += organizationScore
        score += emailScore
        score += phoneScore

        // Log score calculation for debugging (only for significant scores)
        if (score >= 50) {
            log.debug {
                "MATCH SCORE: Import='${this.name}/${this.firstName}' vs DB='${dbAddress.name}/${dbAddress.firstName}' | " +
                        "ImportOrg='${this.organization}' vs DBOrg='${dbAddress.organization}' | " +
                        "ImportEmail='${this.email}' vs DBEmail='${dbAddress.email}' | " +
                        "Scores: name=$nameScore, org=$organizationScore, email=$emailScore, phone=$phoneScore | " +
                        "TOTAL=$score"
            }
        }

        return score
    }

    /**
     * Calculate name + firstName match score.
     * This is the primary matching criterion and must score at least 30 points.
     */
    private fun calculateNameMatchScore(dbAddress: AddressDO): Int {
        val thisName = this.name
        val thisFirstName = this.firstName
        val dbName = dbAddress.name
        val dbFirstName = dbAddress.firstName

        // Name (lastName) must exist in both addresses
        if (thisName.isNullOrBlank() || dbName.isNullOrBlank()) {
            return 0
        }

        val thisFirstNameBlank = thisFirstName.isNullOrBlank()
        val dbFirstNameBlank = dbFirstName.isNullOrBlank()

        // Case 1: Both firstNames are empty - match only on lastName
        if (thisFirstNameBlank && dbFirstNameBlank) {
            // Exact match (case-insensitive)
            if (thisName.equals(dbName, ignoreCase = true)) {
                return 45  // Slightly lower than full name match
            }

            // Normalized match using StringMatchUtils
            val similarity = StringMatchUtils.calculateSimilarity(thisName, dbName)
            return when {
                similarity >= 1.0 -> 35   // Perfect normalized match
                similarity >= 0.8 -> 30   // High similarity
                similarity >= 0.6 -> 20   // Medium similarity (below threshold)
                else -> 0                  // No meaningful similarity
            }
        }

        // Case 2: One firstName is empty, the other is not - no match
        // (Different person - one has firstName, the other doesn't)
        if (thisFirstNameBlank != dbFirstNameBlank) {
            return 0
        }

        // Case 3: Both firstNames exist - match on full name
        // Exact match (case-insensitive)
        if (thisName.equals(dbName, ignoreCase = true) &&
            thisFirstName.equals(dbFirstName, ignoreCase = true)
        ) {
            return 50
        }

        // Normalized match using StringMatchUtils
        val fullName = "$thisName $thisFirstName"
        val dbFullName = "$dbName $dbFirstName"
        val similarity = StringMatchUtils.calculateSimilarity(fullName, dbFullName)

        return when {
            similarity >= 1.0 -> 40   // Perfect normalized match
            similarity >= 0.8 -> 30   // High similarity
            similarity >= 0.6 -> 20   // Medium similarity (below threshold)
            else -> 0                  // No meaningful similarity
        }
    }

    /**
     * Calculate organization match score.
     */
    private fun calculateOrganizationMatchScore(dbAddress: AddressDO): Int {
        val thisOrg = this.organization
        val dbOrg = dbAddress.organization

        if (thisOrg.isNullOrBlank() || dbOrg.isNullOrBlank()) {
            return 0
        }

        // Exact match
        if (thisOrg.equals(dbOrg, ignoreCase = true)) {
            return 20
        }

        // Company similarity matching
        val similarity = StringMatchUtils.calculateCompanySimilarity(thisOrg, dbOrg)
        return when {
            similarity >= 0.8 -> 15   // High similarity
            similarity >= 0.6 -> 10   // Medium similarity
            else -> 0                  // No meaningful similarity
        }
    }

    /**
     * Calculate email match score (business or private).
     */
    private fun calculateEmailMatchScore(dbAddress: AddressDO): Int {
        val thisBusinessEmail = this.email?.trim()?.lowercase()
        val thisPrivateEmail = this.privateEmail?.trim()?.lowercase()
        val dbBusinessEmail = dbAddress.email?.trim()?.lowercase()
        val dbPrivateEmail = dbAddress.privateEmail?.trim()?.lowercase()

        // Check business email match
        if (!thisBusinessEmail.isNullOrBlank() && thisBusinessEmail == dbBusinessEmail) {
            return 15
        }

        // Check private email match
        if (!thisPrivateEmail.isNullOrBlank() && thisPrivateEmail == dbPrivateEmail) {
            return 15
        }

        // Cross-check: import business email matches DB private email (or vice versa)
        if (!thisBusinessEmail.isNullOrBlank() && thisBusinessEmail == dbPrivateEmail) {
            return 10
        }
        if (!thisPrivateEmail.isNullOrBlank() && thisPrivateEmail == dbBusinessEmail) {
            return 10
        }

        return 0
    }

    /**
     * Calculate phone match score (any phone number).
     * Normalizes phone numbers before comparison.
     */
    private fun calculatePhoneMatchScore(dbAddress: AddressDO): Int {
        val importPhones = listOfNotNull(
            this.businessPhone,
            this.mobilePhone,
            this.privatePhone,
            this.privateMobilePhone
        ).map { normalizePhoneNumber(it) }

        val dbPhones = listOfNotNull(
            dbAddress.businessPhone,
            dbAddress.mobilePhone,
            dbAddress.privatePhone,
            dbAddress.privateMobilePhone
        ).map { normalizePhoneNumber(it) }

        // Check if any import phone matches any DB phone
        importPhones.forEach { importPhone ->
            if (importPhone.isNotBlank() && dbPhones.contains(importPhone)) {
                return 10
            }
        }

        return 0
    }

    /**
     * Normalize phone number for comparison (remove spaces, dashes, parentheses).
     */
    private fun normalizePhoneNumber(phone: String?): String {
        return phone?.replace(Regex("[\\s\\-()]+"), "") ?: ""
    }
}
