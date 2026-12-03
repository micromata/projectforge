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


package org.projectforge.business.user.apikey

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.projectforge.business.test.AbstractTestBase
import org.projectforge.business.user.UserGroupCache
import org.projectforge.framework.persistence.user.entities.PFUserDO
import org.springframework.beans.factory.annotation.Autowired
import java.time.LocalDate

class ApiKeyServiceTest : AbstractTestBase() {
    @Autowired
    private lateinit var apiKeyService: ApiKeyService

    @Autowired
    private lateinit var apiKeyDao: ApiKeyDao

    @Autowired
    private lateinit var userGroupCache: UserGroupCache

    @AfterEach
    fun cleanUp() {
        apiKeyDao.listAll().forEach { apiKeyDao.delete(it.id) }
    }

    @Test
    fun `a valid key authenticates its user with its scopes, only its hash is stored`() {
        val user = getUser(TEST_USER)
        val (entry, key) = create(user)
        assertTrue(key.startsWith("pf_"))
        assertEquals(ApiKeyService.KEY_LENGTH, key.length)
        assertNotEquals(key, entry.keyHash)
        assertEquals(ApiKeyDao.hash(key), entry.keyHash)
        assertTrue(key.startsWith(entry.keyPrefix!!))
        assertTrue(entry.keyPrefix!!.length < 12, "Only a short prefix is shown.")

        val result = apiKeyService.authenticate(key, "127.0.0.1") as ApiKeyService.AuthResult.Success
        assertEquals(user.id, result.user.id)
        assertEquals(setOf(ApiKeyScope.PROFILE_READ), result.access.scopes)
        assertEquals("127.0.0.1", apiKeyDao.findById(entry.id)!!.lastUsedIp)
    }

    @Test
    fun `unknown, malformed and revoked keys are refused`() {
        val user = getUser(TEST_USER)
        val (entry, key) = create(user)
        assertFailure(apiKeyService.authenticate(null, null), knownKey = false)
        assertFailure(apiKeyService.authenticate("pf_short", null), knownKey = false)
        assertFailure(apiKeyService.authenticate(ApiKeyService.generateKey(), null), knownKey = false)
        assertFailure(apiKeyService.authenticate(key.replaceRange(5, 6, if (key[5] == 'a') "b" else "a"), null), knownKey = false)

        assertTrue(apiKeyService.revokeOwn(user, entry.id))
        assertFailure(apiKeyService.authenticate(key, null), knownKey = false)
    }

    @Test
    fun `an expired key is refused, the last day is still valid`() {
        val user = getUser(TEST_USER)
        val (entry, key) = create(user)
        val today = LocalDate.now(user.timeZone.toZoneId())
        setValidUntil(entry, today)
        assertTrue(apiKeyService.authenticate(key, null) is ApiKeyService.AuthResult.Success)
        setValidUntil(entry, today.minusDays(1))
        assertFailure(apiKeyService.authenticate(key, null), knownKey = true)
    }

    @Test
    fun `a key of a deactivated user is refused at once`() {
        val user = initTestDB.addUser("ApiKeyServiceTest-deactivated")
        val (_, key) = create(user)
        assertTrue(apiKeyService.authenticate(key, null) is ApiKeyService.AuthResult.Success)
        val deactivated = PFUserDO().also { it.copyValuesFrom(userGroupCache.getUser(user.id)!!); it.deactivated = true }
        userGroupCache.updateUser(deactivated)
        try {
            assertFailure(apiKeyService.authenticate(key, null), knownKey = true)
        } finally {
            userGroupCache.updateUser(user)
        }
        assertTrue(apiKeyService.authenticate(key, null) is ApiKeyService.AuthResult.Success, "Active again.")
    }

    @Test
    fun `a key of a restricted user is refused`() {
        val user = initTestDB.addUser("ApiKeyServiceTest-restricted")
        val (_, key) = create(user)
        val restricted = PFUserDO().also { it.copyValuesFrom(userGroupCache.getUser(user.id)!!); it.restrictedUser = true }
        userGroupCache.updateUser(restricted)
        try {
            assertFailure(apiKeyService.authenticate(key, null), knownKey = true)
        } finally {
            userGroupCache.updateUser(user)
        }
    }

    @Test
    fun `at most MAX_KEYS_PER_USER keys`() {
        val user = initTestDB.addUser("ApiKeyServiceTest-many")
        repeat(ApiKeyService.MAX_KEYS_PER_USER) { create(user) }
        val data = ApiKeyService.CreateData("one more", LocalDate.now(user.timeZone.toZoneId()).plusDays(1), setOf(ApiKeyScope.PROFILE_READ))
        assertEquals(listOf<String?>(null), apiKeyService.validate(user, data).map { it.field }, "Error of the key as a whole.")
    }

