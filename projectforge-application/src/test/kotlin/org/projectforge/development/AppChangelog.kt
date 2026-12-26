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

package org.projectforge.development

import org.projectforge.common.json.PfJsonMapper
import tools.jackson.core.JacksonException
import tools.jackson.core.StreamReadFeature
import tools.jackson.databind.JsonNode
import tools.jackson.databind.node.JsonNodeFactory
import tools.jackson.databind.node.ObjectNode
import java.io.File
import java.nio.charset.StandardCharsets
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Properties
import java.util.zip.ZipFile

/**
 * The changelogs of the external apps (`dev-docs/external-apps.md`), e.g. the CVE-Pilot: an app with releases of
 * its own keeps its changelog in its repository and ships it in its jar (`META-INF/projectforge/changelog.json`
 * beside `app.properties`), in the form of a changelog of a product of the platform contract (its section 17: the
 * releases newest first, each with its entries for the audiences `public` and `tenant`, every text in `en` and
 * `de`, plain text; an entry may have `items`, its sub entries).
 *
 * [importApp] takes only the `public` entries (in English and German) into `changelog/apps/<id>.json` of this
 * repository, never the `tenant` ones (they are for the logged in users of a tenant of the platform only); a hand
 * written `intro` there is kept. Run by [GenerateChangelogMain.main] for each jar of `pf.extraPluginJars` (so by
 * `bin/pfDev.sh release`, which builds the external apps) or by `--import-app <file> --app-id <id> --app-name <name>`.
 * A newer release of an app than the one imported before adds the fragment
 * `changelog/unreleased/<yyyyMMdd>-<id>-release.json` (replacing an older one of it), so the next release of
 * ProjectForge names the release of the app it contains, linked to its changelog. The changes of an app are not
 * written as fragments of ProjectForge (only what concerns ProjectForge itself, e.g. its settings of the app).
 *
 * [pages] generates the page of each app on the website, `site/_docs/<slug>-changelog.adoc` (the slug of its
 * name: `cve-pilot`) and the German one in `site/_docs/de/`. The texts of an app are plain text: they are written as
 * escaped HTML, never as AsciiDoc or Liquid.
 */
object AppChangelog {
  internal const val APPS_DIR = "changelog/apps"
  /** The start of the note of a generated page, so that only those are removed as stale. */
  internal const val GENERATED_MARK = "Generated from $APPS_DIR/"
  internal const val JAR_CHANGELOG = "META-INF/projectforge/changelog.json"
  internal const val JAR_APP_PROPERTIES = "META-INF/projectforge/app.properties"
  internal const val SITE_URL = "https://www.projectforge.org"
  private val ENCODING = StandardCharsets.UTF_8
  private val RELEASE_REGEX = Regex("""(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)""")
  private val ID_REGEX = Regex("""[a-z][a-z0-9]*""")
  /** The name of an app (`name` of its descriptor), used unescaped in front matter, headings, links and markdown. */
  private val NAME_REGEX = Regex("""[A-Za-z0-9][A-Za-z0-9 .-]{0,39}""")
  private val RELEASE_FIELDS = setOf("release", "date", "public", "tenant")
  private val ENTRY_LANGUAGES = listOf("en", "de")
  private const val MAX_RELEASES = 100
  private const val MAX_ENTRIES = 30
  private const val MAX_ITEMS = 15
  private const val MAX_TEXT = 500
  private val DAY = DateTimeFormatter.ofPattern("yyyyMMdd")
  private val TAG_REGEX = Regex("""[A-Za-z]{2,8}(-[A-Za-z0-9]{1,8})*""")
  private const val MAX_BYTES = 256 * 1024
  /** A member twice is refused, as by the contract (Jackson would take the last one). */
  private val STRICT_MAPPER = PfJsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build()
  private val SITE_LINK_REGEX = Regex("""(^|[\s(])(/[^\s\[]*)\[""", RegexOption.MULTILINE)

  /** A text in English and German, with its sub entries ([items], none for a sub entry itself). */
  internal class Entry(val en: String, val de: String, val items: List<Entry> = emptyList())

