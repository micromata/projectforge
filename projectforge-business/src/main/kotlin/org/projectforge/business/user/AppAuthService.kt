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

package org.projectforge.business.user

import io.github.oshai.kotlinlogging.KotlinLogging
import jakarta.servlet.http.Cookie
import jakarta.servlet.http.HttpServletRequest
import org.projectforge.business.user.filter.CookieService
import org.projectforge.framework.i18n.translate
import org.projectforge.framework.persistence.user.entities.PFUserDO
import org.projectforge.framework.time.TimeUnit
import org.projectforge.framework.utils.NumberHelper
import org.projectforge.mail.Mail
import org.projectforge.mail.SendMail
import org.projectforge.security.ConstantTimeCompare
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.web.server.autoconfigure.ServerProperties
import org.springframework.stereotype.Service
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Base64
import java.util.Date
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

private val log = KotlinLogging.logger {}

/**
 * Login of the mobile app, an authorization code flow with PKCE (RFC 7636) and without a client secret:
 *
 * 1. The app opens `/next/appLogin?challenge=…&state=…` in the system browser. The user logs in there as usual
 *    (password, WebAuthn or OTP), does a fresh second factor and confirms the app.
 * 2. The page calls [authorize] (session, CSRF token) and is redirected to [APP_REDIRECT_URL] with a one-time code.
 * 3. The app exchanges the code and its code verifier for a token of its own ([exchange]).
 *
 * The redirect target is fixed: another app may register the same url scheme and catch the code, but without the
 * verifier, which never left the app, the code is worthless.
 *
 * The codes live in memory only: they are valid for [CODE_EXPIRY_MILLIS], a restart just makes the user log in once
 * again.
 *
 * A server behind an SSO proxy (e.g. Authentik as forward auth) is reachable only with the proxy's session cookie,
 * which the browser has, but not the app. The cookies named in `projectforge.app.proxyCookies` of the browser login
 * are kept with the code and handed to the app with its token ([proxyCookiesOf]): the app sends them with each request.
 */
@Service
class AppAuthService {
    @Autowired
    private lateinit var appDeviceDao: AppDeviceDao

    @Autowired
    private lateinit var sendMail: SendMail

    @Autowired
    private lateinit var userDao: UserDao

    @Autowired
    private lateinit var serverProperties: ServerProperties

    /**
     * Names of the cookies of an SSO proxy in front of the server, a trailing `*` matches a prefix (e.g.
     * `authentik_proxy_*`). Empty: nothing is handed over. A bare `*` is ignored: it would hand over every cookie the
     * browser sends to this host, those of other applications of the domain too.
     */
    @Value("\${projectforge.app.proxyCookies:}")
    internal var proxyCookieNames: String = ""

    private class PendingCode(
        val userId: Long,
        val challenge: String,
        val deviceName: String?,
        val platform: String?,
        val renewDeviceId: Long?,
        val last2FA: Long,
        val proxyCookies: Map<String, String>,
        val expiresAt: Long,
        /** For telling the oldest, see [dropOldestCodes]. */
        val issued: Long = System.nanoTime(),
    )

    /**
     * @param proxyCookies The cookies of the SSO proxy of the browser login (name to value), see [proxyCookiesOf].
     */
    class Exchanged(
        val user: PFUserDO,
        val device: AppDeviceDO,
        val token: String,
        val proxyCookies: Map<String, String>,
    )

    private val pendingCodes = ConcurrentHashMap<String, PendingCode>()

