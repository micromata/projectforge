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

package org.projectforge.security

import org.projectforge.Constants
import org.projectforge.framework.utils.NumberHelper
import org.springframework.beans.factory.ObjectProvider
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.security.config.Customizer
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.core.userdetails.User
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository
import org.springframework.security.core.userdetails.UserDetailsService
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.security.provisioning.InMemoryUserDetailsManager
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.firewall.HttpFirewall
import org.springframework.security.web.firewall.StrictHttpFirewall


@Configuration
@ConditionalOnProperty(name = ["projectforge.gateway.enabled"], havingValue = "false", matchIfMissing = true)
open class SpringSecurityConfig {

    @Autowired(required = false)
    private var oAuth2UserService: OAuth2UserService? = null

    @Autowired(required = false)
    private var oAuth2LoginSuccessHandler: OAuth2LoginSuccessHandler? = null

    @Autowired
    private lateinit var clientRegistrationRepository: ObjectProvider<ClientRegistrationRepository>

    @Bean
    @Throws(Exception::class)
    open fun securityFilterChain(http: HttpSecurity, firewall: HttpFirewall): SecurityFilterChain {
        http
            .authorizeHttpRequests(Customizer { authorize ->
                authorize
                    .anyRequest().permitAll()
            } // Allow all requests without Authentication
            )
            .csrf({ csrf -> csrf.disable() }) // CSRF ist done by PF.
            // SAMEORIGIN as SecurityHeaderFilter and the CSP's frame-ancestors 'self': Spring's default DENY would
            // overwrite the filter's header.
            // HSTS (only sent for secure requests) without includeSubDomains: other hosts of the domain may still
            // need http, see dev-docs/misc/nginx_sites-available_projectforge.
            .headers { headers ->
                headers.frameOptions { it.sameOrigin() }
                headers.httpStrictTransportSecurity { it.includeSubDomains(false) }
            }
            // No logout filter of Spring: ProjectForge logs out by POST /rs/logout (LogoutRest -> LoginService.logout),
            // which invalidates the session and with it Spring's security context. Spring's filter would log out on
            // GET /logout too (CSRF is disabled here), so any foreign link or <img> could log the user out.
            .logout { it.disable() }

        oAuth2UserService?.let { userService ->
            http.oauth2Login { oauth2 ->
                oauth2.userInfoEndpoint { userInfo ->
                    userInfo.oidcUserService(userService)
                }
                oAuth2LoginSuccessHandler?.let { successHandler ->
                    oauth2.successHandler(successHandler)
                }
                // ?silent: prompt=none, the silent check of the SSO session by the login page (SsoLoginConfig.autoLogin).
                clientRegistrationRepository.ifAvailable?.let { repository ->
                    oauth2.authorizationEndpoint { endpoint ->
                        endpoint.authorizationRequestResolver(SilentSsoAuthorizationRequestResolver(repository))
                    }
                }
                // The login page of ProjectForge instead of Spring's generated one (/login), also after a failure.
                oauth2.loginPage(Constants.NEXT_LOGIN_URL)
                oauth2.failureHandler(SsoAuthenticationFailureHandler())
            }
        }

        // Configure the firewall to allow WebDAV methods:
        http.setSharedObject(HttpFirewall::class.java, firewall)
        return http.build()
    }

    @Bean
    open fun allowWebDavMethodsFirewall(): HttpFirewall {
        val firewall = StrictHttpFirewall()
        // HTTP-Methoden für WebDAV explizit erlauben
        firewall.setAllowedHttpMethods(
            listOf(
                "GET", "POST", "PUT", "DELETE", "OPTIONS", "HEAD",
                "PROPFIND", "REPORT", //"PROPPATCH", "MKCOL", "COPY", "MOVE",
                //"LOCK", "UNLOCK", "REPORT"
            )
        )
        return firewall
    }

    @Bean
    @Override
    open fun userDetailsService(): UserDetailsService {
        /**
         * The password is generated randomly and is not stored in the database.
         * Users aren't supported, random password is better than default password, just in case.
         */
        val manager = InMemoryUserDetailsManager();
        manager.createUser(
            User.withUsername("user")
                .password(passwordEncoder().encode(NumberHelper.getSecureRandomAlphanumeric(20)))
                .roles("USER")
                .build()
        );
        return manager;
    }

    @Bean
    open fun passwordEncoder(): PasswordEncoder {
        return BCryptPasswordEncoder();
    }
}
