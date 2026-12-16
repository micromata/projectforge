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
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

private val log = KotlinLogging.logger {}

/**
 * One run of the binary of an app in managed mode (dev-docs/external-apps.md, the contract between the host and the app):
 * - It listens on a free port of the loopback interface only and writes it to stdout (`PROJECTFORGE_APP_LISTENING <host:port>`).
 * - It ends with its stdin, which this process holds: a ProjectForge gone (even by kill -9) leaves no orphan.
 * - Its environment is built from scratch ([INHERITED_ENV] and the variables `PROJECTFORGE_APP_*` only): it never sees
 *   the secrets in the environment of ProjectForge, and secrets are never given as arguments (`ps` shows them).
 * - Its log (stderr) is appended to [logFile], rotated at [AppLog.MAX_BYTES] (one older file `<name>.1`).
 * - It gets a shared secret of its own ([tokenSecret], by environment): the tokens of the calls are signed with it ([AppToken]).
 */
class AppProcess private constructor(
    private val name: String,
    private val process: Process,
    /** `127.0.0.1:<port>`. */
    val address: String,
    val startedAt: Long,
    /** Writes its stderr to the log file. */
    private val logWriter: Thread,
    /** Generated for this run; never logged. */
    internal val tokenSecret: String,
) {
    val pid: Long
        get() = process.pid()

    val isAlive: Boolean
        get() = process.isAlive

    /** Null while alive. */
    val exitCode: Int?
        get() = if (process.isAlive) null else process.exitValue()

    val baseUrl: String
        get() = "http://$address"

    /**
     * Closing stdin lets the app shut down gracefully; then SIGTERM, then kill.
     * @return The exit code.
     */
    fun stop(graceMillis: Long = STOP_GRACE_MILLIS): Int {
        runCatching { process.outputStream.close() }
        if (!process.waitFor(graceMillis, TimeUnit.MILLISECONDS)) {
            log.warn { "External app $name (pid $pid) didn't end with its stdin, terminating it." }
            process.destroy()
            if (!process.waitFor(graceMillis, TimeUnit.MILLISECONDS)) {
                log.warn { "External app $name (pid $pid) didn't terminate, killing it." }
                process.destroyForcibly()
                process.waitFor(graceMillis, TimeUnit.MILLISECONDS)
            }
        }
        logWriter.join(LOG_FLUSH_MILLIS) // The last lines of the log written.
        return if (process.isAlive) -1 else process.exitValue()
    }

    companion object {
        const val LISTENING_PREFIX = "PROJECTFORGE_APP_LISTENING "

        const val STOP_GRACE_MILLIS = 10_000L

        private const val LOG_FLUSH_MILLIS = 2_000L

        /** Taken over from the environment of ProjectForge, nothing else. */
        internal val INHERITED_ENV = listOf("PATH", "TZ", "LANG", "LC_ALL")

        private val LOOPBACK_ADDRESS = Regex("""127\.0\.0\.1:\d{1,5}""")

        /** The variables of the contract. */
        const val LISTEN_ENV = "PROJECTFORGE_APP_LISTEN"
        const val WATCH_STDIN_ENV = "PROJECTFORGE_APP_WATCH_STDIN"
        const val TOKEN_SECRET_ENV = "PROJECTFORGE_APP_TOKEN_SECRET"
        const val TRUSTED_PROXIES_ENV = "PROJECTFORGE_APP_TRUSTED_PROXIES"
        const val DIRECTORY_URL_ENV = "PROJECTFORGE_APP_DIRECTORY_URL"
        const val DATA_DIR_ENV = "PROJECTFORGE_APP_DATA_DIR"
        const val CONFIG_FILE_ENV = "PROJECTFORGE_APP_CONFIG_FILE"

        /**
         * Starts the binary and waits until it listens.
         * @param name The id of the app, for the log.
         * @param sha256 Of the binary, if known (the one of the jar): another one isn't started.
         * @param env Further variables of the contract (no secrets; the shared secret can't be given by it).
         * @param tokenSecret The shared secret of this run, new by default (given before, so that the directory knows
         *   it before the app calls it, [AppDirectoryServer]).
         * @throws IllegalStateException if the binary is missing or changed, ends before it listens or doesn't listen in time.
         */
        fun start(
            name: String,
            binary: File,
            logFile: File,
            startTimeoutMillis: Long,
            sha256: String? = null,
            env: Map<String, String> = emptyMap(),
            tokenSecret: String = AppToken.generateSecret(),
        ): AppProcess {
            check(binary.isFile && binary.canExecute()) { "The binary of $name isn't an executable file: $binary" }
            check(sha256 == null || AppBinary.sha256(binary) == sha256) {
                "The binary $binary of $name was changed after it was unpacked (sha256): not started."
            }
            logFile.parentFile?.mkdirs()
            val builder = ProcessBuilder(binary.absolutePath)
                // In its data dir, not in the one ProjectForge was started in.
                .directory(env[DATA_DIR_ENV]?.let { File(it) }?.takeIf { it.isDirectory })
                .redirectError(ProcessBuilder.Redirect.PIPE)
                .redirectOutput(ProcessBuilder.Redirect.PIPE)
                .redirectInput(ProcessBuilder.Redirect.PIPE)
            builder.environment().let { environment ->
                val inherited = INHERITED_ENV.mapNotNull { key -> environment[key]?.let { key to it } }
                environment.clear()
                environment.putAll(inherited)
                environment.putAll(env.filterKeys { it.startsWith("PROJECTFORGE_APP_") })
                environment[LISTEN_ENV] = "127.0.0.1:0"
                environment[WATCH_STDIN_ENV] = "true"
                // The proxies of ProjectForge call from the loopback and name the caller (X-Forwarded-For).
                environment[TRUSTED_PROXIES_ENV] = "127.0.0.1"
                environment[TOKEN_SECRET_ENV] = tokenSecret
            }
            val startedAt = System.currentTimeMillis()
            val process = builder.start()
            // Reads stderr to its end into the log file, rotated by size.
            val appLog = AppLog(logFile)
            val logWriter = Thread({
                try {
                    process.errorStream.bufferedReader().forEachLine { appLog.append(it) }
                } catch (_: Exception) {
                    // The process is gone.
                }
            }, "app-$name-stderr-${process.pid()}").also {
                it.isDaemon = true
                it.start()
            }
            val listening = CompletableFuture<String>()
            // Reads stdout to its end, so that the app never blocks on a full pipe.
            Thread({
                try {
                    process.inputStream.bufferedReader().forEachLine { line ->
                        if (!listening.isDone && line.startsWith(LISTENING_PREFIX)) {
                            listening.complete(line.removePrefix(LISTENING_PREFIX).trim())
                        } else {
                            log.info { "External app $name: ${loggable(line, 500)}" }
                        }
                    }
                } catch (_: Exception) {
                    // The process is gone.
                }
                listening.completeExceptionally(IllegalStateException("The app ended before it listened (see $logFile)."))
            }, "app-$name-stdout-${process.pid()}").also { it.isDaemon = true }.start()
            val address = try {
                listening.get(startTimeoutMillis, TimeUnit.MILLISECONDS)
            } catch (ex: Exception) {
                kill(process)
                val cause = if (ex is TimeoutException) "didn't listen within $startTimeoutMillis ms" else ex.cause?.message ?: ex.message
                throw IllegalStateException("External app $name couldn't be started: $cause")
            }
            if (!LOOPBACK_ADDRESS.matches(address)) {
                kill(process)
                throw IllegalStateException("External app $name listens on an unexpected address: ${loggable(address, 100)}")
            }
            return AppProcess(name, process, address, startedAt, logWriter, tokenSecret)
        }

        private fun kill(process: Process) {
            process.destroyForcibly()
            process.waitFor(STOP_GRACE_MILLIS, TimeUnit.MILLISECONDS)
        }
    }
}
