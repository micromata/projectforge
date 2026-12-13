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

/**
 * A product of the platform contract by its id (docs/platform-contract.md, section 14): the audience of its tokens,
 * the prefix of their `typ`, of its scopes and of the claim of roles it refuses. ProjectForge is `projectforge`; the
 * golden files of the contract are written for `cvepilot`, which the tests use.
 */
class Product(val id: String) {
    init {
        require(PATTERN.matches(id)) { "product id \"$id\": lower case letters, digits and '-', a letter first, at most 32" }
    }

    val audience: String get() = id

    /** The `typ` of a profile (sections 3.2 to 3.4); an event has the same for every product. */
    fun typ(profile: Profile): String = when (profile) {
        Profile.ACCESS -> "$id-access+jwt"
        Profile.SYSTEM -> "$id-system+jwt"
        Profile.LAUNCH -> "$id-launch+jwt"
        Profile.EVENT -> TYP_EVENT
    }

    /** The scope as carried in a token, e.g. `projectforge.provision`. */
    fun scopeClaim(scope: Scope): String = "$id.${scope.suffix}"

    /** The claim of roles of this product, refused in a token of a platform (section 3.1). */
    val rolesClaim: String get() = "${id}_roles"

    /** The `typ` of the client token of the product at the directory of a platform (section 7.1). */
    val clientTyp: String get() = "$id-client+jwt"

    override fun toString(): String = id

    companion object {
        const val TYP_EVENT = "secevent+jwt"
        private val PATTERN = Regex("^[a-z][a-z0-9-]{0,31}$")

        val PROJECTFORGE = Product("projectforge")
    }
}

/** A kind of token of a platform (section 3). */
enum class Profile { ACCESS, SYSTEM, LAUNCH, EVENT }

/** A scope of a system token (section 3.3), without the prefix of the product. */
enum class Scope(val suffix: String) { PROVISION("provision"), OUTBOX("outbox"), READ("read") }
