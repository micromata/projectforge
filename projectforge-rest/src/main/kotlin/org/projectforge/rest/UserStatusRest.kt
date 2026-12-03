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

package org.projectforge.rest

import com.fasterxml.jackson.annotation.JsonProperty
import io.github.oshai.kotlinlogging.KotlinLogging
import org.projectforge.Constants
import org.projectforge.PageRoutes
import org.projectforge.SystemAlertMessage
import org.projectforge.business.chat.ChatUnreadCounter
import org.projectforge.business.fibu.EmployeeDao
import org.projectforge.business.notification.NotificationDao
import org.projectforge.business.timesheet.TimesheetTimeGridService
import org.projectforge.business.user.UserAvatarCache
import org.projectforge.business.user.UserLocale
import org.projectforge.common.DateFormatType
import org.projectforge.feature.FeatureService
import org.projectforge.framework.access.AccessChecker
import org.projectforge.framework.i18n.translate
import org.projectforge.jira.JiraUtils
import org.projectforge.framework.persistence.user.api.ThreadLocalUserContext
import org.projectforge.framework.time.DateFormats
import org.projectforge.framework.time.PFDateCompatibilityUtils
import org.projectforge.framework.time.PFDayUtils
import org.projectforge.framework.time.TimeNotation
import org.projectforge.login.LoginService
import org.projectforge.menu.builder.MenuItemDefId
import org.projectforge.rest.config.Rest
import org.projectforge.rest.core.SessionCsrfService
import org.projectforge.rest.feature.FeaturePathIndex
import org.projectforge.rest.pub.SystemStatusRest
import org.projectforge.ui.AutoCompletion
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.text.DecimalFormatSymbols
import java.time.DayOfWeek
import jakarta.servlet.http.HttpServletRequest

private val log = KotlinLogging.logger {}

/**
 * This rest service should be available without login (public).
 */
@RestController
@RequestMapping("${Rest.URL}/userStatus")
open class UserStatusRest {

  @Autowired
  private lateinit var accessChecker: AccessChecker

  @Autowired
  private lateinit var featureService: FeatureService

  @Autowired
  private lateinit var featurePathIndex: FeaturePathIndex

  @Autowired
  private lateinit var systemStatusRest: SystemStatusRest

  @Autowired
  private lateinit var employeeDao: EmployeeDao

  @Autowired
  private lateinit var userAvatarCache: UserAvatarCache

  @Autowired
  private lateinit var notificationDao: NotificationDao

  @Autowired
  private lateinit var sessionCsrfService: SessionCsrfService

  @Autowired
  private lateinit var chatUnreadCounter: ChatUnreadCounter

  @Autowired
  private lateinit var timesheetTimeGridService: TimesheetTimeGridService

  @Autowired
  private lateinit var uiSettingsRest: UISettingsRest

  data class UserData(
    var username: String? = null,
    var organization: String? = null,
    var fullname: String? = null,
    var lastName: String? = null,
    var firstName: String? = null,
    var userId: Long? = null,
    var employeeId: Long? = null,
    var locale: String? = null,
    var timeZone: String? = null,
    var dateFormat: String? = null,
    var dateFormatShort: String? = null,
    var timestampFormatMinutes: String? = null,
    var timestampFormatSeconds: String? = null,
    var timestampFormatMillis: String? = null,
    var jsDateFormat: String? = null,
    var jsDateFormatShort: String? = null,
    var jsTimestampFormatMinutes: String? = null,
    var jsTimestampFormatSeconds: String? = null,
    var firstDayOfWeek: DayOfWeek? = null,
    var timeNotation: TimeNotation? = null,
    var currency: String? = Constants.CURRENCY_SYMBOL,
    var thousandSeparator: Char? = null,
    var decimalSeparator: Char? = null,
    /** The version of the user's avatar for the user menu (see UserAvatarRest), null without one. */
    var avatarVersion: Long? = null,
    /** The grid of the times of time sheets in minutes (5, 10, 15, 20 or 30), see TimesheetTimeGridConfig. */
    var timesheetTimeGridMinutes: Int? = null,
    /**
     * The month (1 = January, ..., 12) the fiscal year begins with, the same for every user (see
     * [org.projectforge.framework.configuration.ConfigurationParam.FIBU_FISCAL_YEAR_START_MONTH]). 1: the fiscal
     * year is the calendar year, and projectforge-next doesn't distinguish the two.
     */
    var fiscalYearStartMonth: Int? = null,
  ) {
    /**
     * 0 - Sunday, 1 - Monday, ...
     */
    @get:JsonProperty
    val firstDayOfWeekSunday0: Int?
      get() = PFDateCompatibilityUtils.getCompatibilityDayOfWeekSunday0Value(firstDayOfWeek)

    /**
     * 1 - Monday, ..., 7 - Sunday
     */
    @get:JsonProperty
    val isoFirstDayOfWeekValue: Int?
      get() = PFDayUtils.getISODayOfWeekValue(firstDayOfWeek)

  }

