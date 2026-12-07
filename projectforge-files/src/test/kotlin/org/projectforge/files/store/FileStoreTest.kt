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

package org.projectforge.files.store

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.projectforge.common.MaxFileSizeExceeded
import org.projectforge.common.ZipMode
import org.projectforge.common.ZipUtils
import org.projectforge.files.FileInfo
import org.projectforge.files.FileObject
import org.projectforge.files.FileSizeChecker
import org.projectforge.files.FileSizeStandardChecker
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.*
import java.util.zip.GZIPInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.sql.DataSource
import kotlin.random.Random

class FileStoreTest {
    @TempDir
    lateinit var tempDir: File

    private lateinit var fileStore: FileStore

    private lateinit var fsDir: File

    @BeforeEach
    fun setUp() {
        fileStore = FileStore(dataSource)
        fsDir = File(tempDir, "datatransfer")
        fileStore.registerFileSystemPath(DATATRANSFER_PATH, fsDir)
    }

    @AfterEach
    fun tearDown() {
        // While the temp dir of the test still exists:
        fileStore.internalClearForJunitTestCases()
        Assertions.assertTrue(fileStore.getStatistics().all { it.count == 0L }, "All files should be deleted.")
    }

    @Test
    fun `store, retrieve, change and delete a compressed file in the data base`() {
        val content = "Hello world! ".repeat(10_000).toByteArray()
        val file = store("/ProjectForge/org.projectforge.fibu.RechnungDO/42", "attachments", "invoice.txt", content)
        Assertions.assertEquals(20, file.fileId!!.length)
        Assertions.assertTrue(file.fileId!!.all { it in 'a'..'z' })
        Assertions.assertEquals(sha256(content), file.checksum)
        Assertions.assertEquals(content.size.toLong(), file.size)

        val dbStats = fileStore.getStatistics().first { it.storage == StorageType.DB }
        Assertions.assertEquals(1, dbStats.count)
        Assertions.assertEquals(content.size.toLong(), dbStats.size)
        Assertions.assertTrue(dbStats.storedSize < content.size / 10, "Content should be gzipped.")

        // Only the concatenation of parent node path and rel path matters (as in the JCR):
        val retrieved = FileObject("org.projectforge.fibu.RechnungDO", "42/attachments", fileId = file.fileId)
        Assertions.assertTrue(fileStore.retrieveFile(retrieved))
        Assertions.assertArrayEquals(content, retrieved.content)
        Assertions.assertEquals("invoice.txt", retrieved.fileName)
        Assertions.assertEquals("kai", retrieved.createdByUser)

        Assertions.assertNotNull(fileStore.getFileInfo(file.parentNodePath, file.relPath, fileName = "invoice.txt"))
        Assertions.assertNull(fileStore.getFileInfo(file.parentNodePath, file.relPath, fileName = "unknown.txt"))
        Assertions.assertNull(fileStore.getFileInfos(file.parentNodePath, "unknown"))
        Assertions.assertEquals(1, fileStore.getFileInfos(file.parentNodePath, file.relPath)!!.size)

        val changed = fileStore.changeFileInfo(file, "fin", newFileName = "renamed.txt", newDescription = "Description")!!
        Assertions.assertEquals("renamed.txt", changed.fileName)
        Assertions.assertEquals("Description", changed.description)
        Assertions.assertEquals("fin", changed.lastUpdateByUser)
        fileStore.getFileInfo(file.parentNodePath, file.relPath, file.fileId)!!.let { reread ->
            Assertions.assertEquals("renamed.txt", reread.fileName, "change must be committed")
            Assertions.assertEquals("Description", reread.description)
        }
        Assertions.assertEquals(sha256(content), fileStore.checksum(file))

        Assertions.assertTrue(fileStore.deleteFile(file))
        Assertions.assertFalse(fileStore.exists(file))
        Assertions.assertFalse(fileStore.deleteFile(file))
        Assertions.assertEquals(0, fileStore.getStatistics().first { it.storage == StorageType.DB }.count)
    }

    @Test
    fun `big uncompressed file is split into chunks`() {
        val content = Random(42).nextBytes(2 * DbBlobStore.CHUNK_SIZE + 1000)
        val file = store("org.projectforge.fibu.RechnungDO/42", "attachments", "scan.pdf", content)
        val stats = fileStore.getStatistics().first { it.storage == StorageType.DB }
        Assertions.assertEquals(content.size.toLong(), stats.storedSize, "PDF shouldn't be compressed.")
        fileStore.retrieveFileInputStream(file)!!.use {
            Assertions.assertArrayEquals(content, it.readBytes())
        }
    }

