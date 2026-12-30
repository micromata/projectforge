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

import io.github.oshai.kotlinlogging.KotlinLogging
import org.projectforge.business.configuration.DomainService
import org.projectforge.common.logging.error
import org.projectforge.framework.persistence.jpa.PfPersistenceService
import org.projectforge.mail.IMailAttachment
import org.projectforge.mail.Mail
import org.projectforge.mail.MailLogEvents
import org.projectforge.mail.MailOutbox
import org.projectforge.m_hub.persistence.MHubOutboxDO
import org.projectforge.m_hub.persistence.MHubStore
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.stereotype.Service

private val log = KotlinLogging.logger {}

/**
 * The mails of ProjectForge in the Hub mode (C5, `dev-docs/m-hub.md`): never sent by ProjectForge, written to the
 * outbox (`T_PF_M_HUB_OUTBOX`) as a notification of the platform (contract 9): its subject and the path of its link,
 * one row per recipient that is an active user of the Hub. Dropped: the body, the attachments and the invitation (ICS),
 * and every recipient not a user of the Hub (customers, external attendees, a mailbox): the platform delivers to the
 * users of the tenant only (change request D). The connector takes the rows over by the internal interface
 * (`/internal/m-hub/outbox`, [MHubInternalRest]). Active in the mode connector only (in the mode direct nobody would
 * take the rows over).
 *
 * The recipients: the users the mail is addressed to ([Mail.getRecipientUserIds]), and an address of `To` or `Cc`
 * besides only if exactly one user that isn't deleted has it (any case, trimmed) and that one is of the Hub: an
 * address several users share names none of them (a user who set a colleague's address gets none of the colleague's
 * mails). Read and written after the caller's commit (none after a rollback), in a transaction of their own.
 */
@Service
class MHubMailOutbox : MailOutbox {
    @Autowired
    private lateinit var service: MHubService

    @Autowired
    private lateinit var store: MHubStore

    @Autowired
    private lateinit var persistenceService: PfPersistenceService

    @Autowired
    private lateinit var domainService: DomainService

    override val active: Boolean
        get() = service.config.enabled && service.config.mode == MHubConfig.Mode.CONNECTOR

    override fun take(mail: Mail, icalContent: String?, attachments: Collection<IMailAttachment>?): Boolean {
        val userIds = mail.recipientUserIds.orEmpty().toSet()
        // The addresses of the users addressed as users are never looked up (they may have another one by now).
        val addresses = (mail.to.orEmpty() + mail.cc.orEmpty())
            .mapNotNull { it.address?.trim()?.lowercase()?.takeIf { address -> address.isNotEmpty() } }
            .toSet() - mail.recipientUserAddresses.orEmpty()
        val dropped = listOfNotNull(
            "the invitation".takeIf { icalContent != null },
            "${attachments?.size} attachments".takeIf { !attachments.isNullOrEmpty() },
        )
        val subject = subject(mail.subject)
        val link = path(mail.link, domainService.getDomain(""))
        // After the commit of the caller (a vacation saved): none for a change rolled back, and its users (one just
        // created too) read as committed, on a connection of their own (no lock of the caller's waited for).
        if (persistenceService.runAfterTransactionCommit {
                try {
                    write(userIds, addresses, subject, link, dropped)
                } catch (ex: Exception) {
                    log.error(MailLogEvents.SEND_FAILED, ex) { "Mail not written to the outbox after the commit: ${ex.message}" }
                }
            }
        ) return true
        return write(userIds, addresses, subject, link, dropped)
    }

