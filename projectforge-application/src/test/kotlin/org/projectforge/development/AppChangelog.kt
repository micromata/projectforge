/////////////////////////////////////////////////////////////////////////////
//
// Project ProjectForge Community Edition
//         www.projectforge.org
//
// Copyright (C) 2001-2027 Micromata GmbH, Germany (www.micromata.com)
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
import org.yaml.snakeyaml.Yaml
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
 * releases newest first, each with its entries for the audiences `public` and `tenant`, each entry of a [type] of
 * [GenerateChangelogMain.TYPES], every text in `en` and `de`, plain text; an entry may have `items`, its sub entries;
 * a release may have a `summary` and an `overview`, their texts by audience as well).
 *
 * [importApp] takes only what is `public` (the entries, `summary.public` and `overview.public`, in English and German)
 * into `changelog/apps/<id>.json` of this repository, never the `tenant` ones (they are for the logged in users of a tenant of the platform only); a hand
 * written `intro` there is kept. Run by [GenerateChangelogMain.main] for each jar of `pf.extraPluginJars` (so by
 * `bin/pfDev.sh release`, which builds the external apps) or by `--import-app <file> --app-id <id> --app-name <name>`.
 * A newer release of an app than the one imported before adds the fragment
 * `changelog/unreleased/<yyyyMMdd>-<id>-release.json` (replacing an older one of it), so the next release of
 * ProjectForge names the release of the app it contains, linked to its changelog. The changes of an app are not
 * written as fragments of ProjectForge (only what concerns ProjectForge itself, e.g. its settings of the app).
 *
 * [pages] generates the page of each app on the website, `site/_docs/<slug>-changelog.adoc` (the slug of its
 * name: `cve-pilot`) and the German one in `site/_docs/de/`, its releases as those of `changelog-major-*.adoc`: the
 * summary shown, the overview and all changes (grouped by type, each group with its pill) collapsible; a release
 * without summary and overview shows its changes at once (as the contract recommends). The texts of an app are plain
 * text: they are written as escaped HTML, never as AsciiDoc or Liquid (the page is rendered without Liquid, so the
 * pills are written as HTML of `site/_data/tags.yml`, not by `tag.html`).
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
  private val RELEASE_FIELDS = setOf("release", "date", "summary", "overview", "public", "tenant")
  private val AUDIENCES = listOf("public", "tenant")
  private val ENTRY_LANGUAGES = listOf("en", "de")
  private const val MAX_RELEASES = 100
  private const val MAX_ENTRIES = 30
  private const val MAX_ITEMS = 15
  private const val MAX_SUMMARY = 10
  private const val MAX_OVERVIEW = 15
  private const val MAX_TEXT = 500
  private val DAY = DateTimeFormatter.ofPattern("yyyyMMdd")
  private val TAG_REGEX = Regex("""[A-Za-z]{2,8}(-[A-Za-z0-9]{1,8})*""")
  private const val MAX_BYTES = 256 * 1024
  /** A member twice is refused, as by the contract (Jackson would take the last one). */
  private val STRICT_MAPPER = PfJsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build()
  private val SITE_LINK_REGEX = Regex("""(^|[\s(])(/[^\s\[]*)\[""", RegexOption.MULTILINE)

  /** A text in English and German. */
  internal open class Text(val en: String, val de: String) {
    fun of(german: Boolean) = if (german) de else en
  }

  /** An entry: its [type] (one of [GenerateChangelogMain.TYPES]) and its sub entries ([items], without a type). */
  internal class Entry(val type: String, en: String, de: String, val items: List<Text> = emptyList()) : Text(en, de)

  /** A release with what is public of it: its summary, overview and entries. */
  internal class Release(
    val release: String,
    val date: String,
    val entries: List<Entry>,
    val summary: List<Text> = emptyList(),
    val overview: List<Text> = emptyList(),
  ) {
    val isEmpty: Boolean get() = entries.isEmpty() && summary.isEmpty() && overview.isEmpty()
  }

  /** The imported changelog of an app, as in `changelog/apps/<id>.json`. */
  internal class Changelog(val newest: String, val releases: List<Release>)

  /**
   * The imported changelog of an app, as in `changelog/apps/<id>.json`: [newest] its newest release (also one without
   * anything public), [releases] those with public entries, summary or overview.
   */
  internal class App(val id: String, val name: String, val intro: JsonNode?, val newest: String, val releases: List<Release>) {
    val slug: String get() = slugOf(name)
  }

  internal fun slugOf(name: String): String = name.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')

  internal fun releaseAnchor(release: String) = "release-${release.replace('.', '-')}"

  internal fun pageUrl(app: App, german: Boolean) = "$SITE_URL${if (german) "/de" else ""}/docs/${app.slug}-changelog/"

  /**
   * The releases of the changelog [json] of an app with what is `public` of them (entries, summary and overview, only
   * `en` and `de`; releases without any of it left out), checked by the rules of the contract (section 17); throws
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
      val summary = byAudience(node, "summary", MAX_SUMMARY, at, errors)
      val overview = byAudience(node, "overview", MAX_OVERVIEW, at, errors)
      val entries = AUDIENCES.associateWith { audience ->
        node[audience]?.let { entries(it, "$at.$audience", errors) }.orEmpty()
      }
      if (release != null && date != null) {
        Release(release, date.toString(), entries.getValue("public"), summary["public"].orEmpty(), overview["public"].orEmpty())
          .takeUnless { it.isEmpty }?.let { result.add(it) }
      }
    }
    require(errors.isEmpty()) { errors.joinToString("\n") }
    return Changelog(newest!!, result)
  }

  /**
   * The `summary` or `overview` ([field]) of a release: an object of the audiences (at least one), each a list of 1 to
   * [max] texts, by audience.
   */
  private fun byAudience(release: JsonNode, field: String, max: Int, where: String, errors: MutableList<String>): Map<String, List<Text>> {
    val node = release[field] ?: return emptyMap()
    val at = "$where.$field"
    if (!node.isObject) {
      errors.add("$at: not an object.")
      return emptyMap()
    }
    node.propertyNames().asSequence().filter { it !in AUDIENCES }.forEach { errors.add("$at: unknown audience '$it'.") }
    if (AUDIENCES.none { node.has(it) }) errors.add("$at: no audience.")
    return AUDIENCES.filter { node.has(it) }.associateWith { audience ->
      val list = node[audience]
      val atAudience = "$at.$audience"
      if (!list.isArray) {
        errors.add("$atAudience: not an array.")
        return@associateWith emptyList()
      }
      if (list.size() !in 1..max) errors.add("$atAudience: 1 to $max texts, got ${list.size()}.")
      list.mapIndexedNotNull { index, text -> texts(text, "$atAudience[$index]", errors, nonLanguages = emptySet()) }
    }
  }

  /** The entries of an audience: 1 to [MAX_ENTRIES], each with its type and its items. */
  private fun entries(node: JsonNode, where: String, errors: MutableList<String>): List<Entry> {
    if (!node.isArray) {
      errors.add("$where: not an array.")
      return emptyList()
    }
    if (node.size() !in 1..MAX_ENTRIES) errors.add("$where: 1 to $MAX_ENTRIES entries, got ${node.size()}.")
    return node.mapIndexedNotNull { index, entry ->
      val at = "$where[$index]"
      val text = texts(entry, at, errors, nonLanguages = setOf("type", "items")) ?: return@mapIndexedNotNull null
      val type = entry["type"]?.takeIf { it.isString }?.asString("")
      if (type == null || type !in GenerateChangelogMain.TYPES) {
        errors.add("$at: 'type' must be one of ${GenerateChangelogMain.TYPES}.")
      }
      val items = entry["items"]?.let { items(it, "$at.items", errors) }.orEmpty()
      Entry(type.orEmpty(), text.en, text.de, items)
    }
  }

  /** The sub entries of an entry: 1 to [MAX_ITEMS] texts, without a type or items of their own. */
  private fun items(node: JsonNode, where: String, errors: MutableList<String>): List<Text> {
    if (!node.isArray) {
      errors.add("$where: not an array.")
      return emptyList()
    }
    if (node.size() !in 1..MAX_ITEMS) errors.add("$where: 1 to $MAX_ITEMS items, got ${node.size()}.")
    return node.mapIndexedNotNull { index, item -> texts(item, "$where[$index]", errors, nonLanguages = emptySet()) }
  }

  /**
   * A text by language (an entry, an item, a text of a summary or an overview): `en` and `de` required, at most 10
   * languages, each by the rules of [text]. [nonLanguages] are its members that are no language (`type` and `items`
   * of an entry); `type` or `items` otherwise, or another case of them, is refused.
   */
  private fun texts(node: JsonNode, where: String, errors: MutableList<String>, nonLanguages: Set<String>): Text? {
    if (!node.isObject) {
      errors.add("$where: not an object.")
      return null
    }
    val members = node.propertyNames().asSequence().filter { it !in nonLanguages }.toList()
    val reserved = members.filter { it.equals("type", ignoreCase = true) || it.equals("items", ignoreCase = true) }
    // Another case of type or items is neither a language nor the member itself (the contract, section 17).
    reserved.forEach { errors.add("$where: '$it' is not allowed here.") }
    val languages = members - reserved.toSet()
    languages.filter { it.length > 35 || !TAG_REGEX.matches(it) }.forEach { errors.add("$where: '$it' is no language tag.") }
    if (languages.size > 10) errors.add("$where: at most 10 languages.")
    if (languages.map { it.lowercase() }.toSet().size != languages.size) errors.add("$where: a language twice.")
    languages.forEach { language -> text(node[language], "$where.$language", errors) }
    val texts = ENTRY_LANGUAGES.map { language ->
      node[language]?.takeIf { it.isString }?.asString("") ?: run {
        errors.add("$where: '$language' is missing.")
        ""
      }
    }
    return Text(texts[0], texts[1])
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
    require(changelog.releases.isNotEmpty()) { "$where: no release with public entries, summary or overview." }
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
      listOf("summary" to release.summary, "overview" to release.overview).filter { it.second.isNotEmpty() }
        .forEach { (field, texts) ->
          val list = node.putObject(field).putArray("public")
          texts.forEach { textNode(list.addObject(), it) }
        }
      if (release.entries.isNotEmpty()) {
        val entries = node.putArray("public")
        release.entries.forEach { entry ->
          val entryNode = entries.addObject()
          entryNode.put("type", entry.type)
          textNode(entryNode, entry)
          if (entry.items.isNotEmpty()) {
            val items = entryNode.putArray("items")
            entry.items.forEach { textNode(items.addObject(), it) }
          }
        }
      }
    }
    return GenerateChangelogMain.sourceJson(root)
  }

  private fun textNode(node: ObjectNode, text: Text) {
    node.put("en", text.en)
    node.put("de", text.de)
  }

  /**
   * The fragment naming the newest release of [app], linked to its entries (to the page, if it has nothing public).
   * Its type is the first of [GenerateChangelogMain.TYPES] of the public entries of the release (`improved` without).
   */
  internal fun fragmentJson(app: App): String {
    val release = app.newest
    val newest = app.releases.first().takeIf { it.release == release }
    val anchor = if (newest != null) "#${releaseAnchor(release)}" else ""
    val type = GenerateChangelogMain.TYPES.firstOrNull { type -> newest?.entries?.any { it.type == type } == true } ?: "improved"
    val root = JsonNodeFactory.instance.objectNode()
    root.put("type", type)
    root.put("en", "**${app.name} $release**, see [its changelog](${pageUrl(app, false)}$anchor)")
    root.put("de", "**${app.name} $release**, siehe [den Changelog](${pageUrl(app, true)}$anchor)")
    return GenerateChangelogMain.sourceJson(root)
  }

  /** The pages of the website of the imported apps: path to content. */
  internal fun pages(rootDir: File): Map<String, String> {
    val result = linkedMapOf<String, String>()
    val tags = Tags.read(rootDir)
    readApps(rootDir).forEach { app ->
      result["site/_docs/${app.slug}-changelog.adoc"] = page(app, german = false, tags)
      result["site/_docs/de/${app.slug}-changelog.adoc"] = page(app, german = true, tags)
    }
    return result
  }

  /**
   * The pills of the types as `site/_includes/tag.html` renders them (the page has no Liquid): the color of
   * `site/_data/tags.yml`, the text of it or of `site/_data/de/tags.yml`.
   */
  internal class Tags(private val colors: Map<String, String>, private val texts: Map<String, String>, private val textsDe: Map<String, String>) {
    fun pill(type: String, german: Boolean): String {
      val text = (if (german) textsDe[type] else null) ?: texts[type] ?: type
      return "<span class=\"pf-tag\" style=\"background-color: ${html(colors[type].orEmpty())}\">${html(text)}</span>"
    }

    companion object {
      private val COLOR_REGEX = Regex("""#[0-9a-fA-F]{3,8}""")

      fun read(rootDir: File): Tags {
        fun load(path: String): Map<String, Map<String, Any?>> {
          val file = File(rootDir, path)
          if (!file.isFile) return emptyMap()
          @Suppress("UNCHECKED_CAST")
          return (Yaml().load<Any?>(file.readText(ENCODING)) as? Map<String, Map<String, Any?>>).orEmpty()
        }
        val en = load("site/_data/tags.yml")
        val de = load("site/_data/de/tags.yml")
        val colors = en.mapValues { it.value["color"]?.toString().orEmpty() }
        colors.filterValues { !COLOR_REGEX.matches(it) }.keys.forEach { type ->
          throw IllegalArgumentException("site/_data/tags.yml: the color of '$type' is no color.")
        }
        return Tags(colors, en.mapValues { it.value["text"]?.toString().orEmpty() }, de.mapValues { it.value["text"]?.toString().orEmpty() })
      }
    }
  }

  internal fun page(app: App, german: Boolean, tags: Tags): String {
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
    val language = if (german) GenerateChangelogMain.SITE_DE else GenerateChangelogMain.SITE_EN
    app.releases.forEach { release ->
      sb.appendLine()
      sb.appendLine("[[${releaseAnchor(release.release)}]]")
      sb.appendLine("== ${app.name} ${release.release}")
      sb.appendLine()
      sb.appendLine("[.changelog-source]")
      sb.appendLine("__${release.date}__")
      // The summary is plain text, shown as it is (without the bold keywords of the summaries of ProjectForge).
      if (release.summary.isNotEmpty()) {
        sb.appendLine()
        htmlList(sb, release.summary.map { html(it.of(german)) })
      }
      if (release.overview.isNotEmpty()) {
        collapsible(sb, language.overview) { htmlList(sb, release.overview.map { html(it.of(german)) }) }
      }
      if (release.entries.isNotEmpty()) {
        val sections: () -> Unit = {
          GenerateChangelogMain.TYPES.forEach { type ->
            val entries = release.entries.filter { it.type == type }
            if (entries.isEmpty()) return@forEach
            sb.appendLine()
            sb.appendLine("++++")
            sb.appendLine(tags.pill(type, german))
            sb.appendLine("<ul>")
            entries.forEach { entry ->
              val text = html(entry.of(german))
              if (entry.items.isEmpty()) {
                sb.appendLine("<li>$text</li>")
              } else {
                sb.appendLine("<li>$text")
                sb.appendLine("<ul>")
                entry.items.forEach { sb.appendLine("<li>${html(it.of(german))}</li>") }
                sb.appendLine("</ul>")
                sb.appendLine("</li>")
              }
            }
            sb.appendLine("</ul>")
            sb.appendLine("++++")
          }
        }
        // As the contract recommends: a release without summary and overview shows its changes at once.
        if (release.summary.isEmpty() && release.overview.isEmpty()) sections()
        else collapsible(sb, language.allChanges) { sections() }
      }
    }
    return sb.toString()
  }

  /** A collapsible block of [title] (as the releases of `changelog-major-*.adoc`), its content by [content]. */
  private fun collapsible(sb: StringBuilder, title: String, content: () -> Unit) {
    sb.appendLine()
    sb.appendLine(".$title")
    sb.appendLine("[%collapsible]")
    sb.appendLine("====")
    content()
    sb.appendLine("====")
  }

  /** A list of HTML [items] (escaped already) as a passthrough block. */
  private fun htmlList(sb: StringBuilder, items: List<String>) {
    sb.appendLine("++++")
    sb.appendLine("<ul>")
    items.forEach { sb.appendLine("<li>$it</li>") }
    sb.appendLine("</ul>")
    sb.appendLine("++++")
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
