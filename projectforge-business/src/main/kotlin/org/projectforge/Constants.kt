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

package org.projectforge

import org.projectforge.business.configuration.ConfigurationServiceAccessor
import java.math.BigDecimal

/**
 * Defines different constants (typical length of string columns) usable by plugins and core package.
 * @author Kai Reinhard
 */
object Constants {
  /** The default length of comment strings in the data base. Used by data base definition and front-end validation.  */
  const val COMMENT_LENGTH = 4000

  @JvmField
  val TEN_BILLION = BigDecimal("10000000000")

  @JvmField
  val TEN_BILLION_NEGATIVE = BigDecimal("-10000000000")

  @JvmField
  val HUNDRED_BD = BigDecimal(100)

  const val KB = 1024

  val KB_BD = BigDecimal(KB)

  const val MB = KB * 1024

  val MB_BD = BigDecimal(MB)

  const val GB = MB * 1024

  val GB_BD = BigDecimal(GB)

  const val TB = GB * 1024L

  val TB_BD = BigDecimal(TB)

  /**
   * Default length of text fields in the data-base (4,000).
   */
  const val LENGTH_TEXT = 4000

  /**
   * Default length of comment fields in the data-base (4,000).
   */
  const val LENGTH_COMMENT = 4000

  /**
   * Default length of text fields in the data-base (1,000).
   */
  const val LENGTH_SUBJECT = 1000

  /**
   * Default length of title fields in the data-base (1,000).
   */
  const val LENGTH_TITLE = 1000
  const val RESOURCE_BUNDLE_NAME = "I18nResources"
  const val REACT = "react"
  const val REACT_APP_PATH = "react/"

  /**
   * Base path of the Next.js frontend (projectforge-next), served side-by-side
   * with the legacy React app ([REACT_APP_PATH]) during the migration.
   */
  const val NEXT = "next"
  const val NEXT_APP_PATH = "next/"

  /**
   * Where the production build of projectforge-next links its assets (`assetPrefix` in next.config.ts), although
   * the export keeps them in `_next/`: below the public pages, so an authenticating proxy in front of ProjectForge
   * that opens `/next/public` for the external access of a data transfer area doesn't have to open more.
   */
  const val NEXT_PUBLIC_ASSETS_PATH = "${NEXT_APP_PATH}public/_next/"

  /**
   * The only login page of the application, served by projectforge-next. Both frontends (next and the legacy
   * React app) redirect unauthenticated users here.
   *
   * The name of the query parameter for the url to return to after the login is [NEXT_LOGIN_RETURN_URL_PARAM].
   */
  const val NEXT_LOGIN_URL = "/${NEXT_APP_PATH}login"

  /**
   * Query parameter of [NEXT_LOGIN_URL] carrying the url to return to after the login, e.g.
   * `/next/login?returnUrl=%2Fwa%2Fscripting`. Read by `app/login/page.tsx` of projectforge-next.
   */
  const val NEXT_LOGIN_RETURN_URL_PARAM = "returnUrl"

  /**
   * The login page after a logout: `/next/login?loggedOut`. The parameter keeps the login page from checking the SSO
   * session silently (projectforge.login.sso.autoLogin), which would log the user in again right away.
   */
  const val NEXT_LOGIN_AFTER_LOGOUT_URL = "${NEXT_LOGIN_URL}?loggedOut"
  const val WICKET_APPLICATION_PATH = "wa/"

  /**
   * Building directory of used building tool: maven (target) or gradle (build).
   * Since 8.0.0 gradle is used.
   */
  const val BUILD_DIR = "build"

  /**
   * the name of the event class.
   */
  const val EVENT_CLASS_NAME = "timesheet"
  const val BREAK_EVENT_CLASS_NAME = "ts-break"
  const val TIMESHEET_CALENDAR_ID = -1L
  const val MINYEAR = 1900
  const val MAXYEAR = 2100

  const val WEB_HOME_PAGE_LINK = "https://projectforge.org"

  const val WEB_DOCS_LINK = "$WEB_HOME_PAGE_LINK/docs"

  const val WEB_DOCS_NEWS_LINK = "$WEB_HOME_PAGE_LINK/changelog-posts/"

  const val WEB_DOCS_USER_GUIDE_LINK = "$WEB_DOCS_LINK/userguide/"

  const val WEB_DOCS_LINK_HANDBUCH_LUCENE = "$WEB_DOCS_USER_GUIDE_LINK#full_indexed_search"

  const val WEB_DOCS_ADMIN_GUIDE_LINK = "$WEB_DOCS_LINK/adminguide/"

  const val WEB_DOCS_ADMIN_GUIDE_SECURITY_CONFIG_LINK = "$WEB_DOCS_ADMIN_GUIDE_LINK#securityconfig"

  const val SECONDS_PER_MINUTE = 60

  val SECONDS_PER_MINUTE_BD = BigDecimal(SECONDS_PER_MINUTE)

  const val SECONDS_PER_HOUR = SECONDS_PER_MINUTE * 60

  val SECONDS_PER_HOUR_BD = BigDecimal(SECONDS_PER_HOUR)

  const val SECONDS_PER_DAY = SECONDS_PER_HOUR * 24

  val SECONDS_PER_DAY_BD = BigDecimal(SECONDS_PER_DAY)

  const val SECONDS_PER_WEEK = SECONDS_PER_DAY * 7

  val SECONDS_PER_WEEK_BD = BigDecimal(SECONDS_PER_WEEK)

  const val MILLIS_PER_SECOND = 1_000L

  val MILLIS_PER_SECOND_BD = BigDecimal(MILLIS_PER_SECOND)

  const val MILLIS_PER_MINUTE = 60 * MILLIS_PER_SECOND

  val MILLIS_PER_MINUTE_BD = BigDecimal(MILLIS_PER_MINUTE)

  const val MILLIS_PER_HOUR = MILLIS_PER_MINUTE * 60

  val MILLIS_PER_HOUR_BD = BigDecimal(MILLIS_PER_HOUR)

  const val MILLIS_PER_DAY = MILLIS_PER_HOUR * 24

  val MILLIS_PER_DAY_BD = BigDecimal(MILLIS_PER_DAY)

  const val MILLIS_PER_WEEK = MILLIS_PER_DAY * 7

  val MILLIS_PER_WEEK_BD = BigDecimal(MILLIS_PER_WEEK)

  /** Read on every use: the currency symbol can be changed without a restart (setup page, properties editor). */
  val CURRENCY_SYMBOL: String
    get() = ConfigurationServiceAccessor.get()?.currencySymbol ?: "€"

  @JvmStatic
  fun isTimesheetCalendarId(id: Long?): Boolean {
    return id == TIMESHEET_CALENDAR_ID
  }
}
