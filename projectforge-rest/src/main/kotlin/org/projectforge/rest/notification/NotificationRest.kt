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


package org.projectforge.rest.notification

import org.jsoup.nodes.Entities
import org.projectforge.business.notification.NotificationDO
import org.projectforge.business.notification.NotificationDao
import org.projectforge.business.notification.NotificationDisplay
import org.projectforge.business.notification.NotificationPreview
import org.projectforge.business.notification.NotificationService
import org.projectforge.business.notification.NotificationSeverity
import org.projectforge.business.notification.NotificationStatus
import org.projectforge.framework.persistence.user.api.ThreadLocalUserContext
import org.projectforge.framework.persistence.user.entities.PFUserDO
import org.projectforge.rest.config.Rest
import org.projectforge.rest.core.AccessChecked
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.util.Date

/**
 * The notifications of the logged-in user shown in the app (toasts, banners, the bell of the top navigation), and
 * their confirmation. The app polls the summary via the user status (UserStatusRest) and loads them from here only if
 * it changed.
 */
@RestController
@RequestMapping("${Rest.URL}/notification")
class NotificationRest {
    class Notification(
        val id: Long?,
        val severity: NotificationSeverity,
        val display: NotificationDisplay,
        val status: NotificationStatus,
        /** May the recipient mark it as done (a banner, which is otherwise resolved by its rule only)? */
        val manualDone: Boolean,
        val title: String?,
        /** Sanitized HTML; a preview of what it is about where there is one ([NotificationPreview]). */
        val body: String?,
        /** A path of the app, e.g. `next/monthlyEmployeeReport`. */
        val link: String?,
        val created: Date?,
        val acknowledgedAt: Date? = null,
        val doneAt: Date? = null,
        val resolvedAt: Date? = null,
    )

    @Autowired
    private lateinit var notificationDao: NotificationDao

    @Autowired
    private lateinit var notificationService: NotificationService

    @Autowired(required = false)
    private var previews: List<NotificationPreview> = emptyList()

    /** The notifications of the logged-in user visible in the app, the newest first. */
    @AccessChecked("Own user only (notifications of the logged-in user)")
    @GetMapping("my")
    fun getMy(): List<Notification> {
        val user = ThreadLocalUserContext.requiredLoggedInUser
        return notificationDao.findVisible(user.id!!).map { toDTO(it, user) }
    }

    /**
     * The notifications of the logged-in user no longer visible in the app (confirmed, done, resolved or expired) of
     * the last [ARCHIVED_DAYS] days, the newest first: the bell shows them, e.g. after a confirmation by mistake.
     */
    @AccessChecked("Own user only (notifications of the logged-in user)")
    @GetMapping("my/archived")
    fun getMyArchived(): List<Notification> {
        val user = ThreadLocalUserContext.requiredLoggedInUser
        val since = Date(System.currentTimeMillis() - ARCHIVED_DAYS * 24L * 60 * 60 * 1000)
        return notificationDao.findArchived(user.id!!, since).map { toDTO(it, user) }
    }

    /** Confirms the notification: no further escalation; a toast disappears, a banner stays until done. */
    @AccessChecked("Own user only (NotificationDao.acknowledge checks the recipient)")
    @PostMapping("{id}/acknowledge")
    fun acknowledge(@PathVariable("id") id: Long): Notification? {
        val user = ThreadLocalUserContext.requiredLoggedInUser
        // Its cause may be gone meanwhile (e.g. the missing time sheets booked): then it is finished, not confirmed.
        val notification = notificationDao.findOwn(id, user) ?: return null
        if (notificationService.recheck(notification)) {
            return toDTO(notification, user)
        }
        return notificationDao.acknowledge(id, user)?.let { toDTO(it, user) }
    }

    /**
     * Checks the notification for resolution by its rule right now (the rule job does it only every hour), e.g. when
     * the recipient opens its link: resolved, it disappears at once.
     */
    @AccessChecked("Own user only (NotificationDao.findOwn checks the recipient)")
    @PostMapping("{id}/recheck")
    fun recheck(@PathVariable("id") id: Long): Notification? {
        val user = ThreadLocalUserContext.requiredLoggedInUser
        val notification = notificationDao.findOwn(id, user) ?: return null
        notificationService.recheck(notification)
        return toDTO(notification, user)
    }

    /** Marks the notification as done (if its rule allows it, see [NotificationDO.manualDone]). */
    @AccessChecked("Own user only (NotificationDao.done checks the recipient)")
    @PostMapping("{id}/done")
    fun done(@PathVariable("id") id: Long): Notification? {
        val user = ThreadLocalUserContext.requiredLoggedInUser
        return notificationDao.done(id, user)?.let { toDTO(it, user) }
    }

    private fun toDTO(notification: NotificationDO, user: PFUserDO): Notification {
        val preview = previews.firstNotNullOfOrNull { it.preview(notification, user) }
        return Notification(
            id = notification.id,
            severity = notification.severity,
            display = notification.display,
            status = notification.status,
            manualDone = notification.isManualDoneAllowed,
            title = notification.title,
            body = preview?.let { "<p>${Entities.escape(it)}</p>" } ?: notification.body,
            link = notification.link,
            created = notification.created,
            acknowledgedAt = notification.acknowledgedAt,
            doneAt = notification.doneAt,
            resolvedAt = notification.resolvedAt,
        )
    }

    companion object {
        private const val ARCHIVED_DAYS = 90
    }
}
