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

package org.projectforge.externalapps

import java.io.InputStream
import java.security.SecureRandom
import java.util.HexFormat

/**
 * What the proxies of an app share: [AppWebProxy] (its pages and API below `/<id>/`) and [AppMachineProxy] (its
 * machine API below its `machine.prefix`). The keys of their refusals (`externalApp.proxy.*` of the texts of
 * ProjectForge), their limits, the id of a call and the plain form of a path.
 */
object AppProxies {
    const val KEY_ACCESS_DENIED = "externalApp.proxy.accessDenied"
    const val KEY_NOT_LOGGED_IN = "externalApp.proxy.notLoggedIn"
    const val KEY_NOT_AVAILABLE = "externalApp.proxy.notAvailable"
    const val KEY_PAUSED = "externalApp.proxy.paused"
    const val KEY_INVALID_QUERY = "externalApp.proxy.invalidQuery"
    const val KEY_BUSY = "externalApp.proxy.busy"
    const val KEY_NO_ANSWER = "externalApp.proxy.noAnswer"
    const val KEY_REFUSED = "externalApp.proxy.refused"
    const val KEY_FAILED = "externalApp.proxy.failed"
    const val KEY_UPLOAD_TYPE = "externalApp.proxy.uploadType"
    const val KEY_TOO_LARGE = "externalApp.proxy.tooLarge"

    /** The calls at a time (a bulkhead: the threads of ProjectForge don't all wait for the app). */
    const val MAX_CONCURRENT = 16

    const val SLOT_WAIT_MILLIS = 2_000L

    const val TIMEOUT_SECONDS = 30L

    /** The largest JSON body of a request. */
    const val MAX_REQUEST_BYTES = 1L shl 20

    /** The uploads at a time, their largest body (1 GB) and their time. */
    const val MAX_UPLOADS = 2

    const val MAX_UPLOAD_BYTES = 1L shl 30

    const val UPLOAD_TIMEOUT_SECONDS = 600L

    /** The largest answer (a file to download, a report). */
    const val MAX_DOWNLOAD_BYTES = 64L shl 20

    const val MAX_QUERY_LENGTH = 4096

    /** The header of the id of a call forwarded. */
    const val REQUEST_ID_HEADER = "X-Request-Id"

    private val random = SecureRandom()

    /** A new id of a call: 16 random bytes in hex, of the form an app keeps. */
    fun newRequestId(): String = HexFormat.of().formatHex(ByteArray(16).also { random.nextBytes(it) })

    private val SEGMENT = Regex("""[A-Za-z0-9_-][A-Za-z0-9._-]*""")

    /**
     * [path] (below the prefix of a proxy, from the raw uri) if it is in its plain form: every segment one of [SEGMENT]
     * (no encoding, no `.` or `..`, no empty segment, no parameters), so it names the same route on both sides; else null.
     */
    fun plainPath(path: String): String? =
        path.takeIf { it.isNotEmpty() && it.length <= 1000 && it.split('/').all { s -> SEGMENT.matches(s) } }

    /** Up to [max] bytes of [input], null if it has more. */
    internal fun readAtMost(input: InputStream, max: Long): ByteArray? {
        val bytes = input.readNBytes((max + 1).toInt())
        return bytes.takeIf { it.size <= max }
    }
}
