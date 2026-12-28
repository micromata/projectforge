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

package org.projectforge.m_hub

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MHubConfigTest {
    @Test
    fun `off needs nothing`() {
        assertTrue(MHubConfig().errors().isEmpty())
    }

    @Test
    fun `the CVE-Pilot's plugin refuses the start, the plugins of ProjectForge don't`() {
        assertEquals(1, MHubService.pluginErrors(listOf("banking", "cveradar", "todo")).size)
        assertEquals(1, MHubService.pluginErrors(listOf("banking", "cvepilot")).size, "the external app of its jar")
        assertTrue(MHubService.pluginErrors(listOf("banking", "datatransfer", "liquidityplanning")).isEmpty())
    }

    @Test
    fun `the mode connector needs the secret of the instance`() {
        val config = MHubConfig().apply { enabled = true }
        assertEquals(listOf("projectforge.m-hub.internal-secret-file: required"), config.errors())
        config.internalSecretFile = "/etc/pf/m-hub.secret"
        assertTrue(config.errors().isEmpty())
        assertEquals("/auth/login", config.effectiveLoginUrl)
        config.internalPort = 70000
        assertEquals(1, config.errors().size)
    }

    @Test
    fun `the mode direct needs every value`() {
        val config = MHubConfig().apply {
            enabled = true
            mode = MHubConfig.Mode.DIRECT
        }
        assertEquals(7, config.errors().size, config.errors().joinToString("\n"))
        config.apply {
            issuer = "https://hub.example"
            jwksUrl = "https://hub.example/.well-known/jwks.json"
            publicUrl = "https://pf.acme.example"
            directoryUrl = "https://hub.example"
            logoutUrl = "https://hub.example/logout"
            launchOrigins = listOf("https://hub.example")
            clientKeyFile = "/etc/pf/key.pem"
        }
        assertTrue(config.errors().isEmpty(), config.errors().joinToString("\n"))
        config.jwksUrl = "http://hub.example/jwks"
        assertEquals(1, config.errors().size)
        config.jwksUrl = "http://127.0.0.1:8080/jwks"
        assertTrue(config.errors().isEmpty())
    }

    @Test
    fun origins() {
        assertTrue(MHubConfig.isOrigin("https://hub.example"))
        assertTrue(MHubConfig.isOrigin("http://localhost:5173"))
        assertFalse(MHubConfig.isOrigin("https://hub.example/"))
        assertFalse(MHubConfig.isOrigin("https://hub.example/path"))
        assertFalse(MHubConfig.isOrigin("https://user@hub.example"))
        assertFalse(MHubConfig.isOrigin("null"))
        assertFalse(MHubConfig.isOrigin("ftp://hub.example"))
    }
}
