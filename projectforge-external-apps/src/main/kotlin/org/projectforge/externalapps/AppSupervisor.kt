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
import org.projectforge.common.json.PfJsonMapper
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

private val log = KotlinLogging.logger {}

/**
 * The directory for a managed app: started with the supervision ([start]; a failure logged, the app runs without
 * it: no names of the users, nothing to choose in its dialogs), its url in the environment of the app ([env]),
 * stopped with the supervision ([stop]). [create] makes the server, its secret the one of the run of the app running now.
 */
internal class ManagedDirectory(private val create: () -> AppDirectoryServer) {
    @Volatile
    private var server: AppDirectoryServer? = null

    fun start() {
        server = try {
            create()
        } catch (ex: Exception) {
            log.error(ex) { "The directory of ProjectForge for an external app couldn't be started: ${ex.message}" }
            null
        }
    }

    /** `PROJECTFORGE_APP_DIRECTORY_URL` of the server while it runs, else nothing. */
    fun env(): Map<String, String> = server?.let { mapOf(AppProcess.DIRECTORY_URL_ENV to it.baseUrl) }.orEmpty()

    fun stop() {
        server?.stop()
        server = null
    }
}

/**
 * Starts, watches and stops an app next to ProjectForge (managed mode), or watches an app run elsewhere (external
 * mode), see [ExternalAppSettings]. A thread of its own checks every [TICK_MILLIS]: a crash, the health, and whether
 * the app is active ([active]; the plugin administration takes effect on a restart of ProjectForge). Its data in [dataDir] (`<base dir>/apps/<id>/`, owner only),
 * its settings in `<id>.properties` there (passed as `PROJECTFORGE_APP_CONFIG_FILE` if it exists), its log in
 * `<base dir>/logs/apps/<id>.log` (a directory of its own: never a log of ProjectForge).
 */
