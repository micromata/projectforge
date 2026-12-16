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
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.projectforge.common.json.PfJsonMapper
import tools.jackson.databind.JsonNode
import java.io.File

/**
 * The answers of the directory against the golden file `bundle-directory.json`, a copy of the contract of the first
 * app (whose client takes the same answers): a change here is a change of the contract.
 */
class AppDirectoryGoldenTest {
    private val golden: JsonNode = run {
        val file = File(javaClass.getResource("/golden/bundle-directory.json")?.toURI() ?: error("Golden file bundle-directory.json not found."))
        assertTrue(file.isFile, "Golden file not found: $file")
        PfJsonMapper.plain.readTree(file.readText())
    }

    private fun JsonNode.str(field: String): String? = get(field)?.takeUnless { it.isNull }?.asString()

    /** The users, groups and members of the golden file. */
    private class Data(data: JsonNode) : DirectoryData {
        private fun texts(node: JsonNode) = node.get("search").toList().map { it.takeUnless { t -> t.isNull }?.asString() }

        val users = data.get("users").toList().associate {
            val id = it.get("id").asLong()
            id to DirectoryUser(id, it.get("name").asString(), it.get("email")?.asString(), it.get("active").asBoolean(), texts(it))
        }
        val groups = data.get("groups").toList().associate {
            val id = it.get("id").asLong()
            id to DirectoryGroup(id, it.get("name").asString(), texts(it))
        }
        val members: Map<Long, List<Long>> = data.get("members").properties().associate { (group, ids) ->
            group.toLong() to ids.toList().map { it.asLong() }
        }

        override fun user(id: Long) = users[id]
        override fun group(id: Long) = groups[id]
        override fun users() = users.values
        override fun groups() = groups.values
        override fun groupIdsOf(userId: Long) = members.filterValues { userId in it }.keys
        override fun memberIdsOf(groupId: Long) = members[groupId].orEmpty()
    }

    /** The path of a call as the client of the app makes it (`run` of its golden test). */
    private fun path(call: JsonNode): String {
        val user = call.str("user")
        val group = call.str("group")
        return AppDirectory.PREFIX + when (call.str("op")) {
            "user" -> "users/$user"
            "group" -> "groups/$group"
            "visibleGroups" -> "users/$user/visible-groups"
            "visibleGroup" -> "users/$user/visible-groups/$group"
            "visibleUsers" -> "users/$user/visible-users"
            "visibleUser" -> "users/$user/visible-users/${call.str("other")}"
            "members" -> "groups/$group/members"
            else -> error("unknown op $call")
        }
    }

    @Test
    fun `the answers of the golden file`() {
        val directory = AppDirectory(Data(golden.get("data")))
        val cases = golden.get("cases").toList()
        assertEquals(setOf("user", "group", "visibleGroups", "visibleGroup", "visibleUsers", "visibleUser", "members"),
            cases.map { it.get("call").str("op") }.toSet())
        assertTrue(cases.any { it.get("answer").get("status").asInt() == 400 }, "no case of a malformed query")
        for (case in cases) {
            val name = case.str("name")
            val call = case.get("call")
            // The raw query as the client of the app sends it (or one it can't send, pluginOnly).
            val answer = directory.answer(path(call), case.str("query"))
            val want = case.get("answer")
            assertEquals(want.get("status").asInt(), answer.status, name)
            val body = want.get("body")
            if (body == null) {
                assertEquals(null, answer.body, name)
            } else {
                assertEquals(body, PfJsonMapper.plain.readTree(String(answer.body!!)), name)
            }
        }
    }
}
