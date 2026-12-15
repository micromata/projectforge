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

import org.projectforge.common.json.PfJsonMapper
import java.net.URLDecoder

/** A user of ProjectForge as the directory names it; [search] the texts a search text is matched against. */
class DirectoryUser(val id: Long, val name: String?, val email: String?, val active: Boolean, val search: List<String?>)

/** A group of ProjectForge as the directory names it; [search] the texts a search text is matched against. */
class DirectoryGroup(val id: Long, val name: String?, val search: List<String?>)

/** The users and groups of ProjectForge, deleted ones left out (the cache of ProjectForge, [AppDirectoryData]). */
interface DirectoryData {
    fun user(id: Long): DirectoryUser?

    fun group(id: Long): DirectoryGroup?

    fun users(): Collection<DirectoryUser>

    fun groups(): Collection<DirectoryGroup>

    /** The ids of the groups of the user [userId]. */
    fun groupIdsOf(userId: Long): Collection<Long>

    /** The ids of the members of the group [groupId]. */
    fun memberIdsOf(groupId: Long): Collection<Long>
}

/**
 * The directory (dev-docs/external-apps.md, `/directory/v1/`): the answers to the calls of an app on the users and
 * groups of ProjectForge, the token checked before ([AppDirectoryServer]):
 * - The ids are those of ProjectForge in canonical decimal text; another form is unknown (404).
 * - A deleted user or group is unknown (404); a deactivated user is `deactivated`.
 * - The groups and users a user may choose are those of the dialogs of ProjectForge (its autosearch): every group,
 *   every active user; a user not active may choose none (404).
 * - The members of a group: its active members.
 * - Pages sorted by id, the cursor the id of the last entry given.
 * - Texts as the contract has them: control characters replaced, at most [MAX_TEXT_BYTES] bytes; an email too long
 *   is left out.
 */
class AppDirectory(private val data: DirectoryData) {
    /** An answer: its status and, for 200, its body. */
    class Answer(val status: Int, val body: ByteArray? = null)

    /**
     * The answer to the call of the raw path [rawPath] with the raw query [rawQuery] (both as sent, percent-encoded).
     */
    fun answer(rawPath: String, rawQuery: String?): Answer {
        val segments = rawPath.removePrefix(PREFIX).takeIf { rawPath.startsWith(PREFIX) }?.split('/') ?: return NOT_FOUND
        val query = query(rawQuery) ?: return BAD_REQUEST
        val ids = segments.map { id(it) }
        return when {
            segments.size == 2 && segments[0] == "users" -> ids[1]?.let { user(it) }
            segments.size == 2 && segments[0] == "groups" -> ids[1]?.let { data.group(it) }?.let { ok(group(it)) }
            segments.size == 3 && segments[0] == "groups" && segments[2] == "members" -> ids[1]?.let { members(it, query) }
            segments.size == 3 && segments[0] == "users" && segments[2] == "visible-groups" ->
                ids[1]?.let { caller -> chooser(caller) { visibleGroups(query) } }
            segments.size == 3 && segments[0] == "users" && segments[2] == "visible-users" ->
                ids[1]?.let { caller -> chooser(caller) { visibleUsers(query) } }
            segments.size == 4 && segments[0] == "users" && segments[2] == "visible-groups" ->
                ids[1]?.let { caller -> chooser(caller) { ids[3]?.let { data.group(it) }?.let { ok(group(it)) } } }
            segments.size == 4 && segments[0] == "users" && segments[2] == "visible-users" ->
                ids[1]?.let { caller -> chooser(caller) { ids[3]?.let { data.user(it) }?.takeIf { it.active }?.let { ok(userRef(it)) } } }
            else -> null
        } ?: NOT_FOUND
    }

    private fun user(id: Long): Answer? {
        val user = data.user(id) ?: return null
        val groups = data.groupIdsOf(id).distinct().sorted().mapNotNull { data.group(it) }.map { group(it) }
        return ok(
            entry(user.id, user.name, user.email) + mapOf(
                "status" to if (user.active) STATUS_ACTIVE else STATUS_DEACTIVATED,
                "groups" to groups,
            ),
        )
    }

    /** What [choose] gives, for an active [caller] only. */
    private fun chooser(caller: Long, choose: () -> Answer?): Answer? = if (data.user(caller)?.active == true) choose() else null

    private fun visibleGroups(query: Query): Answer = page(data.groups().filter { matches(it.search, query.q) }, query, { it.id }) { group(it) }

    private fun visibleUsers(query: Query): Answer =
        page(data.users().filter { it.active && matches(it.search, query.q) }, query, { it.id }) { userRef(it) }

    private fun members(groupId: Long, query: Query): Answer? {
        data.group(groupId) ?: return null
        if (query.q != null) return BAD_REQUEST
        return page(data.memberIdsOf(groupId).distinct().mapNotNull { data.user(it) }.filter { it.active }, query, { it.id }) { userRef(it) }
    }