    /**
     * @param user The logged-in user (of the session, never a posted one).
     * @param lastSuccessful2FA The last second factor of the session, checked by the caller to be fresh.
     * @param renewDeviceId An app already registered asks for a new second factor: its row is kept (with a new
     * token), if it belongs to [user]; otherwise a new device is registered.
     * @param proxyCookies The cookies of the SSO proxy of the browser session, see [proxyCookiesOf].
     * @return The url the browser is redirected to (the app's callback with the code), or null for an invalid
     * challenge or state.
     */
    fun authorize(
        user: PFUserDO,
        lastSuccessful2FA: Long,
        challenge: String?,
        state: String?,
        deviceName: String?,
        platform: String?,
        renewDeviceId: Long?,
        proxyCookies: Map<String, String> = emptyMap(),
    ): String? {
        val userId = user.id ?: return null
        if (challenge == null || !CHALLENGE_REGEX.matches(challenge) || state == null || !STATE_REGEX.matches(state)) {
            log.warn { "App authorization of user #$userId refused: invalid challenge or state." }
            return null
        }
        purgeExpiredCodes()
        dropOldestCodes(userId)
        val renewId = renewDeviceId?.takeIf { appDeviceDao.getOfUser(userId, it) != null }
        val name = AppDeviceDao.sanitize(deviceName, AppDeviceDO.MAX_DEVICE_NAME_LENGTH)
        val code = NumberHelper.getSecureRandomAlphanumeric(CODE_LENGTH)
        pendingCodes[code] = PendingCode(
            userId = userId,
            challenge = challenge,
            deviceName = name,
            platform = AppDeviceDao.sanitize(platform, AppDeviceDO.MAX_PLATFORM_LENGTH),
            renewDeviceId = renewId,
            last2FA = lastSuccessful2FA,
            proxyCookies = proxyCookies,
            expiresAt = System.currentTimeMillis() + CODE_EXPIRY_MILLIS,
        )
        // The cookies are credentials of the proxy: never their values in the log.
        log.info { "App authorization code issued for user #$userId (device: $name, renew: $renewId, proxy cookies: ${proxyCookies.size})." }
        return "$APP_REDIRECT_URL?code=${encode(code)}&state=${encode(state)}"
    }

    /**
     * Tells whether the browser login comes from the app that is already connected as [deviceId] of [user]: a renewal
     * (e.g. its SSO proxy session or its second factor expired), which the page of the browser then completes without
     * asking the user to connect the app again. The app proves that it holds the current token of the device without
     * sending it through the browser: [deviceProof] is the HMAC-SHA256 of the [challenge] with the SHA-256 of the
     * token (lowercase hex, as stored in [AppDeviceDO.tokenHash]) as key, base64url without padding. Bound to the
     * challenge, a proof copied from the url (browser history, the `rd` parameter of a proxy) is worthless without the
     * code verifier, which never leaves the app.
     *
     * @return true only for a device of [user] whose token hasn't expired and a matching proof.
     */
    fun isValidDeviceProof(user: PFUserDO, deviceId: Long?, challenge: String?, deviceProof: String?): Boolean {
        val userId = user.id ?: return false
        if (deviceId == null || challenge == null || !CHALLENGE_REGEX.matches(challenge) ||
            deviceProof == null || !PROOF_REGEX.matches(deviceProof)
        ) {
            return false
        }
        if (!appDeviceDao.isValid(userId, deviceId)) {
            return false
        }
        val tokenHash = appDeviceDao.getOfUser(userId, deviceId)?.tokenHash ?: return false
        return ConstantTimeCompare.equals(deviceProof(tokenHash, challenge), deviceProof)
    }

