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

package org.projectforge.login

import jakarta.annotation.PostConstruct
import jakarta.servlet.ServletRequest
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import jakarta.servlet.http.HttpSession
import io.github.oshai.kotlinlogging.KotlinLogging
import org.projectforge.business.ldap.LdapMasterLoginHandler
import org.projectforge.business.ldap.LdapSlaveLoginHandler
import org.projectforge.business.login.*
import org.springframework.util.ClassUtils
import org.projectforge.business.user.AppDeviceDao
import org.projectforge.business.user.UserAuthenticationsService
import org.projectforge.business.user.UserPrefCache
import org.projectforge.business.user.UserTokenType
import org.projectforge.business.user.filter.CookieService
import org.projectforge.business.user.service.UserService
import org.projectforge.framework.i18n.TimeAgo
import org.projectforge.framework.persistence.user.api.UserContext
import org.projectforge.framework.persistence.user.entities.PFUserDO
import org.projectforge.framework.time.PFDateTime
import org.projectforge.security.My2FARequestConfiguration
import org.projectforge.security.My2FAService
import org.projectforge.web.WebUtils
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.ApplicationContext
import org.springframework.stereotype.Service

private val log = KotlinLogging.logger {}

@Service
open class LoginService {
    private val logoutListeners = mutableListOf<LogoutListener>()

    @Autowired
    private lateinit var applicationContext: ApplicationContext

    @Autowired
    private lateinit var appDeviceDao: AppDeviceDao

    @Autowired
    private lateinit var cookieService: CookieService

    @Autowired
    private lateinit var my2FAService: My2FAService

    @Autowired
    private lateinit var my2FARequestConfiguration: My2FARequestConfiguration

    @Autowired
    private lateinit var ssoLoginConfig: SsoLoginConfig

    @Autowired
    private lateinit var userPrefCache: UserPrefCache

    @Autowired
    private lateinit var userService: UserService

    @Autowired
    private lateinit var userAuthenticationsService: UserAuthenticationsService

    /** Further checks of a session (e.g. a logout at the Micromata Hub), see [SessionValidityCheck]. */
    @Autowired(required = false)
    private var sessionValidityChecks: List<SessionValidityCheck>? = null

    /**
     * If given then this login handler will be used instead of [LoginDefaultHandler]. For ldap please use e. g.
     * org.projectforge.ldap.LdapLoginHandler.
     */
    @Value("\${projectforge.login.handlerClass}")
    private val loginHandlerClass: String? = null

    lateinit var loginHandler: LoginHandler
        private set

    /** The simple class name of the [loginHandler] (of a proxied one too), e.g. `LdapMasterLoginHandler`. */
    open val loginHandlerName: String
        get() = ClassUtils.getUserClass(loginHandler.javaClass).simpleName

    @PostConstruct
    fun init() {
        loginHandler = when (loginHandlerClass) {
            "LdapMasterLoginHandler" -> applicationContext.getBean(LdapMasterLoginHandler::class.java)
            "LdapSlaveLoginHandler" -> applicationContext.getBean(LdapSlaveLoginHandler::class.java)
            else -> {
                // For extensibility (e.g. IdpLoginHandler in projectforge-idp module):
                // discover handler by simple class name to avoid circular module dependencies.
                if (!loginHandlerClass.isNullOrBlank() && loginHandlerClass != "LoginDefaultHandler") {
                    applicationContext.getBeansOfType(LoginHandler::class.java).values
                        .find { ClassUtils.getUserClass(it.javaClass).simpleName == loginHandlerClass }
                        ?: run {
                            log.warn { "No LoginHandler found for class '$loginHandlerClass', falling back to LoginDefaultHandler." }
                            applicationContext.getBean(LoginDefaultHandler::class.java)
                        }
                } else {
                    applicationContext.getBean(LoginDefaultHandler::class.java)
                }
            }
        }
        Login.getInstance().setLoginHandler(loginHandler)
        loginHandler.initialize()
    }

