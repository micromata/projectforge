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

package org.projectforge.config

import org.apache.catalina.connector.Connector
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory
import org.springframework.boot.web.server.WebServerFactoryCustomizer
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

@Configuration
open class TomcatConfig {
    @Value("\${projectforge.m-hub.enabled:false}")
    private var mHubEnabled: Boolean = false

    /** The port of the internal interface of the Micromata Hub's connector (module projectforge-m-hub), 0: none. */
    @Value("\${projectforge.m-hub.internal-port:0}")
    private var mHubInternalPort: Int = 0

    /** The address of that port (e.g. 127.0.0.1 with the connector as a sidecar); empty: every address. */
    @Value("\${projectforge.m-hub.internal-address:}")
    private var mHubInternalAddress: String = ""

    @Bean
    open fun tomcatCustomizer(): WebServerFactoryCustomizer<TomcatServletWebServerFactory> {
        return WebServerFactoryCustomizer { factory ->
            factory.addConnectorCustomizers({ connector ->
                // Tomcat 10.1.42+ defaults to 50 parts per multipart request.
                // Raised for the former Wicket forms; kept, so an upload of many files isn't cut off.
                connector.maxPartCount = 10000
            })
            if (mHubEnabled && mHubInternalPort > 0) {
                internalPort = mHubInternalPort
                // A port of its own for the connector of the instance, not routed by the ingress; MHubInternalPortFilter
                // lets only the internal interface answer there.
                factory.addAdditionalConnectors(Connector().also { connector ->
                    connector.port = mHubInternalPort
                    if (mHubInternalAddress.isNotBlank()) connector.setProperty("address", mHubInternalAddress)
                })
            }
        }
    }

    companion object {
        /**
         * The port of the internal interface of the Micromata Hub's connector, once its connector is added; 0: none.
         * For the [org.projectforge.security.LoggingFilter], which isn't a bean.
         */
        @Volatile
        @JvmStatic
        var internalPort: Int = 0
            internal set
    }
}
