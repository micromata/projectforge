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
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.projectforge.common.json.PfJsonMapper
import tools.jackson.databind.JsonNode

/** The answers of the directory on users and groups of the test. */
class AppDirectoryTest {
    private class Data : DirectoryData {
        val users = mutableMapOf<Long, DirectoryUser>()
        val groups = mutableMapOf<Long, DirectoryGroup>()
        val members = mutableMapOf<Long, MutableSet<Long>>()

        fun user(id: Long, name: String, email: String? = null, active: Boolean = true, username: String = "u$id") {
            users[id] = DirectoryUser(id, name, email, active, listOf(username, name, email))
        }

        fun group(id: Long, name: String, organization: String? = null, vararg memberIds: Long) {
            groups[id] = DirectoryGroup(id, name, listOf(name, organization))
            members[id] = memberIds.toMutableSet()
        }

        override fun user(id: Long) = users[id]
        override fun group(id: Long) = groups[id]
        override fun users() = users.values
        override fun groups() = groups.values
        override fun groupIdsOf(userId: Long) = members.filterValues { userId in it }.keys
        override fun memberIdsOf(groupId: Long) = members[groupId].orEmpty()
    }

    private val data = Data().apply {
        user(1, "Erika Mustermann", "erika@example.org")
        user(2, "Max Muster", "max@example.org")
        user(3, "Gone Away", active = false)
        user(4, "Kai")
        group(10, "Team A", "Security", 1, 2, 3)
        group(11, "Team B", null, 1)
        group(12, "Admins", "IT")
    }

    private val directory = AppDirectory(data)

    private fun call(path: String, query: String? = null): AppDirectory.Answer = directory.answer("/directory/v1/$path", query)

    private fun json(path: String, query: String? = null): JsonNode {
        val answer = call(path, query)
        assertEquals(200, answer.status, "$path?$query")
        return PfJsonMapper.plain.readTree(String(answer.body!!))
    }

    private fun ids(page: JsonNode): List<String> = page.get("items").toList().map { it.get("id").asString() }

    @Test
    fun `a user with its status, names and groups`() {
        val erika = json("users/1")
        assertEquals("1", erika.get("id").asString())
        assertEquals("active", erika.get("status").asString())
        assertEquals("Erika Mustermann", erika.get("name").asString())
        assertEquals("erika@example.org", erika.get("email").asString())
        assertEquals(listOf("10", "11"), erika.get("groups").toList().map { it.get("id").asString() })
        assertEquals("Team A", erika.get("groups")[0].get("name").asString())
        assertNull(erika.get("tenantAdmin"), "the roles come with the token")
        assertEquals("deactivated", json("users/3").get("status").asString())
        assertNull(json("users/4").get("email"))
        data.groups.remove(11)
        assertEquals(listOf("10"), json("users/1").get("groups").toList().map { it.get("id").asString() }, "a deleted group left out")
    }

    @Test
    fun `unknown, deleted and ids of another form are 404`() {
        for (path in listOf("users/99", "users/01", "users/+1", "users/%31", "users/1.0", "users/-1", "users/99999999999999999999",
            "users/", "users/1/", "groups/99", "groups/011", "users/1/visible-groups/99", "users/1/visible-users/99", "users/1/unknown",
            "groups/99/members", "users/1/groups")) {
            assertEquals(404, call(path).status, path)
        }
        assertEquals(404, directory.answer("/other/v1/users/1", null).status)
        assertEquals(404, directory.answer("/directory/v2/users/1", null).status)
    }

    @Test
    fun `every group may be chosen, every active user, by an active user only`() {
        assertEquals(listOf("10", "11", "12"), ids(json("users/2/visible-groups")))
        assertEquals(listOf("1", "2", "4"), ids(json("users/2/visible-users")), "not the deactivated one")
        assertEquals("Team B", json("users/2/visible-groups/11").get("name").asString())
        assertEquals("max@example.org", json("users/1/visible-users/2").get("email").asString())
        assertEquals(404, call("users/1/visible-users/3").status, "deactivated")
        for (path in listOf("users/3/visible-groups", "users/3/visible-users", "users/3/visible-groups/10", "users/3/visible-users/1",
            "users/99/visible-groups", "users/99/visible-users")) {
            assertEquals(404, call(path).status, "a caller not active: $path")
        }
    }