    /**
     * Checks, if the user is logged-in (session) or has a valid stay-logged-in cookie. If not logged-in and a valid
     * stay-logged-in-cookie is found, the user will be logged-in by this method.
     * Handles also 2FA after login.
     */
    fun checkLogin(request: HttpServletRequest, response: HttpServletResponse): UserContext? {
        getUserContext(request)?.let { userContext ->
            // Check 2FA if session is kept alive for a longer time:
            handle2FARequiredAfterLogin(request, userContext)
            if (!ensureSystemAccess(request, response, userContext)) {
                // User has no access or the user has to do a 2FA check first.
                return null
            }
            if (log.isDebugEnabled()) {
                log.debug { "User found in session: ${request.requestURI}" }
            }
            return userContext
        }
        val userContext = checkStayLoggedIn(request, response)
        handle2FARequiredAfterLogin(request, userContext)
        if (!ensureSystemAccess(request, response, userContext)) {
            // User has no access or the user has to do a 2FA check first.
            return null
        }
        return userContext
    }

    private fun ensureSystemAccess(
        request: HttpServletRequest,
        response: HttpServletResponse,
        userContext: UserContext?
    ): Boolean {
        userContext ?: return false
        if (userContext.user?.hasSystemAccess() != true) {
            log.warn { "Logged-in user has no system access (deactivated by admin?). The user will be logged out immediately.: ${userContext.user}" }
            logout(request, response)
            return false
        }
        if (userContext.isPasswordChangedSinceLogin()) {
            log.info { "Password of user #${userContext.user?.id} was changed after the login of this session: logged out." }
            logout(request, response)
            return false
        }
        if (!isAppDeviceOfSessionValid(request, userContext)) {
            log.info { "App device of the web session of user #${userContext.user?.id} was logged out: logged out." }
            logout(request, response)
            return false
        }
        request.getSession(false)?.let { session ->
            sessionValidityChecks?.firstOrNull { !it.isValid(session, userContext) }?.let { check ->
                log.info { "Session of user #${userContext.user?.id} refused by ${check.javaClass.simpleName}: logged out." }
                logout(request, response)
                return false
            }
        }
        return !userContext.new2FARequired
    }

    /**
     * A web session of the mobile app ([appWebLogin]) lives only as long as the app: logged out in "My account", by
     * the admin, by a password change or expired, its sessions end as well. Checked at most every
     * [CHECK_APP_DEVICE_INTERVAL_MS].
     */
    private fun isAppDeviceOfSessionValid(request: HttpServletRequest, userContext: UserContext): Boolean {
        val session = request.getSession(false) ?: return true
        val deviceId = session.getAttribute(SESSION_KEY_APP_DEVICE_ID) as? Long ?: return true
        val lastCheck = session.getAttribute(SESSION_KEY_LAST_APP_DEVICE_CHECK) as? Long
        if (lastCheck != null && System.currentTimeMillis() - lastCheck < CHECK_APP_DEVICE_INTERVAL_MS) {
            return true
        }
        if (!appDeviceDao.isValid(userContext.user?.id, deviceId)) {
            return false
        }
        session.setAttribute(SESSION_KEY_LAST_APP_DEVICE_CHECK, System.currentTimeMillis())
        return true
    }

