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

import io.github.oshai.kotlinlogging.KotlinLogging
import jakarta.annotation.PostConstruct
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Service

private val log = KotlinLogging.logger {}

/**
 * The login via SSO (OIDC) on the login page of ProjectForge (`projectforge.login.sso.*`).
 *
 * The OAuth2 client itself is configured by `spring.security.oauth2.client.registration.authentik.*` (SpringSecurityConfig,
 * OAuth2UserService). Without its client id there is no SSO login, and the properties here have no effect: the login page
 * shows the password form only.
 */
@Service
open class SsoLoginConfig {
    @Value("\${spring.security.oauth2.client.registration.authentik.client-id:}")
    internal var clientId: String = ""

    /** The login page checks silently (OIDC prompt=none), whether the SSO server has a valid session. */
    @Value("\${projectforge.login.sso.autoLogin:false}")
    internal var autoLoginProperty: Boolean = false

    /** false: the login with username and password is refused (only SSO), except for [passwordLoginUsers]. */
    @Value("\${projectforge.login.sso.passwordLogin:true}")
    internal var passwordLoginProperty: Boolean = true

    @Value("\${projectforge.login.sso.passwordLoginUsers:}")
    internal var passwordLoginUsersProperty: String = ""

    /**
     * The Hub mode (module projectforge-m-hub, `projectforge.m-hub.*`): users log in at the Micromata Hub only, which
     * launches them into ProjectForge. The login page leads to the Hub; no password login at all, not even for
     * [passwordLoginUsers] (only the Hub's users, contract 14.8): ProjectForge refuses to start with them.
     */
    @Value("\${projectforge.m-hub.enabled:false}")
    internal var hubMode: Boolean = false

    /** The url of the Hub, where its users log in (its issuer); the login page leads there in the mode direct. */
    @Value("\${projectforge.m-hub.issuer:}")
    internal var hubUrl: String = ""

    /** `connector` (default) or `direct`, see MHubConfig of projectforge-m-hub. */
    @Value("\${projectforge.m-hub.mode:connector}")
    internal var hubModeName: String = "connector"

    /** Where the login page leads to in the Hub mode; empty: the connector's /auth/login, or the Hub (mode direct). */
    @Value("\${projectforge.m-hub.login-url:}")
    internal var hubLoginUrl: String = ""

    /** True, if the OAuth2 client is configured. */
    open val ssoEnabled: Boolean
        get() = clientId.isNotBlank() || hubMode

    /** The url starting the SSO login, or null without OAuth2 client. */
    open val ssoLoginUrl: String?
        get() = when {
            hubMode -> hubLoginUrl.ifBlank {
                if (hubModeName.equals("direct", ignoreCase = true)) hubUrl.removeSuffix("/") + "/" else "/auth/login"
            }
            ssoEnabled -> SSO_LOGIN_URL
            else -> null
        }

    open val autoLogin: Boolean
        get() = ssoEnabled && !hubMode && autoLoginProperty

    /** Whether the login form (username and password) is offered at all. */
    open val passwordLogin: Boolean
        get() = !ssoEnabled || (!hubMode && passwordLoginProperty)

    /**
     * Whether the given user may log in with username and password. Always, unless SSO is configured and the password
     * login is switched off; then only the users of `projectforge.login.sso.passwordLoginUsers` (emergency access).
     * Never in the Hub mode.
     */
    open fun isPasswordLoginAllowed(username: String?): Boolean {
        if (hubMode) {
            return false
        }
        if (passwordLogin) {
            return true
        }
        username ?: return false
        return passwordLoginUsersProperty.split(',').map { it.trim() }.any { it.isNotEmpty() && it == username }
    }

    @PostConstruct
    private fun postConstruct() {
        checkHubMode()
        if (!ssoEnabled) {
            if (autoLoginProperty || !passwordLoginProperty) {
                log.warn { "projectforge.login.sso.* ignored: no OAuth2 client configured (spring.security.oauth2.client.registration.authentik.client-id)." }
            }
            return
        }
        log.info { "SSO login enabled (autoLogin=$autoLoginProperty, passwordLogin=$passwordLoginProperty)." }
        if (!passwordLoginProperty && passwordLoginUsersProperty.isBlank()) {
            log.warn { "Password login switched off without projectforge.login.sso.passwordLoginUsers: no emergency access, if the SSO server is down." }
        }
    }

    /** The gateway (an instance in front of another): it logs its users in by its own OIDC client. */
    @Value("\${projectforge.gateway.enabled:false}")
    internal var gatewayEnabled: Boolean = false

    /**
     * The Hub mode has no login outside the Hub (contract 14.8): an emergency access by password, an OAuth2 client of
     * its own (an IdP's `sub` would be matched against the Hub's ids in `idpExternalId`) and the gateway refuse the
     * start.
     */
    internal fun checkHubMode() {
        if (!hubMode) {
            return
        }
        check(passwordLoginUsersProperty.isBlank()) {
            "projectforge.login.sso.passwordLoginUsers must be empty with projectforge.m-hub.enabled: only the users of the Hub log in."
        }
        check(clientId.isBlank()) {
            "No OAuth2 client (spring.security.oauth2.client.registration.authentik.client-id) with projectforge.m-hub.enabled: only the users of the Hub log in."
        }
        check(!gatewayEnabled) { "projectforge.gateway.enabled and projectforge.m-hub.enabled exclude each other." }
    }

    companion object {
        /** Spring's authorization endpoint of the OAuth2 client registration `authentik`. */
        const val SSO_LOGIN_URL = "/oauth2/authorization/authentik"

        /** Query parameter of [SSO_LOGIN_URL]: check the SSO session silently (OIDC prompt=none). */
        const val SILENT_PARAM = "silent"

        /**
         * Query parameter of [SSO_LOGIN_URL]: the SSO server asks for the login again, even with a valid session (OIDC
         * prompt=login), so another user may log in (e. g. "other user" in the login of the app).
         */
        const val LOGIN_PARAM = "login"
    }
}
