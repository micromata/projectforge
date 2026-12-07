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

import io.github.oshai.kotlinlogging.KotlinLogging
import org.projectforge.business.configuration.ConfigurationService
import org.projectforge.common.CanonicalFileUtils
import org.projectforge.rest.core.AccessChecked
import org.springframework.beans.factory.ObjectProvider
import org.springframework.core.io.ClassPathResource
import org.springframework.http.CacheControl
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController
import java.awt.Color
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO

private val log = KotlinLogging.logger {}

/**
 * Serves the icons at the root (browser tab, home screen, manifest.json): the icon of the installation
 * (`projectforge.faviconFile`), so that several installations can be told apart, else the bundled ones of
 * `static/`. A png is scaled to every size, an ico replaces `/favicon.ico` only.
 *
 * The urls stay those of the bundled files: the static export of projectforge-next links them without a version, and
 * an authenticating proxy in front of ProjectForge (as well as the gateway) lets exactly these paths through. A changed
 * icon is therefore shown once the browser's cache has expired ([MAX_AGE_HOURS]). The ETag is derived from the
 * content, so a revalidation never confirms an icon that is no longer served (not even an older file, or the bundled
 * one after the parameter was removed), as a Last-Modified would.
 */
@RestController
@AccessChecked("PUBLIC: serves only the configured or bundled icons")
class FaviconController(private val configurationServiceProvider: ObjectProvider<ConfigurationService>) {
    /** The configured file, read once per modification; only the current one is kept. */
    private class Source(val path: String, val lastModified: Long, val image: BufferedImage?, val ico: Icon?) {
        val scaled = ConcurrentHashMap<Int, Icon>()
    }

    @Volatile
    private var source: Source? = null

    private val bundled = ConcurrentHashMap<String, Icon>()

    /** The unusable state logged last (path and modification time), so it's logged once, not on every request. */
    @Volatile
    private var loggedUnusable: String? = null

    @GetMapping("/favicon.ico")
    fun faviconIco() = respond(icon("favicon.ico", FAVICON_SIZE, icoAllowed = true))

    @GetMapping("/favicon.png")
    fun faviconPng() = respond(icon("favicon.png", FAVICON_SIZE))

    @GetMapping("/apple-touch-icon.png")
    fun appleTouchIcon() = respond(icon("apple-touch-icon.png", APPLE_TOUCH_SIZE))

    @GetMapping("/apple-touch-icon-precomposed.png")
    fun appleTouchIconPrecomposed() = respond(icon("apple-touch-icon-precomposed.png", APPLE_TOUCH_SIZE))

    @GetMapping("/icon-192.png")
    fun icon192() = respond(icon("icon-192.png", 192))

    @GetMapping("/icon-512.png")
    fun icon512() = respond(icon("icon-512.png", 512))

    internal class Icon(val bytes: ByteArray, val mediaType: MediaType) {
        val eTag = "\"${Integer.toHexString(bytes.contentHashCode())}-${bytes.size}\""
    }

    /** The icon [name] of the installation, else the bundled one; null if neither exists. */
    internal fun icon(name: String, size: Int, icoAllowed: Boolean = false): Icon? {
        val configured = configurationServiceProvider.ifAvailable?.faviconFileObject
        if (configured != null) {
            customIcon(configured, size, icoAllowed)?.let { return it }
        }
        return bundledIcon(name)
    }

    private fun customIcon(file: File, size: Int, icoAllowed: Boolean): Icon? {
        val source = source(file) ?: return null
        source.ico?.let { return if (icoAllowed) it else null } // An ico can't be scaled: the png icons stay bundled.
        val image = source.image ?: return null
        // iOS fills the transparent parts of a home screen icon with black: the apple-touch icons get a white background.
        return source.scaled.computeIfAbsent(size) { Icon(scale(image, it, opaque = it == APPLE_TOUCH_SIZE), MediaType.IMAGE_PNG) }
    }