    /**
     * Logs the user of a mobile app into a new web session, for the ProjectForge pages the app shows in its WebView
     * (`POST /rs/app/webSession`). The caller has authenticated the request by the app token, the user and the device
     * come from its row in the database.
     *
     * The session inherits the second factor of the app's browser login ([lastSuccessful2FA]) and nothing else. It gets
     * a new id ([internalLogin], session fixation) and is bound to the device ([isAppDeviceOfSessionValid]).
     *
     * @return false, if the second factor of the app is too old for a login (`projectforge.2fa.loginExpiryDays`): no
     * session then, the app has to log in again in the browser.
     */
    fun appWebLogin(request: HttpServletRequest, user: PFUserDO, lastSuccessful2FA: Long?, deviceId: Long): Boolean {
        val userId = user.id ?: return false
        val userContext = UserContext(user)
        userContext.lastSuccessful2FA = lastSuccessful2FA
        userContext.authenticatorAppConfigured = userAuthenticationsService.isAuthenticatorAppConfigured(userId)
        if (check2FARequiredAfterLogin(userContext)) {
            return false
        }
        internalLogin(request, userContext)
        request.getSession(false)?.let { session ->
            session.setAttribute(SESSION_KEY_APP_DEVICE_ID, deviceId)
            session.setAttribute(SESSION_KEY_LAST_APP_DEVICE_CHECK, System.currentTimeMillis())
            session.setAttribute(SESSION_KEY_LAST_2FA_AFTER_LOGIN_CHECK, System.currentTimeMillis())
        }
        log.info { "User #$userId logged in to a web session by the token of app device #$deviceId." }
        return true
    }

    /**
     * The rule of a login (`projectforge.2fa.loginExpiryDays`) for a client without a session, which never logs in
     * again: the mobile app, whose [UserContext.lastSuccessful2FA] is the second factor of its browser login. Too
     * old, its requests are refused until it logs in again in the browser (see `RestAuthenticationUtils.doFilter`).
     */
    fun is2FARequiredAfterLogin(userContext: UserContext): Boolean {
        return check2FARequiredAfterLogin(userContext)
    }

    /**
     * Tries to authenticate the user with the given credentials. Stay-logged-in flag will also be handled.
     * Brute force attacks will be prevented by using [LoginProtection].
     * Handles also 2FA after login.
     */
    fun authenticate(
        request: HttpServletRequest,
        response: HttpServletResponse,
        loginData: LoginData
    ): LoginResultStatus {
        val loginResult = authenticate(request, loginData)
        val user = loginResult.user
        val userId = user?.id
        if (user == null || loginResult.loginResultStatus != LoginResultStatus.SUCCESS || userId == null) {
            return loginResult.loginResultStatus
        }
        log.info { "User successfully logged in: " + user.userDisplayName }
        // Execute login:
        val userContext = UserContext(user)
        handle2FARequiredAfterLogin(request, userContext)
        internalLogin(request, userContext)
        if (loginData.stayLoggedIn == true) {
            if (userContext.new2FARequired) {
                // The password alone doesn't earn a 30 day cookie: whoever aborts the second factor must not
                // walk away with one. Park the wish and redeem it in onSecondFactorSucceeded.
                // After internalLogin, because that one starts a new session (session fixation).
                request.getSession(false)?.setAttribute(SESSION_KEY_STAY_LOGGED_IN_REQUESTED, true)
                log.info { "Stay-logged-in requested by ${user.userDisplayName}, but 2FA is pending: the cookie is issued after the second factor." }
            } else {
                cookieService.addStayLoggedInCookie(request, response, userService.find(userId, false))
            }
        }
        return LoginResultStatus.SUCCESS
    }

    /**
     * To be called whenever a second factor was checked successfully, right where the last2FA cookie is
     * written ([org.projectforge.rest.my2fa.My2FAServicesRest] and the WebAuthn endpoints). Issues the
     * stay-logged-in cookie the user asked for at login time, if any.
     *
     * Renews the session id: the session gained privileges (session fixation, as at login in [internalLogin]). The
     * attributes, the CSRF token included, are kept.
     */
    fun onSecondFactorSucceeded(request: HttpServletRequest, response: HttpServletResponse) {
        val session = request.getSession(false) ?: return
        request.changeSessionId()
        // Consume it in any case: a later in-session 2FA check must not inherit a cookie the user asked for
        // at login time.
        val requested = session.getAttribute(SESSION_KEY_STAY_LOGGED_IN_REQUESTED) as? Boolean
        session.removeAttribute(SESSION_KEY_STAY_LOGGED_IN_REQUESTED)
        if (requested != true) {
            return
        }
        val userId = getUserContext(request)?.user?.id ?: return
        cookieService.addStayLoggedInCookie(request, response, userService.find(userId, false))
        log.info { "Stay-logged-in cookie issued for user #$userId after a successful second factor." }
    }

