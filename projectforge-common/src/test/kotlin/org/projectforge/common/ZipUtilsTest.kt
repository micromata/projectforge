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

package org.projectforge.common

import net.lingala.zip4j.io.inputstream.ZipInputStream
import net.lingala.zip4j.model.LocalFileHeader
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test
import org.projectforge.commons.test.TestUtils
import java.io.*

class ZipUtilsTest {
  private var testUtils = TestUtils("projectforge-common")
  val testDir = testUtils.deleteAndCreateTestFile("zipTests")

  init {
    testDir.mkdirs()
  }

  @Test
  fun encryptionTest() {
    checkMethod(ZipMode.ENCRYPTED_STANDARD, "gradle.zip")
    checkMethod(ZipMode.ENCRYPTED_AES128, "gradle-AES128.zip")
    checkMethod(ZipMode.ENCRYPTED_AES256, "gradle-AES256.zip")
  }

  @Test
  fun detectZipModeTest() {
    Assertions.assertNull(ZipUtils.detectZipMode(ByteArray(0).inputStream()), "Empty content.")
    Assertions.assertNull(ZipUtils.detectZipMode("%PDF-1.7 no zip".toByteArray().inputStream()), "No zip archive.")
    val plain = ByteArrayOutputStream().also { baos ->
      java.util.zip.ZipOutputStream(baos).use { zip ->
        zip.putNextEntry(java.util.zip.ZipEntry("dir/"))
        zip.closeEntry()
        zip.putNextEntry(java.util.zip.ZipEntry("dir/hello.txt"))
        zip.write("Hello".toByteArray())
        zip.closeEntry()
      }
    }.toByteArray()
    Assertions.assertEquals(ZipMode.STANDARD, ZipUtils.detectZipMode(plain.inputStream()))
    ZipMode.entries.filter { it.isEncrpyted && it != ZipMode.ENCRYPTED }.forEach { mode ->
      val encrypted = ByteArrayOutputStream().also {
        ZipUtils.encryptZipFile("hello.txt", "test123", "Hello".toByteArray().inputStream(), it, mode)
      }.toByteArray()
      Assertions.assertEquals(ZipMode.ENCRYPTED, ZipUtils.detectZipMode(encrypted.inputStream()), "$mode")
    }
  }

  private fun checkMethod(mode: ZipMode, zipFilename: String) {
    val istream = FileInputStream("build.gradle.kts")
    val zipFile = File(testDir, zipFilename)
    val outputStream = FileOutputStream(zipFile)
    outputStream.use {
      ZipUtils.encryptZipFile("build.gradle.kts", "test123", istream, it, mode)
    }
    val content = File("build.gradle.kts").readBytes()
    Assertions.assertTrue(ZipUtils.isEncrypted(FileInputStream(zipFile)))
    FileInputStream(zipFile).use {
      decryptZipFile("test123", it, "build.gradle.kts", content)
    }
    FileInputStream(zipFile).use {
      Assertions.assertTrue(ZipUtils.testDecryptZipFile("test123", it), "Test of decryption failed with correct password.")
      Assertions.assertFalse(ZipUtils.testDecryptZipFile("wrongPassword", it), "Test of decryption worked with incorrect password?!")
    }
  }

  private fun decryptZipFile(
    password: String,
    inputStream: InputStream,
    expectedFileName: String,
    expectedContent: ByteArray
  ) {
    var localFileHeader: LocalFileHeader?
    ZipInputStream(inputStream, password.toCharArray()).use { zipInputStream ->
      while (zipInputStream.nextEntry.also { localFileHeader = it } != null) {
        Assertions.assertEquals(expectedFileName, localFileHeader!!.fileName)
        val baos = ByteArrayOutputStream()
        baos.use { out ->
          zipInputStream.copyTo(out)
        }
        Assertions.assertArrayEquals(expectedContent, baos.toByteArray())
      }
    }
  }
}