  internal class Release(val release: String, val date: String, val entries: List<Entry>)

  /** The imported changelog of an app, as in `changelog/apps/<id>.json`. */
  internal class Changelog(val newest: String, val releases: List<Release>)

  /**
   * The imported changelog of an app, as in `changelog/apps/<id>.json`: [newest] its newest release (also one without
   * public entries), [releases] those with public entries.
   */
  internal class App(val id: String, val name: String, val intro: JsonNode?, val newest: String, val releases: List<Release>) {
    val slug: String get() = slugOf(name)
  }

  internal fun slugOf(name: String): String = name.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')

  internal fun releaseAnchor(release: String) = "release-${release.replace('.', '-')}"

  internal fun pageUrl(app: App, german: Boolean) = "$SITE_URL${if (german) "/de" else ""}/docs/${app.slug}-changelog/"

  /**
   * The releases of the changelog [json] of an app with their `public` entries (only `en` and `de`, releases without
   * any left out), checked by the rules of the contract (section 17 and the sub entries); throws
   * [IllegalArgumentException] with every fault.
   */
  internal fun parse(json: String, where: String): Changelog {
    val errors = mutableListOf<String>()
    require(json.toByteArray(ENCODING).size <= MAX_BYTES) { "$where: more than 256 KiB." }
    val root = try {
      STRICT_MAPPER.readTree(json)
    } catch (ex: JacksonException) {
      throw IllegalArgumentException("$where: not JSON: ${ex.originalMessage}")
    }
    val releases = root?.get("releases")
    require(root != null && root.isObject && releases != null && releases.isArray) { "$where: no array 'releases'." }
    if (releases.size() !in 1..MAX_RELEASES) errors.add("$where: 1 to $MAX_RELEASES releases, got ${releases.size()}.")
    val result = mutableListOf<Release>()
    var newer: Pair<String, LocalDate?>? = null
    var newest: String? = null
    releases.forEachIndexed { index, node ->
      val at = "$where: releases[$index]"
      if (!node.isObject) {
        errors.add("$at: not an object.")
        return@forEachIndexed
      }
      node.propertyNames().asSequence().filter { it !in RELEASE_FIELDS }.forEach { errors.add("$at: unknown member '$it'.") }
      val release = node["release"]?.takeIf { it.isString }?.asString("")
      if (release == null || !RELEASE_REGEX.matches(release) || release.length > 32) {
        errors.add("$at: 'release' must be MAJOR.MINOR.PATCH.")
      }
      val date = node["date"]?.takeIf { it.isString }?.asString("")?.let {
        try {
          LocalDate.parse(it)
        } catch (_: DateTimeParseException) {
          null
        }
      }
      if (date == null) errors.add("$at: 'date' must be an ISO date (yyyy-MM-dd).")
      newer?.let { (newerRelease, newerDate) ->
        if (release != null && RELEASE_REGEX.matches(release) && RELEASE_REGEX.matches(newerRelease) &&
          compareReleases(release, newerRelease) >= 0
        ) {
          errors.add("$at: $release is not older than $newerRelease before it.")
        }
        if (date != null && newerDate != null && date.isAfter(newerDate)) {
          errors.add("$at: its date is after the date of $newerRelease before it.")
        }
      }
      newer = (release ?: "") to date
      if (index == 0) newest = release
      listOf("public", "tenant").forEach { audience ->
        node[audience]?.let { entriesNode ->
          val entries = entries(entriesNode, MAX_ENTRIES, "$at.$audience", errors, subEntries = true)
          if (audience == "public" && entries.isNotEmpty() && release != null && date != null) {
            result.add(Release(release, date.toString(), entries))
          }
        }
      }
    }
    require(errors.isEmpty()) { errors.joinToString("\n") }
    return Changelog(newest!!, result)
  }

