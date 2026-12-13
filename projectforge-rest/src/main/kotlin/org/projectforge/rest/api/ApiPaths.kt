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


package org.projectforge.rest.api

/**
 * The paths of the api for machine clients, authenticated by api keys only (see [ApiKeyAuthenticationFilter]).
 */
object ApiPaths {
    /**
     * Version 1. A breaking change of an endpoint goes into a new version, the old one stays for its clients.
     */
    const val V1 = "/api/v1"

    /**
     * The endpoints of the platform contract the Micromata Hub calls (provisioning, outbox; module projectforge-m-hub).
     * They authenticate by the signed tokens of the Hub themselves, not by api keys: [ApiKeyAuthenticationFilter] and
     * [ApiKeyScopeInterceptor] leave them out. Nothing else belongs below this path.
     */
    const val PLATFORM = "$V1/platform"

    /** Whether [path] (without the context path) is one of [PLATFORM]. */
    fun isPlatformPath(path: String): Boolean = path.startsWith("$PLATFORM/")
}
