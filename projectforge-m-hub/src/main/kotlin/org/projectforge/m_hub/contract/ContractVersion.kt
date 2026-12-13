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
 * The version of the platform contract (docs/platform-contract.md, section 12): carried by the claim
 * `contract_version` of every token and the header `Platform-Contract` of the calls of the provisioning, the outbox,
 * the events and the directory.
 */
object ContractVersion {
    const val CURRENT = "1.0"
    const val HEADER = "Platform-Contract"

    private val pattern = Regex("""^(0|[1-9][0-9]{0,3})\.(0|[1-9][0-9]{0,3})$""")

    /** The major versions accepted. */
    val ACCEPTED_MAJORS = setOf(1)

    val CURRENT_MAJOR: Int = major(CURRENT)!!

    /** The major version of [version], null if it is malformed. */
    fun major(version: String): Int? = pattern.matchEntire(version)?.groupValues?.get(1)?.toInt()

    /**
     * The major version of the values of a header [HEADER]: exactly one version, well formed; null otherwise.
     */
    fun majorOfHeader(values: List<String>): Int? = values.singleOrNull()?.let { major(it.trim()) }

    /** Whether the values of a header [HEADER] are exactly one well formed version of a major version accepted. */
    fun acceptsHeader(values: List<String>): Boolean = majorOfHeader(values)?.let { it in ACCEPTED_MAJORS } == true
}