    @Test
    fun `searched as the autosearch, every word in one of the fields, ignoring case`() {
        assertEquals(listOf("10"), ids(json("users/1/visible-groups", "q=secur")))
        assertEquals(listOf("10", "11"), ids(json("users/1/visible-groups", "q=TEAM")))
        assertEquals(listOf("1"), ids(json("users/1/visible-users", "q=erika%20muster")))
        assertEquals(listOf("1", "2"), ids(json("users/1/visible-users", "q=muster")))
        assertEquals(listOf("2"), ids(json("users/1/visible-users", "q=u2")), "by the user name")
        assertEquals(listOf<String>(), ids(json("users/1/visible-users", "q=nobody")))
        assertEquals(listOf("1", "2", "4"), ids(json("users/1/visible-users", "q=%20")), "blank: all")
    }

    @Test
    fun `paged by id, the cursor the last id given`() {
        val first = json("users/1/visible-groups", "limit=2")
        assertEquals(listOf("10", "11"), ids(first))
        assertEquals("11", first.get("nextCursor").asString())
        val last = json("users/1/visible-groups", "limit=2&cursor=11")
        assertEquals(listOf("12"), ids(last))
        assertNull(last.get("nextCursor"))
        assertNull(json("users/1/visible-groups", "limit=3").get("nextCursor"), "exactly the last page")
        (100L..160L).forEach { data.user(it, "User $it") }
        val page = json("users/1/visible-users")
        assertEquals(50, page.get("items").size(), "the default and the most")
        assertEquals(page.get("items")[49].get("id").asString(), page.get("nextCursor").asString())
        assertEquals(listOf("1", "2"), ids(json("groups/10/members")), "the active members")
        assertEquals(listOf("2"), ids(json("groups/10/members", "cursor=1")))
    }

    @Test
    fun `a malformed query is 400`() {
        for (query in listOf("limit=0", "limit=51", "limit=x", "limit=99999999999", "limit=05",
            "q=" + "a".repeat(101), "q=a&q=b", "q=%zz")) {
            assertEquals(400, call("users/1/visible-groups", query).status, query)
        }
        assertEquals(400, call("groups/10/members", "q=a").status, "no search of the members")
        assertEquals(200, call("users/1/visible-groups", "q=" + "a".repeat(100) + "&other=1").status)
        assertEquals(200, call("users/1/visible-groups", "q=" + "%F0%9F%98%80".repeat(100)).status, "100 characters beyond the BMP")
        assertEquals(400, call("users/1/visible-groups", "q=" + "%F0%9F%98%80".repeat(101)).status)
        for (cursor in listOf("x", "0", "01", "-1", "99999999999999999999")) {
            val page = json("users/1/visible-groups", "cursor=$cursor")
            assertEquals(listOf<String>(), ids(page), "a cursor not of this directory: past the end, $cursor")
            assertNull(page.get("nextCursor"))
        }
    }

    @Test
    fun `texts as the contract has them`() {
        data.user(5, "Bad\u0000Name\u0085\u001b", "x\u0007@example.org")
        val bad = json("users/5")
        assertEquals("Bad Name", bad.get("name").asString())
        assertTrue(bad.get("name").asString().none { Character.getType(it) == Character.CONTROL.toInt() })
        assertNull(bad.get("email"), "an email with a control character left out")
        data.user(6, "ä".repeat(200), "a".repeat(321) + "@example.org")
        val long = json("users/6")
        assertEquals(320, long.get("name").asString().toByteArray().size)
        assertEquals("ä".repeat(160), long.get("name").asString(), "cut at whole characters")
        assertNull(long.get("email"), "an email too long left out")
        assertEquals("x".repeat(319), AppDirectory.text("x".repeat(319) + "ä"))
        assertEquals("a😀", AppDirectory.text("a😀"))
    }
}
