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

package org.projectforge.config

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.projectforge.business.configuration.ConfigurationService
import org.springframework.beans.factory.ObjectProvider
import org.springframework.core.io.ClassPathResource
import org.springframework.http.MediaType
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.File
import javax.imageio.ImageIO

class FaviconControllerTest {
    @TempDir
    lateinit var dir: File

    @Test
    fun `without a configured icon the bundled ones are served`() {
        val controller = controller(null)
        listOf("favicon.ico", "favicon.png", "apple-touch-icon.png", "icon-192.png", "icon-512.png").forEach {
            assertArrayEquals(bundled(it), controller.icon(it, 32, icoAllowed = it.endsWith(".ico"))!!.bytes, it)
        }
    }

    @Test
    fun `a png is scaled to every size`() {
        val file = File(dir, "favicon.png")
        ImageIO.write(BufferedImage(512, 512, BufferedImage.TYPE_INT_ARGB).also {
            it.createGraphics().apply { color = Color.RED; fillRect(0, 0, 512, 512); dispose() }
        }, "png", file)
        val controller = controller(file)
        val favicon = controller.icon("favicon.ico", 32, icoAllowed = true)!!
        assertEquals(MediaType.IMAGE_PNG, favicon.mediaType)
        assertEquals(32, image(favicon.bytes).width)
        assertEquals(Color.RED.rgb, image(favicon.bytes).getRGB(16, 16))
        assertEquals(192, image(controller.icon("icon-192.png", 192)!!.bytes).height)
    }

    @Test
    fun `the etag follows the content, a modified file is read again`() {
        val file = File(dir, "favicon.png")
        writePng(file, Color.RED)
        val controller = controller(file)
        val red = controller.icon("icon-192.png", 192)!!
        assertNotEquals(controller(null).icon("icon-192.png", 192)!!.eTag, red.eTag, "Bundled and own icon differ.")
        writePng(file, Color.GREEN)
        file.setLastModified(file.lastModified() - 60_000) // Even an older file is served (and gets another etag).
        val green = controller.icon("icon-192.png", 192)!!
        assertEquals(Color.GREEN.rgb, image(green.bytes).getRGB(96, 96))
        assertNotEquals(red.eTag, green.eTag)
    }

    @Test
    fun `the home screen icon of ios gets a white background, the others stay transparent`() {
        val file = File(dir, "wide.png")
        ImageIO.write(BufferedImage(200, 100, BufferedImage.TYPE_INT_ARGB), "png", file) // Fully transparent.
        val controller = controller(file)
        assertEquals(Color.WHITE.rgb, image(controller.icon("apple-touch-icon.png", 180)!!.bytes).getRGB(5, 5))
        assertEquals(0, image(controller.icon("icon-192.png", 192)!!.bytes).getRGB(5, 5) ushr 24)
    }

    @Test
    fun `a missing file falls back to the bundled icon`() {
        assertArrayEquals(bundled("icon-512.png"), controller(File(dir, "missing.png")).icon("icon-512.png", 512)!!.bytes)
    }

    @Test
    fun `a non square png is centered`() {
        val file = File(dir, "wide.png")
        ImageIO.write(BufferedImage(200, 100, BufferedImage.TYPE_INT_ARGB).also {
            it.createGraphics().apply { color = Color.BLUE; fillRect(0, 0, 200, 100); dispose() }
        }, "png", file)
        val icon = image(controller(file).icon("icon-192.png", 192)!!.bytes)
        assertEquals(192, icon.width)
        assertEquals(192, icon.height)
        assertEquals(0, icon.getRGB(96, 5) ushr 24, "Transparent margin above.")
        assertEquals(Color.BLUE.rgb, icon.getRGB(96, 96))
    }

    @Test
    fun `an ico replaces favicon_ico only`() {
        val file = File(dir, "own.ico")
        file.writeBytes(byteArrayOf(0, 0, 1, 0, 42))
        val controller = controller(file)
        assertArrayEquals(file.readBytes(), controller.icon("favicon.ico", 32, icoAllowed = true)!!.bytes)
        assertArrayEquals(bundled("icon-512.png"), controller.icon("icon-512.png", 512)!!.bytes)
    }

    @Test
    fun `an unusable file falls back to the bundled icon`() {
        val broken = File(dir, "broken.png").also { it.writeText("no image") }
        assertArrayEquals(bundled("favicon.png"), controller(broken).icon("favicon.png", 32)!!.bytes)
    }

    private fun controller(file: File?): FaviconController {
        val configurationService = mock<ConfigurationService> {
            on { faviconFileObject } doReturn file
        }
        val provider = mock<ObjectProvider<ConfigurationService>> {
            on { ifAvailable } doReturn configurationService
        }
        return FaviconController(provider)
    }

    private fun writePng(file: File, color: Color) {
        ImageIO.write(BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB).also {
            it.createGraphics().apply { this.color = color; fillRect(0, 0, 64, 64); dispose() }
        }, "png", file)
    }

    private fun bundled(name: String) = ClassPathResource("static/$name").inputStream.use { it.readBytes() }

    private fun image(bytes: ByteArray) = ImageIO.read(ByteArrayInputStream(bytes))
}
