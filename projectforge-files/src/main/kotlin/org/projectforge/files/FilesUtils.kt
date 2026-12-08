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

package org.projectforge.files

import com.fasterxml.jackson.annotation.JsonInclude
import io.github.oshai.kotlinlogging.KotlinLogging
import org.projectforge.common.json.PfJsonMapper
import org.projectforge.common.json.fieldsOnly
import org.projectforge.common.json.inclusion
import tools.jackson.databind.SerializationFeature

private val log = KotlinLogging.logger {}

object FilesUtils {

  private val mapper = PfJsonMapper.builder()
    .fieldsOnly()
    .inclusion(JsonInclude.Include.NON_NULL)
    .disable(SerializationFeature.FAIL_ON_SELF_REFERENCES)
    .build()

  fun toJson(obj: Any): String {
    return try {
      mapper.writeValueAsString(obj)
    } catch (ex: Exception) {
      val id = System.currentTimeMillis()
      log.error(ex) { "Exception while serializing object of type '${obj::class.java.simpleName}' #$id: ${ex.message}" }
      "[*** Exception while serializing object of type '${obj::class.java.simpleName}', see log files #$id for more details.]"
    }
  }
}