    private fun authenticate(request: HttpServletRequest, loginData: LoginData): LoginResult {
        if (loginData.username.isNullOrBlank() || loginData.password?.isNotEmpty() != true) {
            // Nothing to check (UserService.authenticateUser would throw on an empty password: a 500 instead of this).
            return LoginResult().setLoginResultStatus(LoginResultStatus.FAILED)
        }
        val loginProtection = LoginProtection.instance()
        val clientIpAddress = getClientIp(request)
        // Spraying: one password against many users stays below the thresholds of each user and ip address.
        val passwordKey = loginProtection.passwordKey(loginData.password)
        val offset = loginProtection.getFailedLoginTimeOffsetIfExists(
            loginData.username, clientIpAddress, passwordKey = passwordKey
        )
        if (offset > 0) {
            val seconds = (offset / 1000).toString()
            log.warn { "The account for '${loginData.username}' is locked for $seconds seconds due to failed login attempts. Please try again later." }

            val numberOfFailedAttempts =
                loginProtection.getNumberOfFailedLoginAttempts(
                    loginData.username, clientIpAddress, passwordKey = passwordKey
                )
            return LoginResult().setLoginResultStatus(LoginResultStatus.LOGIN_TIME_OFFSET).setMsgParams(
                seconds,
                numberOfFailedAttempts.toString()
            )
        }
        if (!ssoLoginConfig.isPasswordLoginAllowed(loginData.username)) {
            // Only SSO logs in (projectforge.login.sso.passwordLogin=false): refused without checking the password, but
            // answered and counted like a wrong password, so the users of the emergency access (passwordLoginUsers)
            // can't be told from the others.
            LoginHandler.clearPassword(loginData.password)
            log.warn { "Password login refused for '${logSafe(loginData.username)}': only SSO logs in (projectforge.login.sso.passwordLogin=false or the Hub mode)." }
            loginProtection.incrementFailedLoginTimeOffset(
                loginData.username, clientIpAddress, passwordKey = passwordKey
            )
            return LoginResult().setLoginResultStatus(LoginResultStatus.FAILED)
        }
        val result = loginHandler.checkLogin(loginData.username, loginData.password)
        LoginHandler.clearPassword(loginData.password)
        if (result.loginResultStatus == LoginResultStatus.SUCCESS) {
            loginProtection.clearLoginTimeOffset(result.user?.username, result.user?.id, clientIpAddress)
        } else if (result.loginResultStatus == LoginResultStatus.FAILED) {
            loginProtection.incrementFailedLoginTimeOffset(
                loginData.username, clientIpAddress, passwordKey = passwordKey
            )
        }
        return result
    }

    /** A login name as typed by anybody: shortened, without control characters (no forged log lines). */
    private fun logSafe(text: String?): String = (text ?: "").take(100).replace(Regex("\\p{Cntrl}"), "_")

    private fun getClientIp(request: ServletRequest): String? {
        return WebUtils.getClientIp(request)
    }

    /**
     * @param request
     * @param response Needed for clearing cookies.
     */
    fun logout(request: HttpServletRequest, response: HttpServletResponse) {
        val user = getUser(request)
        logoutListeners.forEach {
            it.logout(request, response)
        }
        request.getSession(false)?.let { session ->
            session.removeAttribute(SESSION_KEY_USER)
            session.removeAttribute(SESSION_KEY_STAY_LOGGED_IN_REQUESTED)
            session.invalidate()
        }
        // Before clearing the cookies: this needs the token from the request. Invalidates the token of *this*
        // device only, the user's other devices stay logged in - that's the point of one token per device.
        // Deleting the row as well as the cookie, because a copied cookie would otherwise stay valid for 30
        // days.
        cookieService.invalidateStayLoggedInToken(request)
        cookieService.clearAllCookies(request, response)
        user?.id?.let { userId ->
            userPrefCache.flushToDB(userId)
            userPrefCache.clear(userId)
            log.info { "User '${user.username}' (#$userId) logged out." }
        }
    }

