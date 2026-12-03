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


package org.projectforge.rest.apikey

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.projectforge.business.test.AbstractTestBase
import org.projectforge.business.user.apikey.ApiKeyDao
import org.projectforge.business.user.apikey.ApiKeyService
import org.projectforge.framework.access.AccessException
import org.projectforge.framework.json.JsonUtils
import org.projectforge.framework.persistence.user.api.ThreadLocalUserContext
import org.projectforge.rest.pub.next.TwoFactorRequired
import org.projectforge.ui.ResponseAction
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpStatus
import java.time.LocalDate

class ApiKeyRestTest : AbstractTestBase() {
    @Autowired
    private lateinit var myApiKeysRest: MyApiKeysRest

    @Autowired
    private lateinit var apiKeyAdminRest: ApiKeyAdminRest

    @Autowired
    private lateinit var apiKeyService: ApiKeyService

    @Autowired
    private lateinit var apiKeyDao: ApiKeyDao

    @AfterEach
    fun cleanUp() {
        apiKeyDao.listAll().forEach { apiKeyDao.delete(it.id) }
    }

    @Test
    fun `creating a key requires a fresh second factor, the key is shown once`() {
        logon(TEST_USER)
        val data = createData()
        val refused = myApiKeysRest.create(data)
        assertEquals(HttpStatus.FORBIDDEN, refused.statusCode)
        assertTrue(refused.body is TwoFactorRequired)
        assertTrue(apiKeyService.listByUser(ThreadLocalUserContext.loggedInUserId).isEmpty())

        ThreadLocalUserContext.userContext!!.updateLastSuccessful2FA()
        val created = myApiKeysRest.create(data)
        assertEquals(HttpStatus.OK, created.statusCode)
        val result = created.body as MyApiKeysRest.CreateResult
        assertTrue(result.key.startsWith(result.apiKey.keyPrefix!!))
        assertEquals(listOf("PROFILE_READ"), result.apiKey.scopes)
        assertEquals(1, result.keys.size)
        val json = JsonUtils.toJson(myApiKeysRest.list()) + JsonUtils.toJson(apiKeyAdminRestAsAdmin())
        assertFalse(json.contains(result.key), "The key itself is never listed.")
        assertFalse(json.contains(ApiKeyDao.hash(result.key)), "Nor its hash.")
        logon(TEST_USER)
        assertTrue(apiKeyService.authenticate(result.key, null) is ApiKeyService.AuthResult.Success)
    }

    @Test
    fun `invalid input is answered with validation errors`() {
        logon(TEST_USER)
        ThreadLocalUserContext.userContext!!.updateLastSuccessful2FA()
        val response = myApiKeysRest.create(
            MyApiKeysRest.CreateData(name = "", validUntil = "2020-13-45", scopes = listOf("PROFILE_READ"))
        )
        assertEquals(HttpStatus.NOT_ACCEPTABLE, response.statusCode)
        val fields = (response.body as ResponseAction).validationErrors!!.map { it.fieldId }.toSet()
        assertEquals(setOf("name", "validUntil"), fields, "The unparsable date once, the other checks as well.")
        assertEquals(1, (response.body as ResponseAction).validationErrors!!.count { it.fieldId == "validUntil" })
        val response2 = myApiKeysRest.create(MyApiKeysRest.CreateData(name = " ", validUntil = null, scopes = listOf("UNKNOWN")))
        assertEquals(
            setOf("name", "validUntil", "scopes"),
            (response2.body as ResponseAction).validationErrors!!.map { it.fieldId }.toSet(),
        )
        // A known and an unknown scope: refused, not created with the known one only.
        val response3 = myApiKeysRest.create(createData().also { it.scopes = listOf("PROFILE_READ", "ORDER_READ") })
        assertEquals(HttpStatus.NOT_ACCEPTABLE, response3.statusCode)
        assertEquals(listOf("scopes"), (response3.body as ResponseAction).validationErrors!!.map { it.fieldId })
        assertTrue(apiKeyService.listByUser(ThreadLocalUserContext.loggedInUserId).isEmpty())
    }

    @Test
    fun `a user revokes only own keys`() {
        val owner = logon(TEST_USER)
        val (entry, key) = apiKeyService.create(owner, apiKeyServiceData())
        logon(TEST_USER2)
        assertTrue(myApiKeysRest.revoke(entry.id!!).isEmpty())
        assertTrue(myApiKeysRest.list().keys.isEmpty(), "The other user's key is not listed.")
        assertTrue(apiKeyService.authenticate(key, null) is ApiKeyService.AuthResult.Success, "Not revoked.")
        logon(TEST_USER)
        assertTrue(myApiKeysRest.revoke(entry.id!!).isEmpty())
        assertTrue(apiKeyService.authenticate(key, null) is ApiKeyService.AuthResult.Failure, "Revoked.")
    }

    @Test
    fun `the admin list is refused for an ordinary user and allowed for an admin`() {
        val owner = getUser(TEST_USER)
        val (entry, key) = apiKeyService.create(owner, apiKeyServiceData())
        logon(TEST_USER)
        suppressErrorLogs {
            assertThrows<AccessException> { apiKeyAdminRest.list() }
            assertThrows<AccessException> { apiKeyAdminRest.revoke(entry.id!!) }
        }
        assertTrue(apiKeyService.authenticate(key, null) is ApiKeyService.AuthResult.Success)
        logon(TEST_ADMIN_USER)
        val list = apiKeyAdminRest.list()
        assertEquals(listOf(owner.id), list.map { it.userId })
        assertTrue(apiKeyAdminRest.revoke(entry.id!!).isEmpty())
        assertTrue(apiKeyService.authenticate(key, null) is ApiKeyService.AuthResult.Failure)
    }

    private fun apiKeyAdminRestAsAdmin(): List<ApiKeyDTO> {
        logon(TEST_ADMIN_USER)
        return apiKeyAdminRest.list()
    }

    private fun createData() = MyApiKeysRest.CreateData(
        name = "script",
        validUntil = LocalDate.now().plusDays(30).toString(),
        scopes = listOf("PROFILE_READ"),
    )

    private fun apiKeyServiceData() = ApiKeyService.CreateData(
        "script", LocalDate.now().plusDays(30), setOf(org.projectforge.business.user.apikey.ApiKeyScope.PROFILE_READ)
    )
}