    @Test
    fun `allowed ips restrict the key`() {
        val user = getUser(TEST_USER)
        val (_, key) = create(user, allowedIps = " 192.168.1.5 , 10.0.0.0/8 ")
        assertTrue(apiKeyService.authenticate(key, "192.168.1.5") is ApiKeyService.AuthResult.Success)
        assertTrue(apiKeyService.authenticate(key, "10.20.30.40") is ApiKeyService.AuthResult.Success)
        assertFailure(apiKeyService.authenticate(key, "192.168.1.6"), knownKey = true)
        assertFailure(apiKeyService.authenticate(key, null), knownKey = true)
        assertEquals("192.168.1.5, 10.0.0.0/8", apiKeyService.listByUser(user.id).single().allowedIps)
    }

    @Test
    fun validation() {
        val user = getUser(TEST_USER)
        val today = LocalDate.now(user.timeZone.toZoneId())
        fun fields(data: ApiKeyService.CreateData) = apiKeyService.validate(user, data).mapNotNull { it.field }.toSet()
        val valid = ApiKeyService.CreateData("script", today.plusDays(30), setOf(ApiKeyScope.PROFILE_READ))
        assertTrue(fields(valid).isEmpty())
        assertEquals(setOf("name", "validUntil", "scopes"), fields(ApiKeyService.CreateData(" ", null, emptySet())))
        assertEquals(setOf("validUntil"), fields(valid.copy(validUntil = today.minusDays(1))))
        assertTrue(fields(valid.copy(validUntil = today.plusDays(apiKeyService.maxValidityDays))).isEmpty())
        assertEquals(setOf("validUntil"), fields(valid.copy(validUntil = today.plusDays(apiKeyService.maxValidityDays + 1))))
        assertEquals(setOf("allowedIps"), fields(valid.copy(allowedIps = "1.2.3.4, example.org")))
        assertEquals(setOf("name"), fields(valid.copy(name = "script\n2026-12-03 INFO forged log line")))
        assertEquals(setOf("name"), fields(valid.copy(name = "tab\tname")))
        assertTrue(fields(valid.copy(allowedIps = "1.2.3.4, ::1/128")).isEmpty())
        assertThrows<IllegalArgumentException> { apiKeyService.create(user, valid.copy(name = null)) }
    }

    @Test
    fun `a user revokes only own keys, an admin any`() {
        val user = getUser(TEST_USER)
        val other = getUser(TEST_USER2)
        val (entry, key) = create(user)
        assertFalse(apiKeyService.revokeOwn(other, entry.id), "Not the other user's key.")
        assertTrue(apiKeyService.authenticate(key, null) is ApiKeyService.AuthResult.Success)
        assertEquals(1, apiKeyService.listByUser(user.id).size)
        assertTrue(apiKeyService.listByUser(other.id).isEmpty())
        assertTrue(apiKeyService.revoke(entry.id, getUser(TEST_ADMIN_USER)))
        assertNull(apiKeyDao.findById(entry.id))
    }

    @Test
    fun `expired keys are purged after the grace period only`() {
        val user = getUser(TEST_USER)
        val (recent, _) = create(user)
        val (old, _) = create(user)
        val today = LocalDate.now()
        setValidUntil(recent, today.minusDays(ApiKeyDao.PURGE_AFTER_DAYS))
        setValidUntil(old, today.minusDays(ApiKeyDao.PURGE_AFTER_DAYS + 1))
        assertEquals(1, apiKeyDao.purgeExpired())
        assertEquals(listOf(recent.id), apiKeyService.listByUser(user.id).map { it.id })
    }

    private fun ApiKeyService.CreateData.copy(
        name: String? = this.name,
        validUntil: LocalDate? = this.validUntil,
        allowedIps: String? = this.allowedIps,
    ) = ApiKeyService.CreateData(name, validUntil, scopes, allowedIps)

    private fun create(user: PFUserDO, allowedIps: String? = null): Pair<ApiKeyDO, String> {
        return apiKeyService.create(
            user,
            ApiKeyService.CreateData(
                name = "test key",
                validUntil = LocalDate.now(user.timeZone.toZoneId()).plusDays(10),
                scopes = setOf(ApiKeyScope.PROFILE_READ),
                allowedIps = allowedIps,
            ),
        )
    }

    private fun setValidUntil(entry: ApiKeyDO, validUntil: LocalDate) {
        persistenceService.runInTransaction { context ->
            context.em.find(ApiKeyDO::class.java, entry.id)!!.validUntil = validUntil
        }
    }

    private fun assertFailure(result: ApiKeyService.AuthResult, knownKey: Boolean) {
        assertTrue(result is ApiKeyService.AuthResult.Failure, "Refused expected.")
        assertEquals(knownKey, (result as ApiKeyService.AuthResult.Failure).apiKey != null)
    }
}