    fun register(listener: LogoutListener) {
        if (logoutListeners.contains(listener)) {
            log.warn { "Don't register listener twice: ${listener::class.java}." }
        } else {
            logoutListeners.add(listener)
        }
    }

    private fun checkStayLoggedIn(request: HttpServletRequest, response: HttpServletResponse): UserContext? {
        if (ssoLoginConfig.hubMode) {
            // The Hub mode logs in by the Hub only (contract 14.8): a stay-logged-in cookie of before is never taken.
            return null
        }
        val userContext = cookieService.checkStayLoggedIn(request, response) ?: return null
        val userId = userContext.user?.id
        val lastSuccessfulFA = if (userId != null) cookieService.getLast2FA(request, userId) else null
        userContext.lastSuccessful2FA = lastSuccessfulFA
        val timeOfLastSuccessful2FA = PFDateTime.fromOrNull(lastSuccessfulFA)
        val last2FAText =
            if (timeOfLastSuccessful2FA != null) ", last successful 2FA: ${timeOfLastSuccessful2FA.isoString} UTC (${
                TimeAgo.getMessage(timeOfLastSuccessful2FA)
            })" else ""
        log.info { "User's stay logged-in cookie found: ${request.requestURI}$last2FAText" }
        if (log.isDebugEnabled()) {
            request.cookies?.forEach { cookie ->
                log.debug { "Cookie found: ${cookie.name}, path=${cookie.path}, secure=${cookie.secure}, maxAge=${cookie.maxAge}, domain=${cookie.domain}" }
            }
        }
        internalLogin(request, userContext)
        return userContext
    }

    /**
     * @return true, if 2FA is required after login, otherwise false.
     */
    private fun check2FARequiredAfterLogin(userContext: UserContext): Boolean {
        if (my2FARequestConfiguration.isExempt(userContext.user?.username)) {
            return false
        }
        my2FARequestConfiguration.loginExpiryDays.let { days ->
            if (days != null) {
                if (!my2FAService.checklastSuccessful2FA(days.toLong(), My2FAService.Unit.DAYS, userContext)) {
                    log.info { "User is forced for 2FA after login: ${userContext.user?.username}." }
                    return true
                }
            } else {
                // Check current logged-in user if Authenticator-App is configured and no 2FA is done for now.
                if (userContext.lastSuccessful2FA == null && userContext.authenticatorAppConfigured == true) {
                    log.info { "User is forced for 2FA after login: ${userContext.user?.username}, because his/her Authenticator App is configured." }
                    return true
                }
            }
        }
        return false
    }

    /**
     * Sets the userContext flag new2FARequired to true, if a 2FA is required after login or if session is a long running
     * one and 2FA is required.
     */
    private fun handle2FARequiredAfterLogin(request: HttpServletRequest, userContext: UserContext?) {
        userContext ?: return
        if (userContext.authenticatorAppConfigured == null) {
            // State of Authenticator App isn't yet given:
            val userId =
                userContext.user?.id ?: throw IllegalArgumentException("User id in UserContext is null (not expected).")
            userContext.authenticatorAppConfigured = userAuthenticationsService.isAuthenticatorAppConfigured(userId)
        }
        if (userContext.new2FARequired) {
            // Already set.
            return
        }
        request.getSession(false)?.getAttribute(SESSION_KEY_LAST_2FA_AFTER_LOGIN_CHECK)?.let { value ->
            if (System.currentTimeMillis() - (value as Long) < CHECK_2FA_AFTER_LOGIN_INTERVAL_MS) {
                // Don't need to re-check.
                return
            }
        }
        if (check2FARequiredAfterLogin(userContext)) {
            userContext.new2FARequired = true
        }
        request.getSession(false)?.setAttribute(SESSION_KEY_LAST_2FA_AFTER_LOGIN_CHECK, System.currentTimeMillis())
    }

    companion object {
        private const val SESSION_KEY_USER = "LoginService.user"
        private const val SESSION_KEY_LAST_2FA_AFTER_LOGIN_CHECK = "LoginService.last2FALoginCheck"

        /**
         * The user ticked "stay logged in" at login, but a second factor was still pending, see
         * [LoginService.onSecondFactorSucceeded].
         */
        private const val SESSION_KEY_STAY_LOGGED_IN_REQUESTED = "LoginService.stayLoggedInRequested"

        // Check hourly
        private const val CHECK_2FA_AFTER_LOGIN_INTERVAL_MS = 3_600_000

        /** The app device a web session belongs to, see [appWebLogin]. */
        private const val SESSION_KEY_APP_DEVICE_ID = "LoginService.appDeviceId"

        /** Time of the last check of the app device of a web session. Public for the tests (pretending the check is due). */
        const val SESSION_KEY_LAST_APP_DEVICE_CHECK = "LoginService.lastAppDeviceCheck"

        private const val CHECK_APP_DEVICE_INTERVAL_MS = 60_000

        /**
         * Used for storing given userContext in user's session. A new session id is generated (avoids attack with session fixation).
         * Should only be used internally by [LoginService] itself and setup page.
         * @param request
         * @param userContext
         */
        @JvmStatic
        fun internalLogin(request: HttpServletRequest, userContext: UserContext?) {
            // Session Fixation: Change JSESSIONID after login (due to security reasons / XSS attack on login page)
            request.getSession(false)?.let { session ->
                if (!session.isNew) {
                    session.invalidate()
                }
            }
            val session = request.getSession(true) // create the session
            // do the login (store the user in the session, or whatever)
            session.setAttribute(SESSION_KEY_USER, userContext)
        }

        /**
         * Stores the given userContext in the current session without renewing it. Only for logins whose session
         * id was already renewed by the authentication itself, e. g. the OAuth2 login of the gateway via Spring
         * Security: [internalLogin] would invalidate the session together with Spring's security context.
         */
        @JvmStatic
        fun internalLoginInCurrentSession(request: HttpServletRequest, userContext: UserContext) {
            request.getSession(true).setAttribute(SESSION_KEY_USER, userContext)
        }

        /**
         * @return true, if the session of the request was opened by an app token ([appWebLogin]). Such a session
         * must not register further apps: a stolen token would otherwise mint new ones, which outlive its revocation.
         */
        @JvmStatic
        fun isAppWebSession(request: HttpServletRequest): Boolean {
            return request.getSession(false)?.getAttribute(SESSION_KEY_APP_DEVICE_ID) != null
        }

        /** The user context of [session] as it is stored there (not refreshed), null if none is logged in. */
        @JvmStatic
        fun getUserContext(session: HttpSession): UserContext? =
            try {
                session.getAttribute(SESSION_KEY_USER) as? UserContext
            } catch (ex: IllegalStateException) {
                null // invalidated meanwhile
            }

        @JvmStatic
        fun getUser(request: HttpServletRequest): PFUserDO? {
            return getUserContext(request)?.user
        }

        /**
         * @param request
         * @param createSession Default is false (no new session is created if none existing).
         */
        @JvmStatic
        @JvmOverloads
        fun getUserContext(request: HttpServletRequest, createSession: Boolean = false): UserContext? {
            val session = request.getSession(createSession) ?: return null
            val userContext = session.getAttribute(SESSION_KEY_USER) as? UserContext?
            userContext?.refreshUser() // Refresh user from cache: might be deactivated or changed in the meantime.
            if (log.isDebugEnabled()) {
                log.debug { "User '${userContext?.user?.username}' successfully restored from http session (request=${request.requestURI})." }
            }
            return userContext
        }
    }
}
