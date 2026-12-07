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

package org.projectforge.business.jobs

import io.github.oshai.kotlinlogging.KotlinLogging
import jakarta.annotation.PostConstruct
import org.projectforge.common.logging.error
import org.projectforge.business.user.AppDeviceDao
import org.projectforge.business.user.StayLoggedInTokenDao
import org.projectforge.business.user.apikey.ApiKeyDao
import org.projectforge.common.scheduling.SchedulerJobArea
import org.projectforge.common.scheduling.SchedulerJobDefinition
import org.projectforge.common.scheduling.SchedulerJobRunner
import org.projectforge.common.scheduling.SchedulerSchedule
import org.projectforge.framework.persistence.search.HibernateSearchReindexer
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

private val log = KotlinLogging.logger {}

/**
 * Job should be scheduled nightly.
 *
 * @author Florian Blumenstein
 * @author Kai Reinhard
 */
@Component
class CronNightlyJob {
    @Autowired
    private lateinit var hibernateSearchReindexer: HibernateSearchReindexer

    @Autowired
    private lateinit var stayLoggedInTokenDao: StayLoggedInTokenDao

    @Autowired
    private lateinit var appDeviceDao: AppDeviceDao

    @Autowired
    private lateinit var apiKeyDao: ApiKeyDao

    @Autowired
    private lateinit var schedulerJobRunner: SchedulerJobRunner

    @PostConstruct
    private fun postConstruct() {
        schedulerJobRunner.register(SCHEDULER_JOB, ::execute)
    }

    //@Scheduled(cron = "0 30 2 * * *")
    @Scheduled(cron = CRON)
    fun execute() {
        schedulerJobRunner.runAsync(SCHEDULER_JOB) { run ->
            // Housekeeping only: the expiry itself is enforced on every check
            // (StayLoggedInTokenDao.getValidToken), so a job that doesn't run can't extend a token's life.
            try {
                stayLoggedInTokenDao.purgeExpired()
                appDeviceDao.purgeExpired()
            } catch (ex: Throwable) {
                log.error(JobLogEvents.NIGHTLY_TOKEN_PURGE_FAILED, ex) { "While purging expired stay-logged-in tokens: " + ex.message }
                run.fail("Purging expired stay-logged-in tokens failed: ${ex.message}", ex)
            }
            try {
                apiKeyDao.purgeExpired()
            } catch (ex: Throwable) {
                log.error(JobLogEvents.NIGHTLY_TOKEN_PURGE_FAILED, ex) { "While purging expired api keys: " + ex.message }
                run.fail("Purging expired api keys failed: ${ex.message}", ex)
            }
            try {
                hibernateSearchReindexer.execute()
            } catch (ex: Throwable) {
                log.error(JobLogEvents.NIGHTLY_REINDEX_FAILED, ex) { "While executing hibernate search re-index job: " + ex.message }
                run.fail("Re-indexing failed: ${ex.message}", ex)
            }
        }
    }

    companion object {
        private const val CRON = "\${projectforge.cron.nightly}"

        val SCHEDULER_JOB = SchedulerJobDefinition(
            "cron.nightly", SchedulerJobArea.MAINTENANCE, CronNightlyJob::class.java, "execute",
            SchedulerSchedule.Cron(CRON),
            // The full re-index of the search index takes minutes, so the default minimum (60 s) would mark every run.
            slowThresholdMillis = 15 * 60_000L,
        )
    }
}