  private fun entries(node: JsonNode, max: Int, where: String, errors: MutableList<String>, subEntries: Boolean): List<Entry> {
    if (!node.isArray) {
      errors.add("$where: not an array.")
      return emptyList()
    }
    if (node.size() !in 1..max) errors.add("$where: 1 to $max entries, got ${node.size()}.")
    return node.mapIndexedNotNull { index, entry ->
      val at = "$where[$index]"
      if (!entry.isObject) {
        errors.add("$at: not an object.")
        return@mapIndexedNotNull null
      }
      val languages = entry.propertyNames().asSequence().filter { it != "items" }.toList()
      // Another case of items is neither a language nor the items (the contract, section 17).
      languages.filter { it.equals("items", ignoreCase = true) }.forEach { errors.add("$at: '$it' is not 'items'.") }
      languages.filter { !it.equals("items", ignoreCase = true) && (it.length > 35 || !TAG_REGEX.matches(it)) }
        .forEach { errors.add("$at: '$it' is no language tag.") }
      if (languages.size > 10) errors.add("$at: at most 10 languages.")
      if (languages.map { it.lowercase() }.toSet().size != languages.size) errors.add("$at: a language twice.")
      languages.forEach { language -> text(entry[language], "$at.$language", errors) }
      val texts = ENTRY_LANGUAGES.map { language ->
        entry[language]?.takeIf { it.isString }?.asString("") ?: run {
          errors.add("$at: '$language' is missing.")
          ""
        }
      }
      val items = entry["items"]?.let {
        if (subEntries) entries(it, MAX_ITEMS, "$at.items", errors, subEntries = false)
        else emptyList<Entry>().also { errors.add("$at: a sub entry has no items.") }
      } ?: emptyList()
      Entry(texts[0], texts[1], items)
    }
  }

  private fun text(node: JsonNode?, where: String, errors: MutableList<String>) {
    if (node == null || !node.isString) {
      errors.add("$where: not a text.")
      return
    }
    val text = node.asString("")
    val length = text.codePointCount(0, text.length)
    if (length !in 1..MAX_TEXT) errors.add("$where: 1 to $MAX_TEXT characters, got $length.")
    // One line of plain text: no control character, no change of the direction (as the contract, its section 3.1).
    if (text.codePoints().anyMatch { Character.isISOControl(it) || Character.isSurrogate(it.toChar()) && it <= 0xFFFF || it in 0x2028..0x2029 || it in 0x202A..0x202E || it in 0x2066..0x2069 || it == 0xFFFD }) {
      errors.add("$where: control characters, line breaks and changes of the direction are not allowed.")
    }
  }

  /** Compares two releases `MAJOR.MINOR.PATCH` by Semantic Versioning, each number of any size. */
  internal fun compareReleases(a: String, b: String): Int {
    val x = a.split('.')
    val y = b.split('.')
    for (i in 0..2) {
      val c = compareValuesBy(x[i], y[i], { it.length }, { it })
      if (c != 0) return c
    }
    return 0
  }

  internal fun appFile(rootDir: File, id: String) = File(rootDir, "$APPS_DIR/$id.json")

  /** The imported apps of `changelog/apps/`, sorted by id. */
  internal fun readApps(rootDir: File): List<App> =
    File(rootDir, APPS_DIR).listFiles { file -> file.isFile && file.name.endsWith(".json") }.orEmpty()
      .sortedBy { it.name }.map { readApp(it) }

  internal fun readApp(file: File): App {
    val node = PfJsonMapper.plain.readTree(file.readText(ENCODING))
    val id = node["id"]?.asString("").orEmpty()
    require(ID_REGEX.matches(id) && file.name == "$id.json") { "${file.path}: 'id' must be the name of the file." }
    val name = node["name"]?.asString("").orEmpty()
    require(NAME_REGEX.matches(name)) { "${file.path}: 'name' must match $NAME_REGEX." }
    val intro = node["intro"]
    intro?.let {
      val errors = mutableListOf<String>()
      ENTRY_LANGUAGES.forEach { language ->
        val text = it[language]?.takeIf { value -> value.isString }?.asString("")
        if (text == null) errors.add("${file.path}: intro.$language is missing.")
        else GenerateChangelogMain.validateText(text, "${file.path}: intro.$language", errors)
      }
      require(errors.isEmpty()) { errors.joinToString("\n") }
    }
    // The other members of the top level (id, name, intro) are ignored by parse, as by the contract.
    val changelog = parse(file.readText(ENCODING), file.path)
    val newest = node["release"]?.asString("").orEmpty()
    require(RELEASE_REGEX.matches(newest) && compareReleases(newest, changelog.releases.firstOrNull()?.release ?: "0.0.0") >= 0) {
      "${file.path}: 'release' must be the newest release of the app."
    }
    return App(id, name, intro, newest, changelog.releases)
  }