  data class Result(
    val userData: UserData,
    val systemData: SystemStatusRest.SystemData,
    val alertMessage: String? = null,
    /**
     * CSRF token of the user's session, sent by projectforge-next in every state-changing call
     * (header [org.projectforge.rest.core.RestCsrfProtection.CSRF_TOKEN_HEADER]).
     * Taken from here because it is the one call next makes on every app start.
     */
    val csrfToken: String? = null,
    /**
     * True if the user is a member of the admin group.
     *
     * Needed by projectforge-next, which declares its menus in the frontend and therefore has to decide itself
     * whether to offer an admin only action (e. g. rebuilding the whole search index).
     */
    val adminUser: Boolean = false,
    /**
     * True if the user may see inactive persons (deactivated users, employees who left) in the pickers, see
     * [AutoCompletion.SHOW_INACTIVE_PERSONS_GROUPS]. projectforge-next offers its "show inactive" checkbox for
     * users and employees only then; the backend enforces it anyway.
     */
    val showInactivePersons: Boolean = false,
    /**
     * The JIRA configuration projectforge-next needs to turn issue keys into links itself (see
     * [JiraUtils.getClientConfig]), sent only where JIRA is configured.
     */
    val jira: JiraUtils.JiraClientConfig? = null,
    /**
     * Text of the persistent warning banner shown on every page of the old React web app (see
     * AuthorizedRoutes), pointing the user to the new version and asking for feedback on what's still
     * missing there. Translated server-side into the user's locale. projectforge-next doesn't render it
     * (it is the new version); the old Wicket pages take the same text directly via I18nResources.
     */
    val legacyBannerText: String? = null,
    /**
     * Link text of the feedback link in the old-version warning banner (target: /next/feedback).
     */
    val legacyBannerFeedbackText: String? = null,
    /**
     * The REST categories that have a projectforge-next version ([PageRoutes.categories]). The old
     * React web app shows the warning banner only on a page whose category is in this set - a page that
     * hasn't been migrated has no new version to point to. The React route's first path segment is the
     * category (the legacy app mounts pages under `<category>`), so the client matches on it.
     */
    val migratedCategories: Set<String> = emptySet(),
    /**
     * The summary of the user's notifications visible in the app. projectforge-next polls the user status (on
     * window focus and page changes) and loads the notifications themselves (NotificationRest) only if it changed.
     */
    val notifications: NotificationDao.Summary? = null,
    /**
     * The switched off features (projectforge.features.*, inactive plugins): the frontend hides what calls them on
     * every page (e.g. the quick search).
     */
    val disabledFeatures: List<String> = emptyList(),
    /**
     * The next routes of the switched off features, see [FeaturePathIndex.nextRoutes]: the frontend shows "not
     * found" for them (the server answers 404 anyway, but not on navigating inside the app).
     */
    val featureRoutes: FeaturePathIndex.NextRoutes? = null,
    /**
     * The unread messages of the user in all their chat rooms and direct messages, for the badge of the top bar
     * (so the client needn't load both lists for it). 0 if the chat is switched off or counting fails.
     */
    val chatUnread: Int = 0,
    /**
     * The user's theme of projectforge-next (`light`, `dark`, `system`, see [UISettingsRest.getTheme]): the mobile
     * app shows its own screens in it too and follows a change made in the web pages with the next poll.
     */
    val theme: String? = null,
  )