    @Test
    fun `encrypted file needs the password`() {
        val content = "Top secret ".repeat(1000).toByteArray()
        val file = fileObject("org.projectforge.fibu.RechnungDO/42", "attachments", "secret.txt")
        fileStore.storeFile(file, content.inputStream(), FileSizeStandardChecker(1_000_000), "kai", password = "password")
        Assertions.assertTrue(file.aesEncrypted == true)

        val withoutPassword = FileObject(file.parentNodePath, file.relPath, fileId = file.fileId)
        Assertions.assertTrue(fileStore.retrieveFile(withoutPassword))
        Assertions.assertNull(withoutPassword.content)
        val wrongPassword = FileObject(file.parentNodePath, file.relPath, fileId = file.fileId)
        Assertions.assertTrue(fileStore.retrieveFile(wrongPassword, "wrong"))
        Assertions.assertNull(wrongPassword.content)
        val withPassword = FileObject(file.parentNodePath, file.relPath, fileId = file.fileId)
        Assertions.assertTrue(fileStore.retrieveFile(withPassword, "password"))
        Assertions.assertArrayEquals(content, withPassword.content)
    }

    @Test
    fun `too big files are rejected while streaming`() {
        val file = fileObject("org.projectforge.fibu.RechnungDO/42", "attachments", "big.txt")
        Assertions.assertThrows(MaxFileSizeExceeded::class.java) {
            fileStore.storeFile(file, ByteArray(1000).inputStream(), FileSizeStandardChecker(100))
        }
        Assertions.assertNull(fileStore.getFileInfos(file.parentNodePath, file.relPath))
        val fsFile = fileObject("$DATATRANSFER_PATH/1", "attachments", "big.txt")
        Assertions.assertThrows(MaxFileSizeExceeded::class.java) {
            fileStore.storeFile(fsFile, ByteArray(1000).inputStream(), FileSizeStandardChecker(100))
        }
        Assertions.assertNull(fileStore.getFileInfos(fsFile.parentNodePath, fsFile.relPath))
        Assertions.assertTrue(fsDir.walkTopDown().none { it.isFile }, "No temp file should be left.")
    }

    @Test
    fun `checker without fixed limit checks after streaming`() {
        // As the DataTransferFileSizeChecker: the limit is the free capacity of the area given as data.
        val checker = object : FileSizeChecker {
            override fun checkSize(file: FileInfo, data: Any?, displayUserMessage: Boolean) {
                checkSize(file, data as Long, null, displayUserMessage)
            }

            override val maxFileSize: Long
                get() = throw IllegalArgumentException("No fixed limit.")
        }
        val file = fileObject("$DATATRANSFER_PATH/1", "attachments", "a.txt")
        fileStore.storeFile(file, ByteArray(1000).inputStream(), checker, data = 1000L)
        Assertions.assertTrue(fileStore.exists(file))
        val tooBig = fileObject("$DATATRANSFER_PATH/1", "attachments", "b.txt")
        Assertions.assertThrows(MaxFileSizeExceeded::class.java) {
            fileStore.storeFile(tooBig, ByteArray(1001).inputStream(), checker, data = 1000L)
        }
        Assertions.assertEquals(1, fileStore.getFileInfos(tooBig.parentNodePath, tooBig.relPath)!!.size)
    }

    @Test
    fun `files of registered paths are stored in the file system`() {
        val content = "DataTransfer".repeat(100).toByteArray()
        val file1 = store("$DATATRANSFER_PATH/1", "attachments", "a.txt", content)
        val file2 = store("$DATATRANSFER_PATH/1", "attachments", "b.txt", content)
        val file3 = store("$DATATRANSFER_PATH/2", "attachments", "c.txt", content)
        Assertions.assertTrue(fileStore.isFileSystemPath("/ProjectForge/$DATATRANSFER_PATH/1"))
        Assertions.assertFalse(fileStore.isFileSystemPath("org.projectforge.fibu.RechnungDO"))
        val diskFile = File(fsDir, "1/attachments/${file1.fileId}")
        Assertions.assertTrue(diskFile.length() < content.size / 10, "File system content should be gzipped.")
        Assertions.assertArrayEquals(content, GZIPInputStream(diskFile.inputStream()).use { it.readBytes() })
        Assertions.assertFalse(fileStore.fileSystemEncrypted)
        Assertions.assertEquals(setOf("1", "2"), fileStore.getChildNames(DATATRANSFER_PATH))

        val retrieved = FileObject(file2.parentNodePath, file2.relPath, fileId = file2.fileId)
        Assertions.assertTrue(fileStore.retrieveFile(retrieved))
        Assertions.assertArrayEquals(content, retrieved.content)

        val deleted = fileStore.deleteAllFilesBelow("$DATATRANSFER_PATH/1")
        Assertions.assertEquals(setOf(file1.fileId, file2.fileId), deleted.map { it.fileId }.toSet())
        Assertions.assertFalse(File(fsDir, "1").exists(), "Empty directories should be removed.")
        Assertions.assertEquals(setOf("2"), fileStore.getChildNames(DATATRANSFER_PATH))
        Assertions.assertTrue(fileStore.exists(file3))
    }

