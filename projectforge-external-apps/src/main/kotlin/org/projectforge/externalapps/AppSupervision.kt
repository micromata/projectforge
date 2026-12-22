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

import io.github.oshai.kotlinlogging.KotlinLogging
import java.io.File

private val log = KotlinLogging.logger {}

private val URL_CREDENTIALS = Regex("""(?<=//)[^/?#]*@""")

// The url without the credentials it may have (user:password@ before the host replaced by three stars and the @), for
// logs and the dashboard.
internal fun withoutCredentials(url: String): String = URL_CREDENTIALS.replace(url, "***@")

/**
 * The state the app should be in, read anew on every tick: it may be switched on and off at runtime.
 * @param binary Managed mode only; null: the one of the jar.
 * @param env Managed mode: further variables of the contract (no secrets: shown by [toString]).
 * @param url External mode only.
 * @param tokenSecret External mode only: the shared secret configured on both sides (never shown).
 */
internal class AppTarget(
    val mode: AppMode,
    val binary: File? = null,
    val url: String? = null,
    val startTimeoutMillis: Long = 30_000,
    val env: Map<String, String> = emptyMap(),
    val tokenSecret: String? = null,
) {
    /** The parts a running process was started with: a change restarts it. */
    fun sameProcessAs(other: AppTarget?): Boolean =
        other != null && mode == other.mode && binary == other.binary && env == other.env

    // The url without credentials.
    override fun toString(): String = "AppTarget(mode=$mode, binary=$binary, url=${url?.let { withoutCredentials(it) }}, env=$env)"

    companion object {
        val OFF = AppTarget(AppMode.OFF)
    }
}

/**
 * What a health check found: the process answers (liveness, `/healthz`, else an exception) with its [version];
 * [ready] whether it is ready for calls (`/readyz`: started, its database answers), [notReadyReason] if not.
 */
class AppHealth(val version: String?, val ready: Boolean = true, val notReadyReason: String? = null)

/**
 * A snapshot of the app for the system status.
 * @param checked False until the first tick in managed or external mode.
 * @param starts The starts of the process since the start of ProjectForge (managed mode).
 */
class AppStatus(
    val mode: AppMode,
    val checked: Boolean = false,
    val healthy: Boolean = false,
    /** Healthy and ready for calls (its database opened and migrated). */
    val ready: Boolean = false,
    val notReadyReason: String? = null,
    /** After [AppSupervision.MAX_FAILURES] failures in a row the managed app isn't started any more. */
    val givenUp: Boolean = false,
    val pid: Long? = null,
    val baseUrl: String? = null,
    val version: String? = null,
    val startedAt: Long? = null,
    val starts: Int = 0,
    val lastError: String? = null,
)

/**
 * The supervision of an app, driven by [tick]:
 * - Managed mode: starts the process, checks its health, restarts it after a crash or after [MAX_HEALTH_FAILURES]
 *   failed health checks in a row, with a backoff from 1 s doubling up to [MAX_BACKOFF_MILLIS] (back to 1 s after a
 *   run of [STABLE_MILLIS]). Stops it, if the target changes or is off.
 *   After [MAX_FAILURES] failed starts or crashes in a row it gives up (governor): it stays stopped until the target
 *   changes or is off, or ProjectForge restarts.
 * - External mode: checks the health of the url only.
 * - The [endpoint] for calls only while the app is healthy and ready (handshaking).
 * @param name The id of the app, for the log.
 * @param healthCheck The health of the app at a base url, or an exception (unhealthy).
 * @param installBundled Unpacks the binary of the jar (managed mode without a binary of its own), called before
 *   every start: a failure is retried with the backoff.
 */
