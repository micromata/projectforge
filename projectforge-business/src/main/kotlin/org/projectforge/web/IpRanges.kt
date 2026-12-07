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


package org.projectforge.web

import java.net.InetAddress

/**
 * A list of ip addresses and CIDR ranges (IPv4 and IPv6), e. g. `10.0.0.0/8, 192.168.1.5, 2001:db8::/32`, and the
 * check whether an address is one of them.
 *
 * Only ip literals are accepted, never host names: resolving a name would turn a configured or posted value into a
 * dns lookup (see [parseAddress]).
 *
 * Used by [TrustedProxies] (`projectforge.security.trustedProxies`) and by the ip restriction of api keys
 * ([org.projectforge.business.user.apikey.ApiKeyDO.allowedIps]).
 */
class IpRanges private constructor(private val ranges: List<Range>) {
    private class Range(val address: ByteArray, val prefixLength: Int) {
        fun matches(candidate: ByteArray): Boolean {
            if (candidate.size != address.size) {
                return false // Don't compare an IPv4 address with an IPv6 one.
            }
            var remainingBits = prefixLength
            for (i in address.indices) {
                if (remainingBits <= 0) {
                    return true
                }
                if (remainingBits >= 8) {
                    if (candidate[i] != address[i]) {
                        return false
                    }
                    remainingBits -= 8
                } else {
                    // Compare the remaining bits of this byte only, the mask has its high bits set.
                    val mask = (0xFF shl (8 - remainingBits)) and 0xFF
                    return (candidate[i].toInt() and mask) == (address[i].toInt() and mask)
                }
            }
            return true
        }
    }

    /**
     * True, if no range is given at all.
     */
    val isEmpty: Boolean
        get() = ranges.isEmpty()

    /**
     * @param address An ip literal.
     * @return True, if the address is part of any range. Always false for an empty list or an address that isn't an
     * ip literal.
     */
    fun contains(address: String?): Boolean {
        if (address.isNullOrBlank() || ranges.isEmpty()) {
            return false
        }
        val bytes = parseAddress(address) ?: return false
        return ranges.any { it.matches(bytes) }
    }

    /**
     * The result of [parse]: the valid ranges and the entries that aren't an ip address or CIDR range.
     */
    class ParseResult(val ranges: IpRanges, val invalidEntries: List<String>)

    companion object {
        /**
         * @param definition Comma separated ip addresses and CIDR ranges. Empty entries (a trailing comma) are
         * ignored.
         * @return The valid ranges and the invalid entries. The caller decides whether an invalid entry is an error
         * (a value entered by a user) or only worth a warning (the configuration).
         */
        fun parse(definition: String?): ParseResult {
            val ranges = mutableListOf<Range>()
            val invalid = mutableListOf<String>()
            definition?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.forEach { entry ->
                val range = parseRange(entry)
                if (range != null) {
                    ranges.add(range)
                } else {
                    invalid.add(entry)
                }
            }
            return ParseResult(IpRanges(ranges), invalid)
        }

        /**
         * @return The entries of [definition] trimmed and joined by `, `, or null if there is none. For storing a
         * value entered by a user in a normalized form.
         */
        fun normalize(definition: String?): String? {
            return definition?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }
                ?.joinToString(", ")?.ifEmpty { null }
        }

        private fun parseRange(entry: String): Range? {
            val address = parseAddress(entry.substringBefore('/')) ?: return null
            val maxPrefixLength = address.size * 8
            val prefixLength = if (entry.contains('/')) {
                entry.substringAfter('/').toIntOrNull()?.takeIf { it in 0..maxPrefixLength } ?: return null
            } else {
                maxPrefixLength // A single host.
            }
            return Range(address, prefixLength)
        }

        private fun isDottedQuad(value: String): Boolean {
            val parts = value.split('.')
            return parts.size == 4 && parts.all { it.isNotEmpty() && it.length <= 3 && it.toInt() <= 255 }
        }

        /**
         * [InetAddress.getByName] would do a dns lookup for anything that isn't an ip literal, so a header value
         * would turn into a lookup of an attacker chosen name. Square brackets of an IPv6 literal (`[::1]:8080`
         * style) are accepted, a zone id (`fe80::1%eth0`) is dropped.
         *
         * @return The address as bytes (4 for IPv4, 16 for IPv6), or null if it isn't an ip literal.
         */
        fun parseAddress(address: String?): ByteArray? {
            var value = address?.trim() ?: return null
            if (value.isEmpty()) {
                return null
            }
            value = value.removeSurrounding("[", "]").substringBefore('%')
            if (value.isEmpty()) {
                return null
            }
            // Only literals: a digit or a colon at the start rules out a host name (a hostname may contain
            // digits, but must not start with a colon and must not consist of digits and dots only).
            if (!value[0].isDigit() && value[0] != ':') {
                return null
            }
            return try {
                // Since Java 22 an ip literal is required by getByName if the string looks like one, but on
                // older versions a dns lookup for e. g. "1.2.3.4.5" would happen, so check the format first.
                if (value.contains(':')) {
                    if (!value.all { it.isDigit() || it == ':' || it == '.' || it in 'a'..'f' || it in 'A'..'F' }) {
                        return null
                    }
                } else if (!value.all { it.isDigit() || it == '.' } || !isDottedQuad(value)) {
                    // Exactly four octets: InetAddress also takes the legacy short forms ("1.2.3" is 1.2.0.3,
                    // "10" is 0.0.0.10), which nobody means when writing them.
                    return null
                }
                InetAddress.getByName(value).address
            } catch (ex: Exception) {
                null
            }
        }
    }
}
