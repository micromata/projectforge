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

package org.projectforge.externalapps

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.projectforge.web.TrustedProxies

/**
 * The networks the machine API is allowed from and the address of the caller behind the proxies of ours, which
 * [org.projectforge.externalapps.AppMachineProxy] checks before a call is forwarded to the app.
 */
class ClientAddressTest {
    @Test
    fun `the upload is allowed from the configured networks only, nothing configured allows everybody`() {
        val open = AllowedNetworks("")
        assertTrue(open.allows("203.0.113.9"))
        assertTrue(open.allows(null))
        val vpn = AllowedNetworks("10.8.0.0/16, 192.168.1.5")
        assertTrue(vpn.allows("10.8.3.4"))
        assertTrue(vpn.allows("192.168.1.5"))
        assertFalse(vpn.allows("10.9.0.1"))
        assertFalse(vpn.allows("203.0.113.9"))
        assertFalse(vpn.allows(null))
        assertFalse(vpn.allows("not an address"))
    }

    @Test
    fun `the client address is not the first entry of X-Forwarded-For`() {
        val proxies = TrustedProxies("127.0.0.1, 10.0.0.0/24")
        // Not from a proxy of ours: the header is not believed.
        assertEquals("203.0.113.9", clientAddress("203.0.113.9", "10.8.1.2", proxies))
        assertEquals("127.0.0.1", clientAddress("127.0.0.1", null, proxies))
        // A proxy appended the real caller: the faked first entry doesn't count.
        assertEquals("203.0.113.9", clientAddress("127.0.0.1", "10.8.1.2, 203.0.113.9", proxies))
        // Proxies of ours at the end of the list are skipped.
        assertEquals("203.0.113.9", clientAddress("127.0.0.1", "10.8.1.2, 203.0.113.9, 10.0.0.7", proxies))
        assertEquals("10.8.1.2", clientAddress("127.0.0.1", "10.8.1.2", proxies))
        // Not an ip address (no look up of a name): the host the request came from.
        assertEquals("127.0.0.1", clientAddress("127.0.0.1", "evil.example.com", proxies))
        assertEquals("127.0.0.1", clientAddress("127.0.0.1", "10.0.0.7, 10.0.0.8", proxies))
        // IPv4 in IPv6 notation.
        assertEquals("10.8.1.2", clientAddress("::ffff:127.0.0.1", "::ffff:10.8.1.2", proxies))
        assertEquals("10.8.1.2", clientAddress("127.0.0.1", "::ffff:0a08:0102", proxies))
        assertTrue(AllowedNetworks("10.8.0.0/16").allows(clientAddress("::ffff:10.8.1.2", null, proxies)))
        // Only ip literals are believed.
        for (fake in listOf("beef", "1.2", "999.1.1.1", "1:2:3", "::1::2", "12345::1", "1.2.3.4.5")) {
            assertEquals("127.0.0.1", clientAddress("127.0.0.1", fake, proxies), fake)
        }
        assertEquals("2001:db8::1", clientAddress("127.0.0.1", "2001:DB8::1", proxies))
    }
}