class AppSupervisor internal constructor(
    private val descriptor: ExternalAppDescriptor,
    private val settings: ExternalAppSettings,
    baseDir: File,
    private val active: () -> Boolean,
    directoryData: DirectoryData,
) {
    private val id = descriptor.id

    val dataDir = File(baseDir, "apps/$id")

    private val configFile = File(dataDir, "$id.properties")

    private val directory = ManagedDirectory {
        AppDirectoryServer(id, AppDirectory(directoryData), secret = { supervision.tokenSecret })
    }

    private val httpClient: HttpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(5))
        .followRedirects(HttpClient.Redirect.NEVER)
        .build()

    private val binary = AppBinary(descriptor.binary)

    private val supervision = AppSupervision(id, File(baseDir, "logs/apps/$id.log"), ::healthCheck, installBundled = {
        binary.install(File(dataDir, "bin"))
    })

    @Volatile
    private var thread: Thread? = null

    @Volatile
    private var running = false

    val status: AppStatus
        get() = if (thread == null) AppStatus(AppMode.OFF) else supervision.status

    /** Where the app is called; null while it isn't healthy and ready (or no secret is known). */
    val endpoint: ExternalAppEndpoint?
        get() = if (thread == null) null else supervision.endpoint

    fun start() {
        if (settings.mode == AppMode.OFF) {
            return // Nothing to do; the settings aren't changed at runtime.
        }
        log.info { "External app $id: $settings" }
        if (settings.mode == AppMode.EXTERNAL) {
            val secret = settings.tokenSecret
            val url = runCatching { URI(settings.url) }.getOrNull()
            val host = url?.host
            if (url?.scheme == "http" && host != null && host != "localhost" && !host.startsWith("127.") && host != "[::1]" && host != "::1") {
                log.warn {
                    "External app $id is called by http, not https: its tokens (valid for a minute) go unencrypted over the " +
                        "network. Use https or a trusted internal network only."
                }
            }
            if (secret.isEmpty()) {
                log.warn { "External app $id: no tokenSecret given, it is only checked for its health." }
            } else if (secret.toByteArray().size < AppToken.MIN_SECRET_LENGTH) {
                log.error { "External app $id: the tokenSecret is too short (at least ${AppToken.MIN_SECRET_LENGTH} bytes)." }
            }
        }
        if (settings.mode == AppMode.MANAGED) {
            try {
                privateDir(dataDir)
            } catch (ex: Exception) {
                log.error { "External app $id: ${ex.message}" } // Its start fails then, retried by the supervision.
            }
            directory.start()
        }
        running = true
        thread = Thread({
            // Not only the interrupt flag: an interrupt inside a tick (health check, start, stop) may be swallowed.
            while (running) {
                try {
                    supervision.tick(target())
                } catch (_: InterruptedException) {
                    break
                } catch (ex: Exception) {
                    log.error(ex) { "Error in the supervision of the external app $id: ${ex.message}" }
                }
                try {
                    Thread.sleep(TICK_MILLIS)
                } catch (_: InterruptedException) {
                    break
                }
            }
        }, "app-$id-supervisor").also {
            it.isDaemon = true
            it.start()
        }
    }

    fun stop() {
        val supervisor = thread ?: return
        running = false
        supervisor.interrupt()
        supervisor.join(AppProcess.STOP_GRACE_MILLIS)
        // Stops the process and refuses further ticks, also those of a supervisor thread still running.
        supervision.shutdown()
        directory.stop()
        thread = null
    }

    private fun target(): AppTarget {
        if (!active()) {
            return AppTarget.OFF
        }
        return when (settings.mode) {
            AppMode.OFF -> AppTarget.OFF
            AppMode.EXTERNAL -> AppTarget(AppMode.EXTERNAL, url = settings.url, tokenSecret = settings.tokenSecret)
            AppMode.MANAGED -> AppTarget(
                AppMode.MANAGED,
                binary = settings.binary,
                // Until it listens: whatever the app does on its start (e.g. its database) comes afterwards.
                startTimeoutMillis = settings.startTimeoutSeconds * 1000L,
                env = mapOf(AppProcess.DATA_DIR_ENV to dataDir.absolutePath) +
                    (if (configFile.isFile) mapOf(AppProcess.CONFIG_FILE_ENV to configFile.absolutePath) else emptyMap()) +
                    directory.env(),
            )
        }
    }

    /**
     * `GET /healthz` (liveness: 200 with `{"status":"ok","version":…}`, else an exception), then `GET /readyz` (ready:
     * 200; 503 with `{"reason":…}` while starting or without what it needs, e.g. its database).
     */
    private fun healthCheck(baseUrl: String): AppHealth {
        val health = get("$baseUrl/healthz")
        check(health.statusCode() == 200) { "HTTP ${health.statusCode()}" }
        val version = PfJsonMapper.plain.readTree(health.body()).get("version")?.asString()
        val readiness = get("$baseUrl/readyz")
        if (readiness.statusCode() == 200) {
            return AppHealth(version)
        }
        val reason = runCatching { PfJsonMapper.plain.readTree(readiness.body()).get("reason")?.asString() }.getOrNull()
        return AppHealth(version, ready = false, notReadyReason = loggable(reason ?: "HTTP ${readiness.statusCode()}", 100))
    }

    /** Within [HEALTH_TIMEOUT_SECONDS], the answer included, and up to [MAX_HEALTH_BYTES]: the supervisor never hangs. */
    private fun get(url: String): HttpResponse<ByteArray> {
        val request = HttpRequest.newBuilder(URI(url)).timeout(Duration.ofSeconds(HEALTH_TIMEOUT_SECONDS)).GET().build()
        return BoundedHttp.send(httpClient, request, HEALTH_TIMEOUT_SECONDS, MAX_HEALTH_BYTES)
    }

    companion object {
        const val TICK_MILLIS = 5_000L

        private const val HEALTH_TIMEOUT_SECONDS = 5L

        private const val MAX_HEALTH_BYTES = 64L shl 10

        /** [dir] and its parent (`<base dir>/apps/`) created, owner only: the data of the apps. */
        internal fun privateDir(dir: File) {
            dir.mkdirs()
            check(dir.isDirectory) { "Can't create the directory $dir." }
            AppBinary.ownerOnly(dir.parentFile, "rwx------")
            AppBinary.ownerOnly(dir, "rwx------")
        }
    }
}