  @GetMapping
  fun loginTest(request: HttpServletRequest): ResponseEntity<Result> {
    // A rest client authenticated by a token (e. g. the app) has no session: its user is the one of the request.
    val user = LoginService.getUser(request) ?: ThreadLocalUserContext.loggedInUser
    ?: return ResponseEntity(HttpStatus.UNAUTHORIZED)
    var employeeId: Long? = user.getTransientAttribute("employeeId") as Long?
    if (employeeId == null) {
      employeeId = employeeDao.findEmployeeIdByByUserId(user.id) ?: -1
      user.setTransientAttribute("employeeId", employeeId) // Avoid multiple calls of db
    }
    val firstDayOfWeek = ThreadLocalUserContext.firstDayOfWeek
    val userData = UserData(
      username = user.username,
      organization = user.organization,
      fullname = user.getFullname(),
      firstName = user.firstname,
      lastName = user.lastname,
      userId = user.id,
      employeeId = employeeId,
      avatarVersion = userAvatarCache.getVersion(user.id), // The own one, visible anyway.
      timesheetTimeGridMinutes = timesheetTimeGridService.get(),
      fiscalYearStartMonth = PFDayUtils.fiscalYearStartMonth,
      locale = ThreadLocalUserContext.localeAsString,
      timeZone = ThreadLocalUserContext.timeZone.id,
      timeNotation = DateFormats.ensureAndGetDefaultTimeNotation(),
      dateFormat = DateFormats.getFormatString(DateFormatType.DATE),
      dateFormatShort = DateFormats.getFormatString(DateFormatType.DATE_SHORT),
      timestampFormatMinutes = DateFormats.getFormatString(DateFormatType.DATE_TIME_MINUTES),
      timestampFormatSeconds = DateFormats.getFormatString(DateFormatType.DATE_TIME_SECONDS),
      timestampFormatMillis = DateFormats.getFormatString(DateFormatType.DATE_TIME_MILLIS),
      firstDayOfWeek = firstDayOfWeek,
      thousandSeparator = DecimalFormatSymbols(UserLocale.determineUserLocale()).groupingSeparator,
      decimalSeparator = DecimalFormatSymbols(UserLocale.determineUserLocale()).decimalSeparator,

      )
    userData.jsDateFormat = convertToJavascriptFormat(userData.dateFormat)
    userData.jsDateFormatShort = convertToJavascriptFormat(userData.dateFormatShort)
    userData.jsTimestampFormatMinutes = convertToJavascriptFormat(userData.timestampFormatMinutes)
    userData.jsTimestampFormatSeconds = convertToJavascriptFormat(userData.timestampFormatSeconds)

    val systemData = systemStatusRest.currentSystemData
    // Rest clients authenticated by token have no session and need no CSRF token (see RestCsrfProtection).
    val csrfToken = request.getSession(false)?.let { sessionCsrfService.createServerData(request).csrfToken }
    return ResponseEntity<Result>(
      Result(
        userData,
        systemData,
        SystemAlertMessage.alertMessage,
        csrfToken,
        accessChecker.isLoggedInUserMemberOfAdminGroup,
        accessChecker.isLoggedInUserMemberOfGroup(*AutoCompletion.SHOW_INACTIVE_PERSONS_GROUPS),
        JiraUtils.getClientConfig().takeIf { it.configured },
        legacyBannerText = translate("legacyVersion.banner.text"),
        legacyBannerFeedbackText = translate("legacyVersion.banner.feedback"),
        migratedCategories = PageRoutes.categories,
        disabledFeatures = featureService.disabledFeatureIds(),
        featureRoutes = featurePathIndex.nextRoutes(),
        chatUnread = if (featureService.isEnabled(MenuItemDefId.CHAT)) chatUnreadCounter.countUnread() else 0,
        notifications = user.id?.let { userId ->
          runCatching { notificationDao.summary(userId) }
            .onFailure { log.error(it) { "Can't read the notifications of user #$userId: ${it.message}" } }
            .getOrNull()
        },
        theme = runCatching { uiSettingsRest.getTheme().theme }.getOrNull(),
      ),
      HttpStatus.OK
    )
  }

  companion object {
    /**
     * 'dd.MM.yyyy HH:mm:ss' -> 'DD.MM.YYYY HH:mm:ss'.
     */
    fun convertToJavascriptFormat(dateFormat: String?): String? {
      if (dateFormat == null) return null
      return dateFormat.replace('d', 'D', false)
        .replace('y', 'Y', false)
    }
  }
}
