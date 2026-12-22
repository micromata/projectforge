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

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.security.MessageDigest
import java.util.zip.GZIPOutputStream

/** The unpacking of the binary of an app in its jar, with resources of the test. */
class AppBinaryTest {
    @TempDir
    lateinit var dir: File

    private val content = "#!/bin/sh\necho 'PROJECTFORGE_APP_LISTENING 127.0.0.1:4711'\nexec cat > /dev/null\n".toByteArray()

    private val resources = mutableMapOf<String, ByteArray>()

    private var reads = 0

    private fun bundle(version: String = "9.2.19", bytes: ByteArray = content, sha256: String = sha256(bytes)) {
        resources["myapp/bin/version.txt"] = "$version\n".toByteArray()
        resources["myapp/bin/myapp-linux-amd64.sha256"] = "$sha256\n".toByteArray()
        resources["myapp/bin/myapp-linux-amd64.gz"] = ByteArrayOutputStream().also { out ->
            GZIPOutputStream(out).use { it.write(bytes) }
        }.toByteArray()
    }

    private fun binaries(os: String = "Linux", arch: String = "amd64") = AppBinary("myapp/bin/myapp", { path ->
        if (path.endsWith(".gz")) reads++
        resources[path]?.inputStream() as InputStream?
    }, os, arch)

    @Test
    fun `the platform of the machine`() {
        assertEquals("linux-amd64", binaries("Linux", "amd64").platform)
        assertEquals("linux-amd64", binaries("Linux", "x86_64").platform)
        assertEquals("linux-arm64", binaries("Linux", "aarch64").platform)
        assertEquals("darwin-arm64", binaries("Mac OS X", "aarch64").platform)
        assertNull(binaries("Windows 11", "amd64").platform)
        assertNull(binaries("Linux", "s390x").platform)
    }

    @Test
    fun `unpacks once, private to the owner, and removes other versions`() {
        val old = File(dir, "9.2.18/myapp").apply { parentFile.mkdirs(); writeText("old") }
        bundle()
        val installed = binaries().install(dir)
        assertEquals(File(dir, "9.2.19/myapp"), installed.binary)
        assertEquals(sha256(content), installed.sha256)
        assertTrue(installed.binary.readBytes().contentEquals(content))
        assertTrue(installed.binary.canExecute())
        assertEquals("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(installed.binary.toPath())))
        assertEquals("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(installed.binary.parentFile.toPath())))
        assertFalse(old.parentFile.exists())
        assertEquals(listOf("myapp"), installed.binary.parentFile.list()!!.toList(), "no temp files left")

        binaries().install(dir)
        assertEquals(1, reads, "unpacked already")

        installed.binary.writeText("changed")
        assertTrue(binaries().install(dir).binary.readBytes().contentEquals(content), "a changed one is unpacked again")
        assertEquals(2, reads)

        // The unpacked one is the one started, with its hash checked:
        AppProcess.start("myapp", installed.binary, File(dir, "log"), 5_000, installed.sha256).stop()
        installed.binary.appendText("# changed\n")
        val changed = assertThrows<IllegalStateException> {
            AppProcess.start("myapp", installed.binary, File(dir, "log"), 5_000, installed.sha256)
        }
        assertTrue(changed.message!!.contains("was changed after it was unpacked"), changed.message)
    }

    @Test
    fun `refuses a binary not matching its hash`() {
        bundle(sha256 = "0".repeat(64))
        val ex = assertThrows<IllegalStateException> { binaries().install(dir) }
        assertTrue(ex.message!!.contains("doesn't match its sha256"), ex.message)
        assertFalse(File(dir, "9.2.19/myapp").exists())
        assertEquals(0, File(dir, "9.2.19").list()!!.size, "no temp files left")
    }

    @Test
    fun `refuses a version that isn't a plain directory name`() {
        bundle(version = "../../etc")
        val ex = assertThrows<IllegalStateException> { binaries().install(dir) }
        assertTrue(ex.message!!.contains("Invalid version"), ex.message)
    }

    @Test
    fun `explains a platform without a binary in the jar`() {
        bundle()
        val ex = assertThrows<IllegalStateException> { binaries("Mac OS X", "aarch64").install(dir) }
        assertTrue(ex.message!!.contains("no binary myapp/bin/myapp for darwin-arm64"), ex.message)
        assertTrue(ex.message!!.contains("projectforge.app.<id>.binary"), ex.message)
        resources.clear() // A jar built without Go.
        assertThrows<IllegalStateException> { binaries().install(dir) }
    }

    private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