  /**
   * Imports the changelog [json] of the app [id] ([name]): writes `changelog/apps/<id>.json` (only the `public`
   * entries, its `intro` kept) and, if its newest release is another one than before, the fragment naming it
   * (dated [today]). Returns the files written.
   */
  internal fun importApp(rootDir: File, id: String, name: String, json: String, today: LocalDate, where: String): List<File> {
    require(ID_REGEX.matches(id)) { "$where: the id '$id' of the app is invalid." }
    require(NAME_REGEX.matches(name)) { "$where: the name '$name' of the app $id must match $NAME_REGEX." }
    val changelog = parse(json, where)
    require(changelog.releases.isNotEmpty()) { "$where: no release with public entries." }
    val file = appFile(rootDir, id)
    val before = file.takeIf { it.isFile }?.let { readApp(it) }
    // An older changelog (a checkout behind, an old jar of build/external-plugins) never replaces a newer one.
    before?.let { old ->
      require(compareReleases(changelog.newest, old.newest) >= 0) {
        "$where: its newest release ${changelog.newest} is older than ${old.newest} imported before (an old jar or checkout?)."
      }
      val gone = old.releases.map { it.release } - changelog.releases.map { it.release }.toSet()
      require(gone.isEmpty()) { "$where: the releases ${gone.joinToString()} imported before are missing (an old jar or checkout?)." }
    }
    val app = App(id, name, before?.intro, changelog.newest, changelog.releases)
    val written = mutableListOf<File>()
    val content = appJson(app)
    if (!file.isFile || file.readText(ENCODING) != content) {
      file.parentFile.mkdirs()
      file.writeText(content, ENCODING)
      written.add(file)
    }
    if (before?.newest != app.newest) {
      val dir = File(rootDir, GenerateChangelogMain.FRAGMENTS_DIR)
      dir.listFiles { f -> f.isFile && f.name.matches(Regex("""\d{8}-$id-release\.json""")) }.orEmpty().forEach { it.delete() }
      dir.mkdirs()
      val fragment = File(dir, "${today.format(DAY)}-$id-release.json")
      fragment.writeText(fragmentJson(app), ENCODING)
      written.add(fragment)
    }
    return written
  }

  /** Imports the changelog of each jar of [jars] that has one, see [importApp]. */
  internal fun importJars(rootDir: File, jars: List<File>, today: LocalDate): List<File> =
    jars.flatMap { jar ->
      ZipFile(jar).use { zip ->
        val changelog = zip.getEntry(JAR_CHANGELOG) ?: return@flatMap emptyList()
        val propertiesEntry = requireNotNull(zip.getEntry(JAR_APP_PROPERTIES)) { "${jar.path}: $JAR_CHANGELOG without $JAR_APP_PROPERTIES." }
        val properties = Properties().also { p -> zip.getInputStream(propertiesEntry).reader(ENCODING).use { p.load(it) } }
        val json = zip.getInputStream(changelog).readBytes().toString(ENCODING)
        importApp(rootDir, properties.getProperty("id").orEmpty(), properties.getProperty("name").orEmpty(), json, today, "${jar.name}!/$JAR_CHANGELOG")
      }
    }

  internal fun appJson(app: App): String {
    val factory = JsonNodeFactory.instance
    val root = factory.objectNode()
    root.put(
      "_generated",
      "Imported by GenerateChangelogMain from the changelog of the app (only its public entries) — edit only 'intro'.",
    )
    root.put("id", app.id)
    root.put("name", app.name)
    root.put("release", app.newest)
    app.intro?.let { root.set("intro", it) }
    val releases = root.putArray("releases")
    app.releases.forEach { release ->
      val node = releases.addObject()
      node.put("release", release.release)
      node.put("date", release.date)
      val entries = node.putArray("public")
      release.entries.forEach { entryNode(entries.addObject(), it) }
    }
    return GenerateChangelogMain.sourceJson(root)
  }

