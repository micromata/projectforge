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

package org.projectforge.config;

import jakarta.servlet.FilterRegistration;
import jakarta.servlet.ServletContext;
import jakarta.servlet.ServletException;
import org.projectforge.Constants;
import org.projectforge.carddav.CardDavInit;
import org.projectforge.framework.configuration.PFSpringConfiguration;
import org.projectforge.model.rest.RestPaths;
import org.projectforge.rest.config.FrontendVersionFilter;
import org.projectforge.rest.config.LocaleFilter;
import org.projectforge.rest.config.NextCacheControlFilter;
import org.projectforge.rest.config.Rest;
import org.projectforge.rest.config.RestUtils;
import org.projectforge.rest.feature.FeatureFilter;
import org.projectforge.rest.feature.FeaturePathIndex;
import org.projectforge.security.LoggingFilter;
import org.projectforge.security.SecurityHeaderFilter;
import org.projectforge.web.OrphanedLinkFilter;
import org.projectforge.web.rest.RestCalendarSubscriptionUserFilter;
import org.projectforge.web.rest.RestUserFilter;
import org.projectforge.rest.api.ApiKeyAuthenticationFilter;
import org.projectforge.rest.api.ApiPaths;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.ServletContextInitializer;
import org.springframework.context.annotation.Configuration;

/**
 * This class is the replacement of the web.xml. It registers the servlet filters in the spring aware configuration style.
 *
 * @author Florian Blumenstein
 */
@Configuration
public class WebXMLInitializer implements ServletContextInitializer {
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(WebXMLInitializer.class);

    @Value("${projectforge.security.csp-header-value:}") // defaults to empty string
    private String cspHeaderValue;

    @Value("${projectforge.gateway.enabled:false}")
    private boolean gatewayMode;

    @Autowired
    private CardDavInit cardDavInit;

    @Autowired
    private PFSpringConfiguration pfSpringConfiguration;

    @Autowired
    private ObjectProvider<FeaturePathIndex> featurePathIndexProvider;

    @Override
    public void onStartup(ServletContext sc) throws ServletException {
        final FilterRegistration securityHeaderFilter = sc.addFilter("SecurityHeaderFilter", SecurityHeaderFilter.class);
        securityHeaderFilter.addMappingForUrlPatterns(null, false, "/*");
        securityHeaderFilter.setInitParameter(SecurityHeaderFilter.PARAM_CSP_HEADER_VALUE, cspHeaderValue);

        if (pfSpringConfiguration.getCorsFilterEnabled()) {
            // The CORS filter sends Access-Control-Allow-Credentials: true and relaxes the Sec-Fetch-Site barrier of
            // RestCsrfProtection, so an unrestricted origin would let any web site drive a logged-in user's
            // ProjectForge. It is a development setting, but it lives in projectforge.properties, so refuse to start
            // rather than trust that nobody copies it into a production configuration.
            final String allowedOrigins = pfSpringConfiguration.getCorsAllowedOrigins();
            if (allowedOrigins == null || allowedOrigins.isBlank() || allowedOrigins.contains("*")) {
                throw new ServletException("projectforge.web.development.enableCORSFilter=true requires explicit"
                        + " origins in projectforge.web.development.enableCORSFilter.allowedOrigins (given: '"
                        + allowedOrigins + "'). A wildcard origin combined with credentials would disable the CSRF"
                        + " protection for any web site.");
            }
            log.warn("************* Enabling CorsPreflightFilter for development. *************");
            FilterRegistration.Dynamic corsPreflightFilter = sc.addFilter("CorsPreflightFilter", CorsPreflightFilter.class);
            corsPreflightFilter.addMappingForUrlPatterns(null, false, "/*");
        }

        cardDavInit.init(sc);

        RestUtils.registerFilter(sc, "loggingFilter", LoggingFilter.class, false, "/*");

        // Switched off features (projectforge.features.*): their REST endpoints and next pages answer 404, in both
        // modes and before the authentication (restUserFilter).
        sc.addFilter("featureFilter", new FeatureFilter(featurePathIndexProvider)).addMappingForUrlPatterns(null, false,
                "/" + RestPaths.REST + "/*", "/" + RestPaths.REST_PUBLIC + "/*", "/next/*");

        if (gatewayMode) {
            // Gateway mode: only CardDAV, ICS export (via GatewayIcsExportController), DataTransfer, and sync API
            sc.addFilter("locale", new LocaleFilter()).addMappingForUrlPatterns(null, false,
                    "/" + RestPaths.REST_PUBLIC + "/*");
            // No calendarSubscriptionFilter in gateway mode — GatewayIcsExportController handles ICS requests
            log.info("Gateway mode active: internal REST filters are disabled.");
        } else {
            // Normal mode: full application
            // Old /wa/... (Wicket) urls of bookmarks and sent mails are redirected into next.
            sc.addFilter("redirectOrphanedLinks", new OrphanedLinkFilter()).addMappingForUrlPatterns(null, false, "/*");

            sc.addFilter("locale", new LocaleFilter()).addMappingForUrlPatterns(null, false,
                    "/" + RestPaths.REST_PUBLIC + "/*"); // Needed for login service.

            // Before the authentication: a write of an outdated frontend (a tab opened before a deploy) is refused
            // before it reaches any endpoint, and every answer names the frontend build this server serves.
            sc.addFilter("frontendVersionFilter", new FrontendVersionFilter()).addMappingForUrlPatterns(null, false,
                    "/" + RestPaths.REST + "/*", "/" + RestPaths.REST_PUBLIC + "/*");

            RestUtils.registerFilter(sc, "restUserFilter", RestUserFilter.class, false,
                    "/" + RestPaths.REST + "/*");
            RestUtils.registerFilter(sc, "calendarSubscriptionFilter", RestCalendarSubscriptionUserFilter.class, false, Rest.CALENDAR_EXPORT_BASE_URI);
            // The api for machine clients: api keys only (no session, no other token), see ApiKeyAuthenticationFilter.
            RestUtils.registerFilter(sc, "apiKeyFilter", ApiKeyAuthenticationFilter.class, false, ApiPaths.V1 + "/*");
        }

        final FilterRegistration expire = sc.addFilter("expire", ResponseHeaderFilter.class);
        expire.setInitParameter("Cache-Control", "public, max-age=7200");
        expire.addMappingForUrlPatterns(null, false, "*.css");
        expire.addMappingForUrlPatterns(null, false, "*.gif");
        expire.addMappingForUrlPatterns(null, false, "*.gspt");
        expire.addMappingForUrlPatterns(null, false, "*.jpg");
        expire.addMappingForUrlPatterns(null, false, "*.js");
        expire.addMappingForUrlPatterns(null, false, "*.png");
        expire.addMappingForUrlPatterns(null, false, "*.swf");
        // After "expire", which it overrides for projectforge-next: hashed assets immutable, its pages no-cache, so
        // a reload after a deploy can't bring up the old frontend from the browser cache.
        sc.addFilter("nextCacheControl", NextCacheControlFilter.class)
                .addMappingForUrlPatterns(null, false, "/" + Constants.NEXT_APP_PATH + "*");
    }
}
