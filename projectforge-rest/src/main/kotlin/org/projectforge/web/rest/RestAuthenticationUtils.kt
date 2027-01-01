/////////////////////////////////////////////////////////////////////////////
//
// Project ProjectForge Community Edition
//         www.projectforge.org
//
// Copyright (C) 2001-2027 Micromata GmbH, Germany (www.micromata.com)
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

package org.projectforge.web.rest

import io.github.oshai.kotlinlogging.KotlinLogging
import org.projectforge.common.logging.error
import org.projectforge.rest.core.RestLogEvents
import org.projectforge.Constants
import org.projectforge.SystemStatus
import org.projectforge.business.login.LoginProtection
import org.projectforge.business.user.AppDeviceDao
import org.projectforge.business.user.TokenLoginPolicy
import org.projectforge.business.user.UserAccessLogEntries
import org.projectforge.business.user.UserAuthenticationsService
import org.projectforge.business.user.UserTokenType
import org.projectforge.framework.json.JsonUtils
import org.projectforge.framework.persistence.user.api.ThreadLocalUserContext
import org.projectforge.framework.persistence.user.entities.PFUserDO
import org.projectforge.login.LoginService
import org.projectforge.rest.Authentication
import org.projectforge.rest.AuthenticationOld
import org.projectforge.rest.ConnectionSettings
import org.projectforge.rest.app.AppAuthRest
import org.projectforge.rest.converter.DateTimeFormat
import org.projectforge.rest.core.RestCsrfProtection
import org.projectforge.rest.pub.next.RestError
import org.projectforge.rest.pub.next.TwoFactorRequired
import org.projectforge.rest.utils.RequestLog
import org.projectforge.security.CredentialMark
import org.projectforge.security.My2FARequestHandler
import org.projectforge.security.RegisterUser4Thread
import org.projectforge.security.SecurityLogging
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.stereotype.Service
import java.io.IOException
import java.nio.charset.StandardCharsets
import jakarta.servlet.ServletRequest
import jakarta.servlet.ServletResponse
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse

private val log = KotlinLogging.logger {}

/**
 * Does the authentication stuff for restful requests.
 *
 * @author Daniel Ludwig (d.ludwig@micromata.de)
 * @author Kai Reinhard
 */
@Service
open class RestAuthenticationUtils {
  @Autowired
  private lateinit var appDeviceDao: AppDeviceDao

  @Autowired(required = false)
  private var tokenLoginPolicy: TokenLoginPolicy? = null

  @Autowired
  private lateinit var loginService: LoginService

  @Autowired
  private lateinit var userAuthenticationsService: UserAuthenticationsService

  @Autowired
  private lateinit var systemStatus: SystemStatus

  @Autowired
  private lateinit var my2FARequestHandler: My2FARequestHandler

  @Autowired
  private lateinit var restCsrfProtection: RestCsrfProtection

  /**
   * Checks also login protection (time out against brute force attack).
   * @param userTokenType Type of authentication (or null) for separating time penalties of login protection for different types (DAV, REST_CLIENT and normal login).
   */
  fun getUserString(
    authInfo: RestAuthenticationInfo,
    userAttributes: Array<String>,
    userTokenType: UserTokenType?,
    required: Boolean
  ): String? {
    authInfo.userString = getAttribute(authInfo.request, *userAttributes)
    if (authInfo.userString.isNullOrBlank()) {
      if (required) {
        logError(
          authInfo,
          "Authentication failed, no user given by request params ${joinToString(userAttributes)}. Rest call forbidden."
        )
      } else if (log.isDebugEnabled()) {
        logDebug(authInfo, "Can't get user String by request parameters ${joinToString(userAttributes)} (OK).")
      }
      return null
    }
    if (checkLoginProtection(authInfo, userTokenType)) {
      // Access denied (time offset due to failed logins). Logging is done by check method.
      return null
    }
    if (log.isDebugEnabled()) {
      logDebug(authInfo, "Got user by request parameters ${joinToString(userAttributes)}: ${authInfo.userString}.")
    }
    return authInfo.userString
  }

