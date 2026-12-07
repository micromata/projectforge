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

package org.projectforge.rest.core

import org.projectforge.framework.i18n.translateMsg
import org.projectforge.ui.ResponseAction
import org.projectforge.ui.ValidationError
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity

/**
 * Thrown by `newBaseDTO` (or `newBaseDO`) if the preset asked for by the request parameters of `newEntry` can't be
 * built, e.g. `/invoice/new?order=…&orderPosition=…` naming a position of another order.
 *
 * Answered by [AbstractEntityRest.getNewEntry] with HTTP 406 and the message as validation error, like a refused
 * save. A [org.projectforge.common.i18n.UserException] would be answered with HTTP 200 and a toast instead (see
 * GlobalDefaultExceptionHandler), which a client fetching the preset as plain JSON would take for the preset.
 */
class NewEntryPresetException(val i18nKey: String, vararg val params: Any?) : RuntimeException(i18nKey) {
    fun toResponseEntity(): ResponseEntity<Any> {
        val error = ValidationError(translateMsg(i18nKey, *params), messageId = i18nKey)
        return ResponseEntity(ResponseAction(validationErrors = listOf(error)), HttpStatus.NOT_ACCEPTABLE)
    }
}