    @Test
    fun `files of the file system storage are encrypted, if a key is given`() {
        val content = "DataTransfer secret".repeat(1000).toByteArray()
        val plain = store("$DATATRANSFER_PATH/1", "attachments", "plain.txt", content)

        val encryptingStore = createFileStore(KEY)
        Assertions.assertTrue(encryptingStore.fileSystemEncrypted)
        val compressed = store("$DATATRANSFER_PATH/1", "attachments", "a.txt", content, encryptingStore)
        val random = Random(42).nextBytes(DbBlobStore.CHUNK_SIZE + 4711)
        val uncompressed = store("$DATATRANSFER_PATH/1", "attachments", "b.zip", random, encryptingStore)
        // Files of the data base aren't affected:
        val dbFile = store("org.projectforge.fibu.RechnungDO/42", "attachments", "invoice.txt", content, encryptingStore)

        val compressedDiskFile = File(fsDir, "1/attachments/${compressed.fileId}")
        val compressedBytes = compressedDiskFile.readBytes()
        Assertions.assertEquals("PFE1", String(compressedBytes, 0, 4))
        Assertions.assertTrue(compressedBytes.size < content.size / 10, "Content should be gzipped before encryption.")
        val uncompressedBytes = File(fsDir, "1/attachments/${uncompressed.fileId}").readBytes()
        Assertions.assertEquals(random.size + FileSystemCipher.headerLength, uncompressedBytes.size)
        Assertions.assertFalse(
            uncompressedBytes.copyOfRange(FileSystemCipher.headerLength, uncompressedBytes.size).contentEquals(random),
            "Content shouldn't be stored in plain text.",
        )
        Assertions.assertEquals(sha256(random), uncompressed.checksum, "Checksum of the plain content.")
        Assertions.assertEquals(random.size.toLong(), uncompressed.size)

        // All files are readable by the store with the key, the plain file of former times too:
        listOf(plain to content, compressed to content, uncompressed to random, dbFile to content).forEach { (file, expected) ->
            encryptingStore.retrieveFileInputStream(file)!!.use {
                Assertions.assertArrayEquals(expected, it.readBytes(), "${file.fileName}")
            }
        }
        var errors = 0
        encryptingStore.checkSanity { if (it.error != null) errors++ }
        Assertions.assertEquals(0, errors)

        // Without the key or with another key, encrypted files can't be read:
        Assertions.assertThrows(IllegalStateException::class.java) {
            fileStore.retrieveFileInputStream(compressed)
        }
        val otherKeyErrors = mutableSetOf<String>()
        createFileStore("another key").checkSanity { result ->
            result.error?.let { otherKeyErrors.add(result.fileObject.fileId!!) }
        }
        Assertions.assertEquals(setOf(compressed.fileId, uncompressed.fileId), otherKeyErrors)

        // The key is checked on start (registration of the path) by reading the newest encrypted file:
        Assertions.assertTrue(encryptingStore.checkFileSystemEncryptionKey(DATATRANSFER_PATH))
        Assertions.assertFalse(fileStore.checkFileSystemEncryptionKey(DATATRANSFER_PATH), "No key given.")
        Assertions.assertFalse(createFileStore("another key").checkFileSystemEncryptionKey(DATATRANSFER_PATH))
        Assertions.assertTrue(encryptingStore.checkFileSystemEncryptionKey("org.projectforge.unknown"), "No files.")
    }