  /**
   * Tries a basic authorization by getting the "Authorization" header containing String "Basic" and base64 encoded "user:secret".
   * @param userTokenType Type of authentication (or null) for separating time penalties of login protection for different types (DAV, REST_CLIENT and normal login).
   * @param required If required, an error message is logged if no authentication is present. Otherwise only wrong credentials will result in error messages.
   */
  fun basicAuthentication(
    authInfo: RestAuthenticationInfo,
    userTokenType: UserTokenType,
    required: Boolean,
    authenticate: (userString: String, secret: String) -> PFUserDO?
  ) {
    if (log.isDebugEnabled()) {
      logDebug(authInfo, "Trying basic authentication...")
    }
    val authHeader = getHeader(authInfo.request, "authorization", "Authorization")
    if (authHeader.isNullOrBlank()) {
      if (required) {
        authInfo.resultCode = HttpStatus.UNAUTHORIZED
        authInfo.response.setHeader("WWW-Authenticate", "Basic realm=\"Basic authentication required\"")
        // Normal first leg of the Basic auth challenge: clients (CardDAV etc.) retry with credentials after the 401.
        logInfo(authInfo, "Basic authentication failed, header 'authorization' not found.")
        log.debug{ "Basic authentication failed, header 'authorization' not found (debug info): ${RequestLog.asJson(authInfo.request)}"}
      } else if (log.isDebugEnabled()) {
        logDebug(authInfo, "Basic authentication failed, no authentication given in header (OK).")
      }
      return
    }
    // Try basic authorization
    val basicAuthenticationData = BasicAuthenticationData(authInfo.request, authHeader)
    val username = basicAuthenticationData.username
    val secret = basicAuthenticationData.secret
    if (username == null || secret == null) {
      // Logging is done by BasicAuthenticationData.
      return
    }
    authInfo.userString = username // required for LoginProtection.incrementFailedLoginTimeOffset
    if (checkLoginProtection(authInfo, userTokenType)) {
      // Access denied (time offset due to failed logins). Logging is done by check method.
      return
    }
    authInfo.user = authenticate(username, secret)
    if (!authInfo.success) {
      logError(authInfo, "Basic authentication failed for user '$username'.")
    } else if (log.isDebugEnabled()) {
      logDebug(authInfo, "Basic authentication was successful for user '$username'.")
    }
  }

  /**
   * Tries an authorization by token.
   * @param required If required, an error message is logged if no authentication is present. Otherwise only wrong credentials will result in error messages.
   * @param userTokenType Type of authentication (or null) for separating time penalties of login protection for different types (DAV, REST_CLIENT and normal login).
   */
  fun tokenAuthentication(
    authInfo: RestAuthenticationInfo,
    userTokenType: UserTokenType,
    required: Boolean
  ) {
    if (log.isDebugEnabled()) {
      logDebug(authInfo, "Trying token based authentication...")
    }
    val authenticationToken = getAttribute(authInfo.request, *REQUEST_PARAMS_TOKEN)
    getUserString(authInfo, REQUEST_PARAMS_USER, userTokenType, required)
    val userId = authInfo.userString?.toLongOrNull()
    val username = if (userId == null) authInfo.userString else null
    tokenAuthentication(
      authInfo, userTokenType, authenticationToken, required,
      userParams = REQUEST_PARAMS_USER_ID,
      tokenParams = REQUEST_PARAMS_TOKEN,
      username = username,
      userId = userId
    )
  }