    /**
     * Exchanges a code issued by [authorize]. The code is consumed by the first attempt, whether successful or not.
     *
     * @return The app's device and token, or null if the code is unknown, expired or the verifier doesn't match.
     */
    fun exchange(code: String?, codeVerifier: String?, request: HttpServletRequest?): Exchanged? {
        code ?: return null
        val pending = pendingCodes.remove(code)
        // The open codes hold the cookies of the proxy: no longer than needed.
        purgeExpiredCodes()
        pending ?: return null
        if (pending.expiresAt < System.currentTimeMillis()) {
            log.info { "App authorization code of user #${pending.userId} expired." }
            return null
        }
        if (codeVerifier == null || !VERIFIER_REGEX.matches(codeVerifier) ||
            !ConstantTimeCompare.equals(pending.challenge, s256(codeVerifier))
        ) {
            log.warn { "App authorization code of user #${pending.userId} refused: code verifier doesn't match." }
            return null
        }
        val user = userDao.find(pending.userId, checkAccess = false)
        if (user == null || !user.hasSystemAccess()) {
            log.warn { "App authorization refused: user #${pending.userId} not found or without system access." }
            return null
        }
        val last2FA = Date(pending.last2FA)
        pending.renewDeviceId?.let { deviceId ->
            appDeviceDao.renewDevice(pending.userId, deviceId, last2FA, request)?.let { token ->
                appDeviceDao.getOfUser(pending.userId, deviceId)?.let { device ->
                    return Exchanged(user, device, token, pending.proxyCookies)
                }
            }
        }
        val (device, token) = appDeviceDao.createDevice(user, pending.deviceName, pending.platform, last2FA, request)
        sendConnectedMail(user, device)
        return Exchanged(user, device, token, pending.proxyCookies)
    }

    /**
     * The cookies of the SSO proxy among [cookies] (of the browser login), as configured in
     * `projectforge.app.proxyCookies`. Never the cookies of ProjectForge itself (session, stay-logged-in): the app
     * has its own token.
     *
     * @return Name to value, empty if nothing is configured.
     */
    fun proxyCookiesOf(cookies: Array<Cookie>?): Map<String, String> {
        val patterns = proxyCookieNames.split(',').map { it.trim() }.filter { pattern ->
            (pattern.isNotEmpty() && pattern.trimEnd('*').isNotEmpty()).also { valid ->
                if (!valid && pattern.isNotEmpty()) {
                    log.warn { "projectforge.app.proxyCookies: '$pattern' ignored, it would match every cookie." }
                }
            }
        }
        if (patterns.isEmpty() || cookies == null) {
            return emptyMap()
        }
        // The session cookie of ProjectForge may be renamed (server.servlet.session.cookie.name).
        val ownCookies = OWN_COOKIES + (serverProperties.servlet.session.cookie.name ?: DEFAULT_SESSION_COOKIE)
        val matching = cookies.filter { cookie ->
            cookie.name !in ownCookies && patterns.any { pattern ->
                if (pattern.endsWith('*')) cookie.name.startsWith(pattern.trimEnd('*')) else cookie.name == pattern
            }
        }
        // A name sent twice may come from another (sub)domain (cookie tossing): which one is the proxy's can't be told.
        val ambiguous = matching.groupingBy { it.name }.eachCount().filterValues { it > 1 }.keys
        if (ambiguous.isNotEmpty()) {
            log.warn { "Proxy cookies not handed over to the app, sent more than once by the browser: ${ambiguous.joinToString()}" }
        }
        return matching.filter { it.name !in ambiguous && !it.value.isNullOrEmpty() }.associate { it.name to it.value }
    }

    /**
     * Tells the user that an app was connected (not on a renewal): if it wasn't them, they can log it out. A failing
     * mail never fails the login.
     */
    private fun sendConnectedMail(user: PFUserDO, device: AppDeviceDO) {
        if (user.email.isNullOrBlank()) {
            log.info { "No mail about the new app device #${device.id} of user #${user.id}: the user has no e-mail address." }
            return
        }
        try {
            val mail = Mail()
            val locale = UserLocale.determineUserLocale(user)
            mail.subject = translate(locale, "mobileApp.mail.connected.subject")
            mail.setTo(user)
            mail.contentType = Mail.CONTENTTYPE_HTML
            val data = mutableMapOf<String, Any?>(
                "deviceName" to device.deviceName,
                "platform" to device.platform,
                "created" to device.created,
                "ip" to device.lastAccessIp,
                "link" to sendMail.buildUrl("next/myAccount"),
            )
            mail.content = sendMail.renderGroovyTemplate(
                mail, "mail/appDeviceConnectedMail.html", data, mail.subject, user,
            )
            sendMail.send(mail)
        } catch (ex: Exception) {
            log.warn(ex) { "Can't send the mail about the new app device #${device.id} of user #${user.id}: ${ex.message}" }
        }
    }