    /** The current [Source] of [file], read again once the file was modified (or another file is configured). */
    private fun source(file: File): Source? {
        val path = file.absolutePath
        val lastModified = file.lastModified() // 0 if missing.
        source?.takeIf { it.path == path && it.lastModified == lastModified }?.let { return it }
        synchronized(this) {
            source?.takeIf { it.path == path && it.lastModified == lastModified }?.let { return it }
            val loaded = load(file, lastModified)
            // A broken file isn't kept: read again on the next request, but logged only once.
            source = loaded
            return loaded
        }
    }

    private fun load(file: File, lastModified: Long): Source? {
        if (!file.isFile || !file.canRead()) {
            logUnusable(file, lastModified, "not found or not readable")
            return null
        }
        try {
            val source = if (file.name.endsWith(".ico", ignoreCase = true)) {
                Source(file.absolutePath, lastModified, null, Icon(file.readBytes(), ICO))
            } else {
                val image = ImageIO.read(file)
                if (image == null) {
                    logUnusable(file, lastModified, "no readable image (png expected, or ico for favicon.ico only)")
                    return null
                }
                Source(file.absolutePath, lastModified, image, null)
            }
            loggedUnusable = null
            return source
        } catch (ex: Exception) {
            logUnusable(file, lastModified, ex.message)
            return null
        }
    }

    /**
     * [image] as png of [size] x [size] (centered, margins if it isn't square): transparent, or white if [opaque].
     */
    private fun scale(image: BufferedImage, size: Int, opaque: Boolean = false): ByteArray {
        val factor = size.toDouble() / maxOf(image.width, image.height)
        val width = maxOf(1, Math.round(image.width * factor).toInt())
        val height = maxOf(1, Math.round(image.height * factor).toInt())
        val target = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
        val graphics = target.createGraphics()
        try {
            if (opaque) {
                graphics.color = Color.WHITE
                graphics.fillRect(0, 0, size, size)
            }
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
            graphics.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
            graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            graphics.drawImage(downscale(image, maxOf(width, height)), (size - width) / 2, (size - height) / 2, width, height, null)
        } finally {
            graphics.dispose()
        }
        return ByteArrayOutputStream().use {
            ImageIO.write(target, "png", it)
            it.toByteArray()
        }
    }

    /** Halves [image] until it's at most twice [size]: a single bicubic step from 512 to 32 px would look jagged. */
    private fun downscale(image: BufferedImage, size: Int): BufferedImage {
        var current = image
        while (maxOf(current.width, current.height) > 2 * size) {
            val next = BufferedImage(maxOf(1, current.width / 2), maxOf(1, current.height / 2), BufferedImage.TYPE_INT_ARGB)
            val graphics = next.createGraphics()
            try {
                graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
                graphics.drawImage(current, 0, 0, next.width, next.height, null)
            } finally {
                graphics.dispose()
            }
            current = next
        }
        return current
    }

    private fun bundledIcon(name: String): Icon? {
        bundled[name]?.let { return it }
        val resource = ClassPathResource("static/$name")
        if (!resource.exists()) {
            return null
        }
        val icon = Icon(resource.inputStream.use { it.readBytes() }, if (name.endsWith(".ico")) ICO else MediaType.IMAGE_PNG)
        bundled[name] = icon
        return icon
    }

    private fun logUnusable(file: File, lastModified: Long, reason: String?) {
        val key = "${file.absolutePath}|$lastModified"
        if (loggedUnusable != key) {
            loggedUnusable = key
            log.error { "Icon of projectforge.faviconFile not usable, using the bundled one: '${CanonicalFileUtils.absolutePath(file)}': $reason" }
        }
    }

    /** With the ETag, Spring answers a matching If-None-Match with 304 itself. */
    private fun respond(icon: Icon?): ResponseEntity<ByteArray> {
        if (icon == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).build()
        }
        return ResponseEntity.ok()
            .contentType(icon.mediaType)
            .cacheControl(CacheControl.maxAge(MAX_AGE_HOURS, TimeUnit.HOURS).cachePublic())
            .eTag(icon.eTag)
            .body(icon.bytes)
    }

    companion object {
        private const val FAVICON_SIZE = 32
        private const val APPLE_TOUCH_SIZE = 180

        /** As the `expire` filter of [WebXMLInitializer] for the other static images. */
        private const val MAX_AGE_HOURS = 2L

        private val ICO = MediaType.parseMediaType("image/x-icon")
    }
}