    @Test
    fun `sanity check detects modified and missing files`() {
        val content = "Sanity".repeat(100).toByteArray()
        store("org.projectforge.fibu.RechnungDO/42", "attachments", "ok.txt", content)
        val modified = store("$DATATRANSFER_PATH/1", "attachments", "modified.txt", content)
        val missing = store("$DATATRANSFER_PATH/1", "attachments", "missing.txt", content)
        File(fsDir, "1/attachments/${modified.fileId}").writeText("Modified")
        File(fsDir, "1/attachments/${missing.fileId}").delete()

        val errors = mutableMapOf<String, String>()
        var count = 0
        fileStore.checkSanity { result ->
            count++
            result.error?.let { errors[result.fileObject.fileId!!] = it }
        }
        Assertions.assertEquals(3, count)
        Assertions.assertEquals(setOf(modified.fileId, missing.fileId), errors.keys)
    }

    @Test
    fun `sanity check backfills the zip mode of zip files`() {
        val plainZip = ByteArrayOutputStream().also { baos ->
            ZipOutputStream(baos).use { zip ->
                zip.putNextEntry(ZipEntry("hello.txt"))
                zip.write("Hello world!".toByteArray())
                zip.closeEntry()
            }
        }.toByteArray()
        val encryptedZip = ByteArrayOutputStream().also { baos ->
            ZipUtils.encryptZipFile("hello.txt", "test123", "Hello world!".toByteArray().inputStream(), baos)
        }.toByteArray()
        val parent = "org.projectforge.fibu.RechnungDO/42"
        val plain = store(parent, "attachments", "plain.zip", plainZip)
        val encrypted = store(parent, "attachments", "encrypted.ZIP", encryptedZip)
        val text = store(parent, "attachments", "text.txt", "Hello".toByteArray())
        val noZip = store(parent, "attachments", "scan.zip", "%PDF-1.7 no zip archive".toByteArray())
        val passwordProtected = fileObject(parent, "attachments", "password.zip")
        fileStore.storeFile(passwordProtected, plainZip.inputStream(), FileSizeStandardChecker(10_000_000), "kai", password = "secret")
        val withZipMode = fileObject(parent, "attachments", "withZipMode.zip")
        fileStore.storeFile(withZipMode, plainZip.inputStream(), FileSizeStandardChecker(10_000_000), "kai")
        fileStore.changeFileInfo(withZipMode, "kai", newZipMode = ZipMode.ENCRYPTED_AES256)
        val lastUpdate = fileStore.getFileInfo(parent, "attachments", fileId = plain.fileId)!!.lastUpdate

        var errors = 0
        fileStore.checkSanity { if (it.error != null) errors++ }
        Assertions.assertEquals(0, errors)

        fun zipMode(file: FileObject) = fileStore.getFileInfo(parent, "attachments", fileId = file.fileId)!!.zipMode
        Assertions.assertEquals(ZipMode.STANDARD, zipMode(plain))
        Assertions.assertEquals(ZipMode.ENCRYPTED, zipMode(encrypted))
        Assertions.assertNull(zipMode(text), "No zip file.")
        Assertions.assertNull(zipMode(noZip), "Named .zip, but no zip archive.")
        Assertions.assertNull(zipMode(passwordProtected), "Content can't be read without the password.")
        Assertions.assertEquals(ZipMode.ENCRYPTED_AES256, zipMode(withZipMode), "An existing zip mode is kept.")
        Assertions.assertEquals(
            lastUpdate,
            fileStore.getFileInfo(parent, "attachments", fileId = plain.fileId)!!.lastUpdate,
            "The backfill doesn't change the last update.",
        )
    }

    private fun store(
        parentNodePath: String,
        relPath: String,
        fileName: String,
        content: ByteArray,
        store: FileStore = fileStore,
    ): FileObject {
        val file = fileObject(parentNodePath, relPath, fileName)
        store.storeFile(file, content.inputStream(), FileSizeStandardChecker(10_000_000), "kai")
        return file
    }

    private fun createFileStore(key: String): FileStore {
        return FileStore(dataSource, fileSystemCipher = FileSystemCipher.create(key)).also {
            it.registerFileSystemPath(DATATRANSFER_PATH, fsDir)
        }
    }

    private fun fileObject(parentNodePath: String, relPath: String, fileName: String): FileObject {
        return FileObject(parentNodePath, relPath).also { it.fileName = fileName }
    }

    private fun sha256(content: ByteArray): String {
        return "SHA256: " + MessageDigest.getInstance("SHA-256").digest(content).joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val DATATRANSFER_PATH = "org.projectforge.plugins.datatransfer"
        private const val KEY = "Some long random key of the installation"

        private val dataSource: DataSource
            get() = FileStoreTestDataSource.dataSource
    }
}