  /**
   * @param userTokenType Type of authentication (or null) for separating time penalties of login protection for different types (DAV, REST_CLIENT and normal login).
   * @param userParams Request parameter names to search for userId/username, only for logging purposes.
   * @param tokenParams Request parameter names to search for authentication token, only for logging purposes.
   */
  fun tokenAuthentication(
    authInfo: RestAuthenticationInfo,
    userTokenType: UserTokenType,
    authenticationToken: String?,
    required: Boolean,
    userParams: Array<String>,
    tokenParams: Array<String>,
    userId: Long? = null,
    username: String? = null
  ) {
    if (checkLoginProtection(authInfo, userTokenType)) {
      // Access denied (time offset due to failed logins). Logging is done by check method.
      return
    }
    if (authenticationToken.isNullOrBlank() || (userId == null && username.isNullOrBlank())) {
      if (authInfo.resultCode == null) {
        // error not yet handled.
        if (required) {
          logError(
            authInfo,
            "User not found (by request params ${joinToString(userParams)}) and/or authentication tokens (by request params ${
              joinToString(
                tokenParams
              )
            }). Rest call denied."
          )
          authInfo.resultCode = HttpStatus.BAD_REQUEST
        } else if (log.isDebugEnabled()) {
          logDebug(
            authInfo,
            "User not found (by request params ${joinToString(userParams)}) and/or authentication tokens (by request params ${
              joinToString(tokenParams)
            }) (OK)."
          )
        }
      }
      return
    }
    authInfo.user = if (userId != null) {
      userAuthenticationsService.getUserByToken(authInfo.request, userId, userTokenType, authenticationToken)
    } else {
      userAuthenticationsService.getUserByToken(authInfo.request, username!!, userTokenType, authenticationToken)
    }
    if (authInfo.user == null) {
      // Usually a calendar or other client still polling with an outdated token or of a deactivated user.
      logWarn(authInfo, "Bad request, user not found by username '$username' or id $userId and token.")
      authInfo.resultCode = HttpStatus.BAD_REQUEST
    } else {
      authInfo.loggedInByAuthenticationToken = true // Marking the user as logged in by authentication token.
      if (log.isDebugEnabled()) {
        logDebug(authInfo, "User found by username '$username' or id $userId.")
      }
    }
  }

  /**
   * Tries an authorization by the token of the mobile app (header `Authorization: PFApp <token>`, see
   * [org.projectforge.business.user.AppAuthService]). The token alone identifies the app and its user.
   *
   * @return true if the request carries an app token, valid or not: no other authentication is tried then, a wrong
   * app token is a failed login.
   */
  fun appTokenAuthentication(authInfo: RestAuthenticationInfo): Boolean {
    val token = getAppToken(authInfo.request) ?: return false
    if (checkLoginProtection(authInfo, UserTokenType.REST_CLIENT)) {
      return true // Logging is done by check method.
    }
    val device = appDeviceDao.getValidDevice(token)
    val user = device?.user
    if (device == null || user == null || !user.hasSystemAccess() ||
      tokenLoginPolicy?.allows(user, TokenLoginPolicy.APP) == false
    ) {
      // Usually an app whose token was revoked (logout in the web, password change) or has expired.
      logWarn(authInfo, "App token unknown, expired or of a user without system access. Rest call denied.")
      authInfo.resultCode = HttpStatus.UNAUTHORIZED
      return true
    }
    authInfo.user = user
    authInfo.loggedInByAuthenticationToken = true // No session, no cookies: no CSRF protection needed.
    authInfo.appDevice = device
    appDeviceDao.updateLastAccessIfDue(device, authInfo.request)
    if (log.isDebugEnabled()) {
      logDebug(authInfo, "User '${user.username}' authenticated by the token of app device #${device.id}.")
    }
    return true
  }

  /**
   * Re-usable doFilter method. Checks the system status and calls given authenticate method. In case of success, the
   * authenticated user will be put to the [ThreadLocalUserContext], calls the doFilter method and will be removed after request was finished.
   * @param request
   * @param response
   * @param userTokenType Type of authentication (or null) for separating time penalties of login protection for different types (DAV, REST_CLIENT and normal login).
   * @param authenticate The authenticate method tries to authenticate the user.
   * @param doFilter If authenticated, this method is called to proceed the request.
   */
  fun doFilter(
    request: ServletRequest,
    response: ServletResponse,
    userTokenType: UserTokenType?,
    authenticate: (authInfo: RestAuthenticationInfo) -> Unit,
    doFilter: () -> Unit
  ) {
    response as HttpServletResponse
    request as HttpServletRequest
    if (log.isDebugEnabled()) {
      logDebug(request, "Processing request...")
    }
    if (!systemStatus.upAndRunning) {
      log.error(RestLogEvents.SYSTEM_NOT_AVAILABLE) { "System isn't up and running, all rest calls are denied. The system is may-be in start-up phase or in maintenance mode." }
      sendError(
        response,
        HttpServletResponse.SC_SERVICE_UNAVAILABLE,
        "System isn't up and running (start-up phase or maintenance mode).",
      )
      return
    }
    val authInfo = RestAuthenticationInfo(request, response)
    authenticate(authInfo)
    if (!authInfo.success) {
      // Login failed, so increase time penalty for failed login for avoiding brute force attacks:
      if (!authInfo.lockedByTimePenalty) {
        // Increment only for login failures, but not increment again if login was denied due to a login penalty.
        LoginProtection.instance()
          .incrementFailedLoginTimeOffset(authInfo.userString, authInfo.clientIpAddress, userTokenType?.name)
      }
      sendError(
        response,
        authInfo.resultCode?.value() ?: HttpServletResponse.SC_UNAUTHORIZED,
        "Access denied: no valid credentials given.",
      )
      return
    }
    CredentialMark.authenticated(response)
    try {
      registerUser(request, authInfo, userTokenType)
      if (!restCsrfProtection.checkRequest(request, response, authInfo)) {
        return // Cross-site request: the error response was already written.
      }
      if (isLogin2FAOfAppExpired(authInfo)) {
        // A browser would have to log in again with a second factor: so does the app (ApiClient renews its login).
        log.info { "2FA of app device #${authInfo.appDevice?.id} too old for a login (projectforge.2fa.loginExpiryDays): ${request.requestURI}" }
        writeTwoFactorRequired(response, null)
        return
      }
      val expiryMillis = my2FARequestHandler.handleRequest(authInfo.request)
      if (expiryMillis != null) {
        log.info { "2FA is required for this request: ${authInfo.request.requestURI}" }
        if (authInfo.loggedInByAuthenticationToken && authInfo.appDevice == null) {
          // A client authenticated by an authentication token can't do a 2FA at all: it has no session, so
          // registerUser creates a fresh UserContext for every request and UserContext.lastSuccessful2FA is always
          // null (My2FAExpiryPeriod.valid). Such a request is therefore permanently denied and the client only needs
          // to be told so in a way it can evaluate.
          val msg =
            "2FA is required for ${request.requestURI}, but the request was authenticated by an authentication token: " +
                "a rest client can't do a 2FA. Either exclude this url from projectforge.2fa.expiryPeriod.* or use " +
                "an url not protected by a second factor."
          logError(authInfo, msg)
          sendError(response, HttpStatus.FORBIDDEN.value(), "Access denied: 2FA required, not available for rest clients.")
          return
        }
        // projectforge-next opens its own 2FA dialog and repeats the request afterwards (see lib/rs/client.ts). The
        // app does its 2FA in the browser (a new login, AppAuthService) and repeats the request with its new token.
        writeTwoFactorRequired(response, expiryMillis)
      } else {
        doFilter()
      }
    } finally {
      unregister(request, response, authInfo)
    }
  }

  /**
   * The app never logs in again by itself: its second factor (of the browser login) is checked against
   * `projectforge.2fa.loginExpiryDays` like a login of the browser. Its logout is always allowed, so it can delete
   * its token.
   */
  private fun isLogin2FAOfAppExpired(authInfo: RestAuthenticationInfo): Boolean {
    authInfo.appDevice ?: return false
    if (authInfo.request.requestURI == AppAuthRest.LOGOUT_URL) {
      return false
    }
    val userContext = ThreadLocalUserContext.userContext ?: return true
    return loginService.is2FARequiredAfterLogin(userContext)
  }

  private fun writeTwoFactorRequired(response: HttpServletResponse, expiryMillis: Long?) {
    response.status = HttpStatus.FORBIDDEN.value()
    response.setContentType(MediaType.APPLICATION_JSON_VALUE)
    response.writer.write(JsonUtils.toJson(TwoFactorRequired(expiryMillis = expiryMillis), ignoreNullableProps = true))
  }

  @JvmOverloads
  open fun getUserAccessLogEntries(tokenType: UserTokenType, userId: Long? = null): UserAccessLogEntries? {
    return userAuthenticationsService.getUserAccessLogEntries(tokenType, userId)
  }

  /**
   * You must use try { registerUser(...) } finally { unregisterUser() }!!!!
   *
   * @param request
   * @param authInfo
   * @param userTokenType Only needed for checking time penalty of login protection.
   */
  fun registerUser(request: HttpServletRequest, authInfo: RestAuthenticationInfo, userTokenType: UserTokenType?) {
    val user = authInfo.user!!
    var userContext = LoginService.getUserContext(request)
    if (userContext != null) {
      userContext.user = user // Replace by fresh user from authentication.
      userContext.refreshUser()
      ThreadLocalUserContext.userContext = userContext
    } else {
      userContext = ThreadLocalUserContext.setUser(user)!!
    }
    RegisterUser4Thread.registerUser(userContext)
    val clientIpAddress = authInfo.clientIpAddress
    LoginProtection.instance().clearLoginTimeOffset(authInfo.userString, user.id, clientIpAddress, userTokenType?.name)
    userContext.loggedInByAuthenticationToken = authInfo.loggedInByAuthenticationToken
    authInfo.appDevice?.let { device ->
      // The app has no session: its last second factor is the one done in the browser when its token was issued.
      userContext.lastSuccessful2FA = device.last2FA?.time
    }
    val settings = getConnectionSettings(request)
    ConnectionSettings.set(settings)
    log.info { "User: ${user.username} calls RestURL: ${request.requestURI} with ip: $clientIpAddress" }
  }

  fun unregister(
    request: ServletRequest, response: ServletResponse,
    authInfo: RestAuthenticationInfo
  ) {
    RegisterUser4Thread.unregister()
    ConnectionSettings.set(null)
    val resultCode = (response as HttpServletResponse).status
    // Any 2xx is a success: 204 is answered by fire-and-forget calls such as POST /rs/menu/recent, and
    // MULTI_STATUS (207) by CardDavService, because XML is returned.
    if (resultCode !in 200..299) {
      val user = authInfo.user!!
      val clientIpAddress = authInfo.clientIpAddress
      val msg =
        "User: ${user.username} calls RestURL: ${(request as HttpServletRequest).requestURI} with ip: $clientIpAddress: Response status not OK: status=${response.status}."
      if (resultCode >= 500) {
        log.error(RestLogEvents.SERVER_ERROR_RESPONSE) { msg }
      } else {
        // 4xx (validation errors, access denied, CSRF) are already logged with their reason where they occur.
        log.info { msg }
      }
    }
  }

  /**
   * Writes the status and a plain json body instead of using [HttpServletResponse.sendError], see [RestError] for the
   * reason. Same approach as used for [TwoFactorRequired] above and by
   * [org.projectforge.rest.core.RestCsrfProtection.deny].
   *
   * Not restricted to projectforge-next: the React app and the DAV clients only look at the status code as well, so
   * all of them are better off with the real 401 than with a 404 html page.
   */
  private fun sendError(response: HttpServletResponse, status: Int, message: String) {
    response.status = status
    response.setContentType(MediaType.APPLICATION_JSON_VALUE)
    // Otherwise the container falls back to its default (ISO-8859-1) and announces that in the content type.
    response.characterEncoding = StandardCharsets.UTF_8.name()
    response.writer.write(JsonUtils.toJson(RestError(status = status, message = message), ignoreNullableProps = true))
  }

  @Throws(IOException::class)
  private fun checkLoginProtection(authInfo: RestAuthenticationInfo, tokenType: UserTokenType?): Boolean {
    val offset = LoginProtection.instance()
      .getFailedLoginTimeOffsetIfExists(authInfo.userString, authInfo.clientIpAddress, tokenType?.name)
    if (offset > 0) {
      val seconds = (offset / 1000).toString()
      log.warn { "The account for '${authInfo.userString}' is locked for $seconds seconds due to failed login attempts (ip=${authInfo.clientIpAddress})." }
      authInfo.resultCode = HttpStatus.FORBIDDEN
      authInfo.lockedByTimePenalty = true
      return true
    }
    return false
  }

  private fun getConnectionSettings(req: HttpServletRequest): ConnectionSettings {
    val settings = ConnectionSettings()
    val dateTimeFormatString = getAttribute(req, ConnectionSettings.DATE_TIME_FORMAT)
    if (dateTimeFormatString != null) {
      val dateTimeFormat = DateTimeFormat.valueOf(dateTimeFormatString.uppercase())
      settings.dateTimeFormat = dateTimeFormat
    }
    return settings
  }

  private fun logError(authInfo: RestAuthenticationInfo, msg: String) {
    log.error(RestLogEvents.AUTH_FAILED) { "$msg (${RequestLog.asString(authInfo.request)})" }
    SecurityLogging.logSecurityWarn(authInfo.request, this::class.java, "REST AUTHENTICATION FAILED", msg)
  }

  private fun logWarn(authInfo: RestAuthenticationInfo, msg: String) {
    log.warn { "$msg (${RequestLog.asString(authInfo.request)})" }
    SecurityLogging.logSecurityWarn(authInfo.request, this::class.java, "REST AUTHENTICATION FAILED", msg)
  }

  private fun logInfo(authInfo: RestAuthenticationInfo, msg: String) {
    log.info { "$msg (${RequestLog.asString(authInfo.request)})" }
    SecurityLogging.logSecurityWarn(authInfo.request, this::class.java, "REST AUTHENTICATION FAILED", msg)
  }

  private fun logDebug(authInfo: RestAuthenticationInfo, msg: String) {
    logDebug(authInfo.request, msg)
  }

  private fun logDebug(request: HttpServletRequest, msg: String) {
    log.debug { "$msg (request=${RequestLog.asString(request)})" }
  }

  companion object {
    /**
     * Header sent by projectforge-next (lib/rs/client.ts) to identify itself. The Referer is used as fallback, because
     * the static export is served under [Constants.NEXT_APP_PATH].
     */
    const val NEXT_CLIENT_HEADER = "X-PF-Frontend"

    /**
     * Scheme of the app token in the `Authorization` header: `Authorization: PFApp <token>`.
     */
    const val APP_TOKEN_SCHEME = "PFApp"

    /**
     * @return The app token of the `Authorization` header, or null if the header has another scheme or is missing.
     */
    fun getAppToken(request: HttpServletRequest): String? {
      val header = request.getHeader("Authorization") ?: return null
      val prefix = "$APP_TOKEN_SCHEME "
      if (!header.startsWith(prefix, ignoreCase = true)) {
        return null
      }
      return header.substring(prefix.length).trim().ifBlank { null }
    }

    /**
     * Both the header and the Referer are under the client's control, so this is **not** a trust boundary and must
     * never gate access or a security check: it only picks the shape of a response (the lean list rows of
     * [org.projectforge.rest.core.AbstractEntityRest.useListRow], while a pure rest client gets the full DTO).
     *
     * @return true, if the request was sent by projectforge-next.
     */
    fun isNextClient(request: HttpServletRequest): Boolean {
      if (request.getHeader(NEXT_CLIENT_HEADER) == Constants.NEXT) {
        return true
      }
      return request.getHeader("Referer")?.contains("/${Constants.NEXT_APP_PATH}") == true
    }

    /**
     * "Authentication-User-Id" and "authenticationUserId".
     */
    val REQUEST_PARAMS_USER_ID =
      arrayOf(Authentication.AUTHENTICATION_USER_ID, AuthenticationOld.AUTHENTICATION_USER_ID)

    /**
     * "Authentication-Token" and "authenticationToken".
     */
    val REQUEST_PARAMS_TOKEN = arrayOf(Authentication.AUTHENTICATION_TOKEN, AuthenticationOld.AUTHENTICATION_TOKEN)

    /**
     * "Authentication-Username" and "authenticationUsername".
     */
    val REQUEST_PARAMS_USERNAME =
      arrayOf(Authentication.AUTHENTICATION_USERNAME, AuthenticationOld.AUTHENTICATION_USERNAME)

    /**
     * "Authentication-User-Id", "Authentication-Username" and "authenticationUsername".
     */
    val REQUEST_PARAMS_USER = arrayOf(
      Authentication.AUTHENTICATION_USER_ID,
      Authentication.AUTHENTICATION_USERNAME,
      AuthenticationOld.AUTHENTICATION_USERNAME
    )

    fun joinToString(params: Array<String>): String {
      return params.joinToString(" or ", "'", "'") { it }
    }

    /**
     * Tries to get username or id from request parameters or header: Authentication-User-Id, Authentication-Username or
     * oder authenticationUsername.
     */
    fun getUserInfo(req: HttpServletRequest): String? {
      return getAttribute(req, *REQUEST_PARAMS_USER)
    }

    /**
     * @param req
     * @param keys Name of the parameter key. Additional keys may be given as alternative keys if first key isn't found.
     * Might be used for backwards compatibility.
     * @return
     */
    private fun getAttribute(req: HttpServletRequest, vararg keys: String): String? {
      keys.forEach { key ->
        var value = req.getHeader(key)
        if (value == null) {
          value = req.getParameter(key)
        }
        if (value != null) {
          return value
        }
      }
      return null
    }

    /**
     * @param req
     * @param keys Name of the header key. Additional keys may be given as alternative keys if first key isn't found.
     * Might be used for backwards compatibility.
     * @return
     */
    fun getHeader(req: HttpServletRequest, vararg keys: String): String? {
      keys.forEach { key ->
        val value = req.getHeader(key)
        if (value != null) {
          return value
        }
      }
      return null
    }
  }
}
