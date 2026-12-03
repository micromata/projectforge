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

import org.projectforge.business.user.apikey.ApiKeyScope

/**
 * The scope an endpoint of the api ([ApiPaths.V1]) needs. Checked by [ApiKeyScopeInterceptor] before the endpoint is
 * called; an endpoint without this annotation is refused with 403 (deny by default), so a new endpoint can't be
 * reachable by every api key by mistake. `ApiEndpointScopeTest` fails for an api endpoint without it.
 *
 * The scope is necessary but not sufficient: the endpoint still checks the rights of the key's user as usual (DAO
 * access checks), so a key never gets more than its user has.
 *
 * On a method it covers that method, on a class all its endpoints (a method annotation wins).
 */
@Target(AnnotationTarget.FUNCTION, AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
@MustBeDocumented
annotation class ApiKeyScopeRequired(val value: ApiKeyScope)