    /**
     * Writes the rows of the active users of the Hub among the users [userIds] and the owners of [addresses] (each
     * only if it has exactly one owner not deleted); false if there is none.
     */
    private fun write(
        userIds: Set<Long>,
        addresses: Set<String>,
        subject: String,
        link: String?,
        dropped: List<String>,
    ): Boolean {
        val (users, byAddress) = persistenceService.runIsolatedReadOnly<Pair<List<UserRow>, List<UserRow?>>> { context ->
            val users: List<UserRow> = if (userIds.isEmpty()) emptyList() else context.executeQuery(
                "select $COLUMNS from PFUserDO u where u.id in (:ids)",
                Array<Any?>::class.java, Pair("ids", userIds),
            ).map { UserRow(it) }
            val owners: Map<String?, List<UserRow>> = if (addresses.isEmpty()) emptyMap() else context.executeQuery(
                "select $COLUMNS from PFUserDO u where lower(trim(u.email)) in (:emails) and u.deleted = false",
                Array<Any?>::class.java, Pair("emails", addresses),
            ).map { UserRow(it) }.groupBy { it.email }
            Pair(users, addresses.map { owners[it]?.singleOrNull() })
        }
        val recipients = LinkedHashSet<String>()
        (users + byAddress.filterNotNull()).forEach { user -> user.hubId?.let { recipients.add(it) } }
        val outside = (userIds.size - users.size) + users.count { it.hubId == null } + byAddress.count { it?.hubId == null }
        val all = dropped + listOfNotNull("$outside recipients not active users of the Hub".takeIf { outside > 0 })
        if (recipients.isEmpty()) {
            // An alert to a mailbox (an operator's, HR's) is lost in this mode: an error, seen on the problem dashboard.
            log.error(MailLogEvents.OUTBOX_NO_RECIPIENT) {
                "Mail not written to the outbox: no recipient is an active user of the Hub (${all.joinToString(", ")})."
            }
            return false
        }
        if (all.isNotEmpty()) log.warn { "Mail to the outbox without ${all.joinToString(", ")} (the Hub mode)." }
        store.insertOutbox(recipients.map { user ->
            MHubOutboxDO().also {
                it.userExternalId = user
                it.subject = subject
                it.link = link
            }
        })
        log.info { "Mail written to the outbox for ${recipients.size} users of the Hub." }
        return true
    }

    /** A user as a recipient: its external id of the Hub if it is an active user of the Hub, else null. */
    private class UserRow(row: Array<Any?>) {
        val email = (row[0] as String?)?.trim()?.lowercase()
        val hubId = (row[1] as String?)?.takeIf {
            row[2] != true && row[3] != true && row[4] != true && org.projectforge.m_hub.contract.Rules.validId(it)
        }
    }

    companion object {
        private const val COLUMNS = "u.email, u.idpExternalId, u.localUser, u.deactivated, u.deleted"

        /** The longest subject the platform takes (code points). */
        const val MAX_SUBJECT = 200

        /** The subject of a mail without one. */
        private const val NO_SUBJECT = "ProjectForge"

        private const val PREFIX = "[ProjectForge]"

        /**
         * The subject as the platform takes it: without the prefix `[ProjectForge]` (the platform names the product), a
         * control or line separator character a space, a format character dropped, trimmed, at most [MAX_SUBJECT] code
         * points (cut with `…`), a lone surrogate and U+FFFD dropped; `ProjectForge` if nothing is left.
         */
        internal fun subject(raw: String?): String {
            val cleaned = buildString {
                (raw ?: "").codePoints().forEach { cp ->
                    when {
                        cp <= 0x1f || cp in 0x7f..0x9f || cp == 0x2028 || cp == 0x2029 -> append(' ')
                        Character.getType(cp) == Character.FORMAT.toInt() -> {}
                        // Broken text (contract 3.1): a lone surrogate, the replacement character.
                        cp in 0xd800..0xdfff || cp == 0xfffd -> {}
                        else -> appendCodePoint(cp)
                    }
                }
            }.trim().removePrefix(PREFIX).trim()
            if (cleaned.isEmpty()) return NO_SUBJECT
            if (cleaned.codePointCount(0, cleaned.length) <= MAX_SUBJECT) return cleaned
            val end = cleaned.offsetByCodePoints(0, MAX_SUBJECT - 1)
            return cleaned.substring(0, end).trimEnd() + "…"
        }

        /**
         * The path of the link [link] of a mail below [base] (the url of this instance, ending with `/`), as the platform
         * takes it (contract 6.1: `/…`, printable ASCII, no `//`, `\`, segment `..` or percent-encoded `.`, `/`, `\`, at
         * most 2048 bytes; [LaunchRules.target]; `..` nowhere, the query included); null for none, another host or one
         * not of these rules.
         */
        internal fun path(link: String?, base: String): String? {
            if (link.isNullOrBlank() || !base.endsWith("/")) return null
            if (!link.startsWith(base)) return null
            val path = "/" + link.removePrefix(base)
            // `..` nowhere, its query neither (the platform may check the whole link).
            return path.takeIf { LaunchRules.target("/", it) == it && !it.contains("..") }
        }
    }
}
