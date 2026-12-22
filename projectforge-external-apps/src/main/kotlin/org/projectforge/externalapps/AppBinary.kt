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
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import java.security.MessageDigest
import java.util.zip.GZIPInputStream

private val log = KotlinLogging.logger {}

/**
 * The binaries of an app in its jar ([path], e.g. `myapp/bin/myapp`: `<path>-<os>-<arch>.gz`, its `.sha256`, and
 * `version.txt` in the same directory). [install] unpacks the one of this machine into `<bin dir>/<version>/<name>`
 * (`<base dir>/apps/<id>/bin/`), not into the tmp dir, which may be mounted noexec.
 * @param resource Reads a resource of the jar (tests give their own).
 */
internal class AppBinary(
    private val path: String,
    private val resource: (String) -> InputStream? = { AppBinary::class.java.classLoader.getResourceAsStream(it) },
    private val os: String = System.getProperty("os.name"),
    private val arch: String = System.getProperty("os.arch"),
) {
    /** The binary unpacked and its sha256, checked again before every start (AppProcess). */
    class Installed(val binary: File, val sha256: String)

    private val name = path.substringAfterLast('/')

    private val dir = path.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }

    /** `linux-amd64`, `darwin-arm64`, ...; null for others. */
    val platform: String?
        get() {
            val goOs = when {
                os.startsWith("Linux", ignoreCase = true) -> "linux"
                os.startsWith("Mac", ignoreCase = true) -> "darwin"
                else -> return null
            }
            val goArch = when (arch.lowercase()) {
                "amd64", "x86_64" -> "amd64"
                "aarch64", "arm64" -> "arm64"
                else -> return null
            }
            return "$goOs-$goArch"
        }

    /**
     * Unpacks the binary of this machine into [binDir], if not done before (or changed since), and removes those of
     * other versions.
     * @throws IllegalStateException if the jar has none for this machine.
     */
    @Synchronized
    fun install(binDir: File): Installed {
        val platform = platform
        val file = "$name-$platform"
        val version = text("${dir}version.txt")
        val sha256 = if (platform == null) null else text("$dir$file.sha256")
        check(version != null && sha256 != null) {
            "The jar has no binary $path for ${platform ?: "$os/$arch"}: give one of your own (projectforge.app.<id>.binary)."
        }
        check(SHA256.matches(sha256)) { "Invalid sha256 of $file in the jar." }
        check(VERSION.matches(version)) { "Invalid version of the binaries $path in the jar: ${version.take(50)}" }
        val versionDir = File(binDir, version)
        val binary = File(versionDir, name)
        if (binary.isFile && sha256(binary) == sha256) {
            return Installed(binary, sha256)
        }
        createPrivateDir(versionDir)
        val tmp = File.createTempFile(name, ".tmp", versionDir)
        try {
            val stream = checkNotNull(resource("$dir$file.gz")) { "The jar has no $dir$file.gz." }
            GZIPInputStream(stream).use { input -> tmp.outputStream().use { input.copyTo(it) } }
            check(sha256(tmp) == sha256) { "The binary $file of the jar doesn't match its sha256." }
            ownerOnly(tmp, "rwx------")
            Files.move(tmp.toPath(), binary.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } finally {
            tmp.delete()
        }
        log.info { "Binary $path $version ($platform) unpacked to $binary." }
        binDir.listFiles()?.filter { it.isDirectory && it.name != version }?.forEach { old ->
            log.info { "Removing the binary $path of version ${old.name}." }
            old.deleteRecursively()
        }
        return Installed(binary, sha256)
    }

    private fun text(path: String): String? = resource(path)?.use { it.readBytes().decodeToString().trim() }

    private fun createPrivateDir(dir: File) {
        dir.mkdirs()
        check(dir.isDirectory) { "Can't create the directory $dir." }
        ownerOnly(dir.parentFile, "rwx------")
        ownerOnly(dir, "rwx------")
    }

    companion object {
        private val SHA256 = Regex("[0-9a-f]{64}")

        /** A directory name: no `..`, no slash. */
        private val VERSION = Regex("[0-9A-Za-z][0-9A-Za-z._+-]{0,63}")

        fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    digest.update(buffer, 0, n)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }

        /** Owner only ([permissions], e.g. `rwx------`); where POSIX permissions aren't supported, executable by the owner. */
        fun ownerOnly(file: File, permissions: String) {
            try {
                Files.setPosixFilePermissions(file.toPath(), PosixFilePermissions.fromString(permissions))
            } catch (_: UnsupportedOperationException) {
                file.setExecutable(true, true)
            }
        }
    }
}
