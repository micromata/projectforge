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
import org.projectforge.business.admin.SetupService
import org.projectforge.business.admin.SetupTarget
import org.projectforge.framework.persistence.database.DatabaseService
import org.projectforge.framework.persistence.jpa.PfPersistenceService
import org.projectforge.framework.persistence.user.api.ThreadLocalUserContext
import org.projectforge.m_hub.persistence.MHubStore
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.stereotype.Service
import java.util.TimeZone

private val log = KotlinLogging.logger {}

/**
 * The setup of an instance by its connector (internal interface `GET`/`POST /setup`, C4): the public setup is off in
 * the Hub mode ([MHubOffRoutes]), so the connector sets up a new database, empty or with test data
 * ([SetupService.finish]; no password: the admin and the sample users are local users, who can't log in in the Hub
 * mode). It runs in a thread of its own (test data takes minutes; [SetupService.finish] sets the admin as the user of
 * its thread, which must never be a pooled one); the connector asks for its state. It is recorded when it starts and
 * when it finished ([MHubStore.insertSetupStarted], one row: a second setup, of another process too, is refused): a
 * setup started but not finished failed or was interrupted (a restart meanwhile) and is never set up again
 * (`failed`); a database with entries but no record wasn't set up by the connector (`unknown`, a development
 * instance: it keeps working).
 *
 * Until the setup finished, the internal interface takes nothing else ([refusal]): a user mirrored before would make
 * the database one with entries, which can't be set up any more; after a failure, nothing either (a database set up
 * in part).
 */
@Service
class MHubSetupService {
    @Autowired
    private lateinit var setupService: SetupService

    @Autowired
    private lateinit var persistenceService: PfPersistenceService

    @Autowired
    private lateinit var store: MHubStore

    /** The state of the setup as the connector reads it. */
    enum class State(val json: String) {
        /** The database is empty: to be set up. */
        REQUIRED("required"),

        /** A setup runs. */
        RUNNING("running"),

        /** Set up by the connector. */
        DONE("done"),

        /** A setup started and never finished: it failed or was interrupted (a new database needed). */
        FAILED("failed"),

        /** The database has entries, but no setup by the connector finished (another one, or one interrupted). */
        UNKNOWN("unknown"),
    }

    /** The state and, once done, what was set up; [percent] while running (the test data only is measured). */
    data class Status(val state: State, val target: SetupTarget? = null, val percent: Int? = null)

    /** The outcome of [start]. */
    enum class Start { STARTED, RUNNING, NOT_EMPTY, FAILED }

    private var running = false

    /** Runs the setup (tests replace it): [SetupService.finish] without a password, for the calendar [domain]. */
    internal var runner: (SetupTarget, TimeZone, String) -> Unit = { target, timeZone, domain ->
        setupService.finish(
            target = target, adminUsername = DatabaseService.DEFAULT_ADMIN_USER, password = "",
            timeZone = timeZone, calendarDomain = domain, sysopEMail = null, feedbackEMail = null,
        )
    }

    /**
     * Whether the database is empty, to be set up (tests replace it): no user. An error of the database is thrown
     * (answered 503), never taken for empty ([DatabaseService.databaseTablesWithEntriesExist] would).
     */
    internal var empty: () -> Boolean = {
        persistenceService.selectSingleResult("select count(u) from PFUserDO u", java.lang.Long::class.java)
            ?.toLong() == 0L
    }

    /** Once the database has entries, it never is empty again (a cache of [refusal]: done, or not by the connector). */
    private var populated = false

    /**
     * Why the internal interface refuses everything but the setup now: `setup_required` while it is due (the
     * database empty) or runs, `setup_failed` after it failed (or was interrupted); null: nothing refused. Under the
     * lock of [start], so no call slips in between the start of a setup and its first rows.
     */
    @Synchronized
    fun refusal(): String? {
        if (running) return "setup_required"
        if (populated) return null
        val record = store.setupRecord()
        if (record != null && record.finished == null) return "setup_failed"
        if (record == null && empty()) return "setup_required"
        populated = true
        return null
    }

    /** Tests: forgets the cache of [refusal]. */
    @Synchronized
    internal fun clearForTest() {
        populated = false
    }

    @Synchronized
    fun status(): Status {
        if (running) return Status(State.RUNNING, percent = setupService.progress)
        val record = store.setupRecord()
        return when {
            record?.finished != null -> Status(State.DONE, SetupTarget.entries.firstOrNull { it.name == record.target })
            record != null -> Status(State.FAILED)
            empty() -> Status(State.REQUIRED)
            else -> Status(State.UNKNOWN)
        }
    }

    /**
     * Starts the setup of [target] in a thread of its own, unless one runs, one was started before (finished or not)
     * or the database has entries. [domain] is the calendar domain (the host of the instance), [timeZone] the default
     * time zone.
     */
    @Synchronized
    fun start(target: SetupTarget, timeZone: TimeZone, domain: String): Start {
        if (running) return Start.RUNNING
        store.setupRecord()?.let { return if (it.finished != null) Start.NOT_EMPTY else Start.FAILED }
        if (!empty()) return Start.NOT_EMPTY
        if (!store.insertSetupStarted(target.name)) return Start.RUNNING // another process at the same moment
        running = true
        Thread({
            try {
                log.info { "Setup of the instance by the connector: $target." }
                runner(target, timeZone, domain)
                store.finishSetup()
                log.info { "Setup of the instance by the connector finished: $target." }
            } catch (ex: Throwable) {
                log.error(ex) { "Setup of the instance by the connector failed: ${ex.message}" }
            } finally {
                ThreadLocalUserContext.clear()
                synchronized(this) { running = false }
            }
        }, "m-hub-setup").apply { isDaemon = true }.start()
        return Start.STARTED
    }
}