    private fun <T> page(all: Collection<T>, query: Query, id: (T) -> Long, render: (T) -> Map<String, Any>): Answer {
        val after = all.filter { id(it) > query.after }.sortedBy(id)
        val items = after.take(query.limit)
        val result = mutableMapOf<String, Any>("items" to items.map(render))
        if (after.size > items.size) {
            result["nextCursor"] = id(items.last()).toString()
        }
        return ok(result)
    }

    private fun group(group: DirectoryGroup): Map<String, Any> = mapOf("id" to group.id.toString(), "name" to text(group.name))

    private fun userRef(user: DirectoryUser): Map<String, Any> = entry(user.id, user.name, user.email)

    private fun entry(id: Long, name: String?, email: String?): Map<String, Any> {
        val result = linkedMapOf<String, Any>("id" to id.toString(), "name" to text(name))
        email?.trim()?.takeIf { it.isNotEmpty() && text(it) == it }?.let { result["email"] = it }
        return result
    }

    private class Query(val q: String?, val limit: Int, val after: Long)

    companion object {
        const val PREFIX = "/directory/v1/"

        const val STATUS_ACTIVE = "active"

        const val STATUS_DEACTIVATED = "deactivated"

        /** The most entries of a page and the default. */
        const val MAX_LIMIT = 50

        /** The longest search text (characters). */
        const val MAX_QUERY = 100

        /** The longest text of the contract (UTF-8 bytes). */
        const val MAX_TEXT_BYTES = 320

        /** The ids of ProjectForge in canonical decimal text: no sign, no leading zero, a positive Long. */
        private val ID = Regex("""[1-9][0-9]{0,18}""")

        private val CONTROL = Regex("""\p{Cc}""") // C0, DEL and C1, as Go's unicode.IsControl

        private val NOT_FOUND = Answer(404)

        private val BAD_REQUEST = Answer(400)

        private fun ok(body: Map<String, Any>) = Answer(200, PfJsonMapper.plain.writeValueAsBytes(body))

        /** The id of a raw path segment, null if it isn't one of canonical form (no escapes in a decimal). */
        private fun id(segment: String): Long? = segment.takeIf { ID.matches(it) }?.toLongOrNull()

        /**
         * The query: `q` (at most [MAX_QUERY] characters), `limit` (1 to [MAX_LIMIT], default [MAX_LIMIT]) and `cursor`
         * (an id, another one past the end); null if malformed (a parameter twice; unknown parameters ignored).
         */
        private fun query(raw: String?): Query? {
            val params = mutableMapOf<String, String>()
            for (pair in raw.orEmpty().split('&').filter { it.isNotEmpty() }) {
                val name = decode(pair.substringBefore('=')) ?: return null
                val value = decode(pair.substringAfter('=', "")) ?: return null
                if (params.put(name, value) != null) return null
            }
            val q = params["q"]?.trim()?.takeIf { it.isNotEmpty() }
            if (q != null && q.codePointCount(0, q.length) > MAX_QUERY) return null // Characters as the app counts them.
            val limit = params["limit"]?.let { (if (ID.matches(it)) it.toIntOrNull() else null) ?: return null } ?: MAX_LIMIT
            if (limit !in 1..MAX_LIMIT) return null
            // A cursor not of this directory (the app passes on what its caller gives): past the end, an empty page,
            // not an error (a 400 would count as a failure of the directory for the app).
            val after = params["cursor"]?.let { id(it) ?: Long.MAX_VALUE } ?: 0L
            return Query(q, limit, after)
        }

        private fun decode(s: String): String? = runCatching { URLDecoder.decode(s, Charsets.UTF_8) }.getOrNull()

        /** Every word of [q] in one of [fields], ignoring case; no [q]: all. */
        internal fun matches(fields: List<String?>, q: String?): Boolean {
            val words = q?.lowercase()?.split(Regex("""\s+"""))?.filter { it.isNotEmpty() }.orEmpty()
            val texts = fields.mapNotNull { it?.lowercase() }
            return words.all { word -> texts.any { it.contains(word) } }
        }

        /** A text of the contract: control characters replaced by a space, cut at [MAX_TEXT_BYTES] bytes (whole characters). */
        internal fun text(value: String?): String {
            val clean = CONTROL.replace(value.orEmpty(), " ").trim()
            if (clean.toByteArray().size <= MAX_TEXT_BYTES) return clean
            val result = StringBuilder()
            var bytes = 0
            var i = 0
            while (i < clean.length) {
                val cp = clean.codePointAt(i)
                val n = String(Character.toChars(cp)).toByteArray().size
                if (bytes + n > MAX_TEXT_BYTES) break
                result.appendCodePoint(cp)
                bytes += n
                i += Character.charCount(cp)
            }
            return result.toString()
        }
    }
}
