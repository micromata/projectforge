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

package org.projectforge.framework.persistence.user.api

import org.projectforge.business.fibu.EmployeeCache
import org.projectforge.business.user.UserGroupCache
import org.projectforge.business.user.apikey.ApiKeyAccess
import org.projectforge.framework.persistence.user.entities.PFUserDO
import org.projectforge.security.SessionUserMismatchHandler
import org.slf4j.LoggerFactory
import java.io.Serializable

/**
 * User context for logged-in users. Contains the user etc.
 *
 * @author Kai Reinhard
 */
class UserContext @JvmOverloads constructor(var user: PFUserDO?, nofresh: Boolean = false) : Serializable {
    init {
        if (user != null && !nofresh) {
            refreshUser()
        }
    }

    val employeeId: Long?
        get() = EmployeeCache.instance.getEmployeeIdByUserId(user?.id)

    /**
     * The user's last password change (epoch ms, 0 for none) when this context was created, i.e. at login. A later
     * change (on another device, by an admin, by a password reset) ends the session, see [isPasswordChangedSinceLogin].
     * Null only for a context deserialized from a session older than this field.
     */
    private var lastPasswordChangeAtLogin: Long? = passwordChangeOf(user)

    /**
     * True, if the password of the user was changed after this context was created: the session must not survive
     * it, otherwise a password change wouldn't lock out anybody who knew (or stole a session with) the old one.
     */
    fun isPasswordChangedSinceLogin(): Boolean {
        val current = passwordChangeOf(user)
        val atLogin = lastPasswordChangeAtLogin ?: run {
            // A session from before this check was introduced: nothing to compare with, so start now.
            lastPasswordChangeAtLogin = current
            return false
        }
        return current > atLogin
    }

    /**
     * Keeps this session alive after its own user changed the password in it (the other sessions end).
     */
    fun acceptOwnPasswordChange() {
        // Now and not the user's new value: the cache may still hold the old one, and now is later than the change.
        lastPasswordChangeAtLogin = System.currentTimeMillis()
    }

    /**
     * If true, a 2FA authentification is required before any further access. This field may be set to true,
     * if a 2FA is required after login.
     */
    var new2FARequired: Boolean = false

    /**
     * Last successful two factor authentification for this user (in session/stay-login) in epoch ms.
     */
    var lastSuccessful2FA: Long? = null

    /**
     * Has the user configured his Authenticator-App? Null means, that this state isn't yet checkted.
     */
    var authenticatorAppConfigured: Boolean? = null

    /**
     * Sets current millis as last successful 2FA and [new2FARequired] to false.
     */
    fun updateLastSuccessful2FA() {
        this.lastSuccessful2FA = System.currentTimeMillis()
        new2FARequired = false
    }

    /**
     * See RestAuthenticationInfo of ProjectForge's rest module.
     */
    var loggedInByAuthenticationToken = false

    /**
     * Set only for a request authenticated by an api key (`/api/v1/...`, see ApiKeyAuthenticationFilter of the rest
     * module): the key and its effective scopes. Null for sessions and all other tokens.
     */
    var apiKey: ApiKeyAccess? = null

    /**
     * Clear all fields (user etc.).
     *
     * @return this for chaining.
     */
    fun logout(): UserContext {
        user = null
        return this
    }

    /**
     * Refreshes the user stored in the user group cache. Ignore fields such as stayLoggedInKey, password and
     * passwordSalt.
     *
     * @return this for chaining.
     */
    fun refreshUser(): UserContext {
        val originalUserId = user!!.id
        val updatedUser = UserGroupCache.getInstance().getUser(originalUserId)
        if (updatedUser == null) {
            log.warn("Couldn't update user from UserCache, should only occur in maintenance mode!")
            return this
        }
        if (updatedUser.id != originalUserId) {
            val originalUser = user!!
            val incidentDetails = SessionUserMismatchHandler.buildIncidentDetails(
                expectedUser = originalUser,
                actualUser = updatedUser,
                expectedLabel = "Expected user (original)",
                actualLabel = "Returned user (from cache)",
            )
            SessionUserMismatchHandler.handleUserMismatch(
                title = "UserContext.refreshUser() returned a different user",
                description = listOf(
                    "UserGroupCache.getUser($originalUserId) returned a user with a different ID!",
                    "This indicates a severe cache corruption or concurrency issue in UserGroupCache.",
                    "The original user will be kept and logged out.",
                ),
                incidentDetails = incidentDetails,
                action = "Keeping original user and forcing logout.",
            )
            user = null
            return this
        }
        user = updatedUser
        return this
    }

    companion object {
        private val log = LoggerFactory.getLogger(UserContext::class.java)
        private const val serialVersionUID = 4934701869144478233L

        private fun passwordChangeOf(user: PFUserDO?): Long = user?.lastPasswordChange?.time ?: 0L

        /**
         * Don't use this method. It's used for creating an UserContext without copying a user.
         *
         * @param user
         * @return The created UserContext.
         */
        @JvmStatic
        fun __internalCreateWithSpecialUser(user: PFUserDO): UserContext {
            // nofresh=true: the special/pseudo user (e.g. system admin) is synthetic and not in UserGroupCache;
            // refreshing it would only log a misleading "Couldn't update user from UserCache" warning on startup/shutdown.
            return UserContext(user, nofresh = true)
        }

        @JvmStatic
        fun createTestInstance(user: PFUserDO): UserContext {
            return UserContext(user, nofresh = true)
        }
    }
}
