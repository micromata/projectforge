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

package org.projectforge.rest.sipgate

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.test.web.client.ExpectedCount
import org.springframework.test.web.client.MockRestServiceServer
import org.springframework.test.web.client.match.MockRestRequestMatchers.anything
import org.springframework.test.web.client.response.MockRestResponseCreators.withStatus
import org.springframework.web.client.RestClient

/**
 * A failed read of Sipgate must not look like an empty list (the contact sync would delete its records and
 * create every contact again), and an error answer keeps the reason Sipgate gives.
 */
class SipgateClientErrorTest {
  private fun answering(status: HttpStatus, body: String): Pair<RestClient, SipgateClient> {
    val builder = SipgateClient.createBuilder("http://localhost", "secret")
    MockRestServiceServer.bindTo(builder).build()
      .expect(ExpectedCount.manyTimes(), anything())
      .andRespond(withStatus(status).contentType(MediaType.APPLICATION_JSON).body(body))
    val restClient = builder.build()
    val client = SipgateClient()
    client.restClient = restClient
    return Pair(restClient, client)
  }

  private fun read(restClient: RestClient, client: SipgateClient, throwOnError: Boolean) =
    SipgateService.getList(
      restClient, client, path = "/contacts", entityName = "Contact",
      listDataClass = ContactListData::class.java, throwOnError = throwOnError,
    )

  @Test
  fun `failed read throws with the reason of Sipgate if requested`() {
    val (restClient, client) = answering(HttpStatus.BAD_REQUEST, """{"message":"limit too large"}""")
    val ex = assertThrows<SipgateClient.HttpException> { read(restClient, client, true) }
    assertTrue(ex.message!!.contains("limit too large"), ex.message)
  }

  @Test
  fun `failed read answers an empty list by default`() {
    val (restClient, client) = answering(HttpStatus.BAD_REQUEST, "{}")
    assertEquals(0, read(restClient, client, false).size)
  }
}
