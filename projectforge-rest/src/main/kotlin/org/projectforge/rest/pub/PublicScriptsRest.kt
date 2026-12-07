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

package org.projectforge.rest.pub

import org.projectforge.rest.config.Rest
import org.projectforge.rest.config.RestUtils
import org.projectforge.rest.core.AccessChecked
import org.springframework.core.io.ByteArrayResource
import org.springframework.core.io.Resource
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/**
 * The setup scripts for servers bundled with ProjectForge (`misc/cve-pilot`, copied into the jar by the build), without
 * login, so that a server can fetch the script in the version of its ProjectForge by curl. Only the names of
 * [SCRIPTS]: nothing of the request reaches the class path.
 */
@RestController
@RequestMapping("${Rest.PUBLIC_URL}/scripts")
class PublicScriptsRest {
    @AccessChecked("PUBLIC: serves only the bundled open-source scripts of a fixed whitelist, no data")
    @GetMapping("{name}")
    fun script(@PathVariable name: String): ResponseEntity<Resource> {
        if (name !in SCRIPTS) return ResponseEntity.notFound().build()
        val bytes = PublicScriptsRest::class.java.classLoader.getResourceAsStream("scripts/$name")?.use { it.readBytes() }
            ?: return ResponseEntity.notFound().build()
        return RestUtils.downloadFile(name, ByteArrayResource(bytes))
    }

    companion object {
        const val CVE_PILOT_SERVER_SBOMS = "cve-pilot-server-sboms.sh"

        /** The scripts delivered; another one in `misc/cve-pilot` stays in the jar only. */
        val SCRIPTS = setOf(CVE_PILOT_SERVER_SBOMS)
    }
}