    private fun purgeExpiredCodes() {
        val now = System.currentTimeMillis()
        pendingCodes.entries.removeIf { it.value.expiresAt < now }
    }

    /**
     * At most [MAX_PENDING_CODES_PER_USER] open codes per user, including the one to be issued: the oldest go.
     */
    private fun dropOldestCodes(userId: Long) {
        pendingCodes.entries.filter { it.value.userId == userId }
            .sortedBy { it.value.issued }
            .dropLast(MAX_PENDING_CODES_PER_USER - 1)
            .forEach { pendingCodes.remove(it.key) }
    }

    internal fun clearAll4UnitTests() {
        pendingCodes.clear()
    }

    companion object {
        /**
         * The callback of the app (its url scheme, see projectforge-app).
         */
        const val APP_REDIRECT_URL = "projectforge://auth"

        /**
         * Maximum age of the second factor for issuing a token.
         */
        const val MAX_2FA_AGE_MINUTES = 10L

        /**
         * The age the second factor for issuing a token may have at most: [requestedMillis] (a page of the app asked for a
         * fresher one), never more than [MAX_2FA_AGE_MINUTES].
         */
        fun max2FAAgeMillis(requestedMillis: Long?): Long {
            val maxMillis = MAX_2FA_AGE_MINUTES * TimeUnit.MINUTE.millis
            return requestedMillis?.takeIf { it > 0 }?.coerceAtMost(maxMillis) ?: maxMillis
        }

        /** Whether the second factor done at [lastSuccessful2FA] (millis) is younger than [maxAgeMillis]. */
        fun is2FAFresh(lastSuccessful2FA: Long?, maxAgeMillis: Long, now: Long = System.currentTimeMillis()): Boolean =
            lastSuccessful2FA != null && now - maxAgeMillis < lastSuccessful2FA

        private const val CODE_LENGTH = 32

        private const val DEFAULT_SESSION_COOKIE = "JSESSIONID"

        private val OWN_COOKIES = setOf(
            DEFAULT_SESSION_COOKIE,
            CookieService.COOKIE_NAME_FOR_STAY_LOGGED_IN,
            CookieService.COOKIE_NAME_FOR_LAST_2FA,
            // The ticket of the handover of a launch of the Micromata Hub (contract 14.8): never passed on to the app.
            "__Host-pf_handover",
        )

        /** Open codes of a user at a time (e.g. several attempts in the browser). */
        internal const val MAX_PENDING_CODES_PER_USER = 5

        private val CODE_EXPIRY_MILLIS = 2 * TimeUnit.MINUTE.millis

        /** Base64url of a SHA-256 without padding. */
        private val CHALLENGE_REGEX = Regex("^[A-Za-z0-9_-]{43}$")

        /** RFC 7636, section 4.1. */
        private val VERIFIER_REGEX = Regex("^[A-Za-z0-9._~-]{43,128}$")

        private val STATE_REGEX = Regex("^[A-Za-z0-9_-]{16,128}$")

        /** Base64url of an HMAC-SHA256 without padding. */
        private val PROOF_REGEX = Regex("^[A-Za-z0-9_-]{43}$")

        /**
         * The proof of the app, see [isValidDeviceProof].
         * @param tokenHash The SHA-256 of the token, lowercase hex ([AppDeviceDO.tokenHash]).
         */
        internal fun deviceProof(tokenHash: String, challenge: String): String {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(tokenHash.toByteArray(StandardCharsets.US_ASCII), "HmacSHA256"))
            val digest = mac.doFinal(challenge.toByteArray(StandardCharsets.US_ASCII))
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
        }

        internal fun s256(codeVerifier: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(codeVerifier.toByteArray(StandardCharsets.US_ASCII))
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
        }

        private fun encode(value: String): String = URLEncoder.encode(value, StandardCharsets.UTF_8)
    }
}