internal class AppSupervision(
    private val name: String,
    private val logFile: File,
    private val healthCheck: (baseUrl: String) -> AppHealth,
    private val clock: () -> Long = System::currentTimeMillis,
    private val installBundled: () -> AppBinary.Installed = { error("No binary in the jar.") },
) {
    private var process: AppProcess? = null
    private var processTarget: AppTarget? = null
    private var failures = 0
    private var nextStartAt = 0L
    private var healthFailures = 0
    private var starts = 0
    private var lastError: String? = null
    private var version: String? = null
    private var healthy = false
    private var ready = false
    private var notReadyReason: String? = null

    /** The target given up for (governor), null while trying. */
    private var givenUpFor: AppTarget? = null

    /** After [shutdown]: nothing is started any more. */
    private var shutDown = false

    @Volatile
    var status = AppStatus(AppMode.OFF)
        private set

    /**
     * Where the app is called, while it is healthy and a secret is known; null otherwise. Read
     * without the lock of [tick] (a start may take its time).
     */
    @Volatile
    var endpoint: ExternalAppEndpoint? = null
        private set

    /**
     * The shared secret of the managed process, from just before its start until it is stopped; null otherwise (the
     * directory accepts the client tokens of this one only, [AppDirectoryServer]).
     */
    @Volatile
    var tokenSecret: String? = null
        private set

    @Synchronized
    fun tick(target: AppTarget) {
        if (shutDown) {
            return
        }
        if (process != null && !target.sameProcessAs(processTarget)) {
            log.info { "Stopping the external app $name (now $target)." }
            stopProcess()
        }
        when (target.mode) {
            AppMode.OFF -> {
                healthy = false
                ready = false
                version = null
                lastError = null
                // Switched on again, it starts at once: the crashes before don't count.
                failures = 0
                nextStartAt = 0
                givenUpFor = null
            }

            AppMode.EXTERNAL -> check(target.url!!.trimEnd('/'))
            AppMode.MANAGED -> superviseManaged(target)
        }
        updateStatus(target.mode, checked = target.mode != AppMode.OFF, baseUrl = target.url?.trimEnd('/'))
        endpoint = endpointOf(target)
    }

    private fun endpointOf(target: AppTarget): ExternalAppEndpoint? {
        if (!healthy || !ready) {
            return null
        }
        return when (target.mode) {
            AppMode.OFF -> null
            AppMode.MANAGED -> process?.let { ExternalAppEndpoint(it.baseUrl, it.tokenSecret, name) }
            AppMode.EXTERNAL -> target.tokenSecret?.takeIf { it.toByteArray().size >= AppToken.MIN_SECRET_LENGTH }?.let { ExternalAppEndpoint(target.url!!.trimEnd('/'), it, name) }
        }
    }

    /** On the shutdown of ProjectForge; later ticks do nothing. */
    @Synchronized
    fun shutdown() {
        shutDown = true
        endpoint = null
        if (process != null) {
            log.info { "Stopping the external app $name (shutdown)." }
            stopProcess()
        }
        updateStatus(AppMode.OFF, checked = false, baseUrl = null)
    }

    private fun superviseManaged(target: AppTarget) {
        val now = clock()
        process?.let { running ->
            if (!running.isAlive) {
                lastError = "The app ended with exit code ${running.exitCode}, see $logFile."
                log.error { "External app $name (pid ${running.pid}): $lastError" }
                process = null
                tokenSecret = null
                scheduleRestart(running.startedAt, now)
            }
        }
        val running = process
        if (running == null) {
            healthy = false
            ready = false
            givenUpFor?.let { given ->
                if (target.sameProcessAs(given)) return
                // Another target: a new chance.
                givenUpFor = null
                failures = 0
                nextStartAt = 0
            }
            if (failures >= MAX_FAILURES) {
                givenUpFor = target
                lastError = "Given up after $failures failures in a row (last: ${lastError ?: "unknown"}); restart ProjectForge after the " +
                    "cause is fixed. See $logFile."
                log.error { "External app $name: $lastError" }
                return
            }
            if (now >= nextStartAt) {
                start(target, now)
            }
            return
        }
        check(running.baseUrl)
        if (healthFailures >= MAX_HEALTH_FAILURES) {
            log.error { "External app $name (pid ${running.pid}) failed $healthFailures health checks in a row, restarting it." }
            stopProcess()
            scheduleRestart(running.startedAt, now)
        }
    }

    private fun start(target: AppTarget, now: Long) {
        try {
            val bundled = if (target.binary == null) installBundled() else null
            val secret = AppToken.generateSecret()
            tokenSecret = secret
            val started = try {
                AppProcess.start(
                    name, bundled?.binary ?: target.binary!!, logFile, target.startTimeoutMillis, bundled?.sha256, target.env,
                    tokenSecret = secret,
                )
            } catch (ex: Exception) {
                tokenSecret = null
                throw ex
            }
            process = started
            processTarget = target
            starts++
            healthFailures = 0
            log.info { "External app $name started (pid ${started.pid}, ${started.address}, log $logFile)." }
            check(started.baseUrl)
        } catch (ex: Exception) {
            lastError = ex.message
            failures++
            nextStartAt = now + backoffMillis(failures)
            log.error { "External app $name: ${ex.message} Next try in ${backoffMillis(failures) / 1000} s." }
        }
    }

    private fun check(baseUrl: String) {
        val shown = withoutCredentials(baseUrl)
        try {
            val health = healthCheck(baseUrl)
            version = health.version
            if (!healthy) {
                log.info { "External app $name at $shown is healthy (version $version)." }
            }
            if (health.ready != ready) {
                if (health.ready) {
                    log.info { "External app $name at $shown is ready." }
                } else if (ready) {
                    log.warn { "External app $name at $shown isn't ready any more: ${health.notReadyReason}" }
                }
            }
            healthy = true
            ready = health.ready
            notReadyReason = if (health.ready) null else health.notReadyReason
            healthFailures = 0
            lastError = null
        } catch (ex: Exception) {
            val message = withoutCredentials(ex.message?.replace(baseUrl, shown) ?: ex.javaClass.simpleName)
            if (healthy) {
                log.warn { "External app $name at $shown isn't healthy: $message" }
            }
            healthy = false
            ready = false
            healthFailures++
            lastError = "Health check failed: $message"
        }
    }

    private fun scheduleRestart(startedAt: Long, now: Long) {
        failures = if (now - startedAt >= STABLE_MILLIS) 1 else failures + 1
        nextStartAt = now + backoffMillis(failures)
    }

    private fun stopProcess() {
        process?.stop()
        process = null
        tokenSecret = null
        processTarget = null
        healthy = false
        ready = false
        healthFailures = 0
    }

    private fun updateStatus(mode: AppMode, checked: Boolean, baseUrl: String?) {
        val running = process
        status = AppStatus(
            mode = mode,
            checked = checked,
            healthy = healthy,
            ready = healthy && ready,
            notReadyReason = if (healthy && !ready) notReadyReason else null,
            givenUp = givenUpFor != null,
            pid = running?.pid,
            baseUrl = running?.baseUrl ?: baseUrl,
            version = if (healthy) version else null,
            startedAt = running?.startedAt,
            starts = starts,
            lastError = lastError,
        )
    }

    companion object {
        const val MAX_HEALTH_FAILURES = 3

        /** Failed starts or crashes in a row (without a run of [STABLE_MILLIS]) after which the app isn't started any more. */
        const val MAX_FAILURES = 10

        const val MAX_BACKOFF_MILLIS = 60_000L

        /** A run this long resets the backoff. */
        const val STABLE_MILLIS = 60_000L

        /** 1 s, 2 s, 4 s, ... up to [MAX_BACKOFF_MILLIS]. */
        fun backoffMillis(failures: Int): Long =
            if (failures <= 0) 0 else minOf(MAX_BACKOFF_MILLIS, 1000L shl minOf(failures - 1, 16))
    }
}
