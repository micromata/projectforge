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

import io.github.oshai.kotlinlogging.KotlinLogging
import java.io.File
import java.io.IOException

private val log = KotlinLogging.logger {}

/**
 * The log file of an app (`<base dir>/logs/<id>.log`, its stderr): lines appended, and moved to `<name>.1` (replacing
 * the older one) when it reaches [maxBytes]. So it never takes more than twice that, however long the app runs or
 * however often it restarts.
 */
internal class AppLog(val file: File, private val maxBytes: Long = MAX_BYTES) {
    private var failed = false

    @Synchronized
    fun append(line: String) {
        try {
            if (file.length() >= maxBytes) {
                rotate()
            }
            file.appendText(line + "\n")
            failed = false
        } catch (ex: IOException) {
            if (!failed) { // Once, not for every line.
                log.error { "The log of an external app can't be written to $file: ${ex.message}" }
                failed = true
            }
        }
    }

    private fun rotate() {
        val older = File(file.path + ".1")
        older.delete()
        if (!file.renameTo(older)) {
            file.delete()
        }
    }

    companion object {
        const val MAX_BYTES = 10L * 1024 * 1024
    }
}

/** A value of an app or of a request for the log: no line breaks or other control characters, shortened. */
fun loggable(text: String, max: Int = 300): String =
    text.replace(CONTROL, "?").let { if (it.length > max) it.take(max) + "…" else it }

/** The first [max] of a list for the log, the rest counted. */
fun loggable(list: List<String>, max: Int = 20): String =
    list.take(max).joinToString(", ", "[", "]") { loggable(it) } + if (list.size > max) " +${list.size - max}" else ""

private val CONTROL = Regex("""\p{Cntrl}""")
