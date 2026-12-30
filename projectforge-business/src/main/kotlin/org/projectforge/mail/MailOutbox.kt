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

package org.projectforge.mail

/**
 * Takes the mails of [SendMail] instead of the mail server, e.g. the Micromata Hub (module projectforge-m-hub): in its
 * mode ProjectForge sends no mail itself, the platform delivers a notification (subject and [Mail.getLink]) to the
 * users of the Hub among the recipients. At most one bean of this type is [active].
 */
interface MailOutbox {
    /** Whether the mails go to this outbox (then never to the mail server). */
    val active: Boolean

    /**
     * Takes the mail: true if it is written for at least one recipient, or (within a transaction of the caller) handed
     * over to be written after its commit, none after a rollback. The body, [icalContent] and [attachments] are dropped, so no mail whose content
     * is its purpose (a code of a second factor) goes here. Throws on a technical failure (the mail not taken).
     */
    fun take(mail: Mail, icalContent: String?, attachments: Collection<IMailAttachment>?): Boolean
}