  private fun entryNode(node: ObjectNode, entry: Entry) {
    node.put("en", entry.en)
    node.put("de", entry.de)
    if (entry.items.isNotEmpty()) {
      val items = node.putArray("items")
      entry.items.forEach { entryNode(items.addObject(), it) }
    }
  }

  /** The fragment naming the newest release of [app], linked to its entries (to the page, if it has no public ones). */
  internal fun fragmentJson(app: App): String {
    val release = app.newest
    val anchor = if (app.releases.first().release == release) "#${releaseAnchor(release)}" else ""
    val root = JsonNodeFactory.instance.objectNode()
    root.put("type", "improved")
    root.put("en", "**${app.name} $release**, see [its changelog](${pageUrl(app, false)}$anchor)")
    root.put("de", "**${app.name} $release**, siehe [den Changelog](${pageUrl(app, true)}$anchor)")
    return GenerateChangelogMain.sourceJson(root)
  }

  /** The pages of the website of the imported apps: path to content. */
  internal fun pages(rootDir: File): Map<String, String> {
    val result = linkedMapOf<String, String>()
    readApps(rootDir).forEach { app ->
      result["site/_docs/${app.slug}-changelog.adoc"] = page(app, german = false)
      result["site/_docs/de/${app.slug}-changelog.adoc"] = page(app, german = true)
    }
    return result
  }

  internal fun page(app: App, german: Boolean): String {
    val sb = StringBuilder()
    sb.appendLine("---")
    sb.appendLine("title: \"${app.name} – Changelog\"")
    sb.appendLine(
      "subtitle: \"${if (german) "Was mit jedem Release neu ist" else "What is new with each release"}\""
    )
    // The texts of the app are plain text, never Liquid.
    sb.appendLine("render_with_liquid: false")
    sb.appendLine("---")
    sb.appendLine("// $GENERATED_MARK${app.id}.json by GenerateChangelogMain — do not edit.")
    sb.appendLine(":toc:")
    sb.appendLine(":toclevels: 1")
    app.intro?.let {
      sb.appendLine()
      // A link to a page of the website ("/docs/…") is a link of AsciiDoc only with "link:".
      val intro = GenerateChangelogMain.blockToAdoc(it[if (german) "de" else "en"].asString(""))
      sb.appendLine(SITE_LINK_REGEX.replace(intro) { match -> "${match.groupValues[1]}link:${match.groupValues[2]}[" })
    }
    app.releases.forEach { release ->
      sb.appendLine()
      sb.appendLine("[[${releaseAnchor(release.release)}]]")
      sb.appendLine("== ${app.name} ${release.release}")
      sb.appendLine()
      sb.appendLine("[.changelog-source]")
      sb.appendLine("__${release.date}__")
      sb.appendLine()
      sb.appendLine("++++")
      sb.appendLine("<ul>")
      release.entries.forEach { entry ->
        val text = html(if (german) entry.de else entry.en)
        if (entry.items.isEmpty()) {
          sb.appendLine("<li>$text</li>")
        } else {
          sb.appendLine("<li>$text")
          sb.appendLine("<ul>")
          entry.items.forEach { sb.appendLine("<li>${html(if (german) it.de else it.en)}</li>") }
          sb.appendLine("</ul>")
          sb.appendLine("</li>")
        }
      }
      sb.appendLine("</ul>")
      sb.appendLine("++++")
    }
    return sb.toString()
  }

  /** [text] as HTML text: `&`, `<`, `>`, quotes and the braces of Liquid escaped. */
  internal fun html(text: String): String = buildString {
    text.forEach { c ->
      when (c) {
        '&' -> append("&amp;")
        '<' -> append("&lt;")
        '>' -> append("&gt;")
        '"' -> append("&quot;")
        '\'' -> append("&#39;")
        '{' -> append("&#123;")
        '}' -> append("&#125;")
        else -> append(c)
      }
    }
  }
}
