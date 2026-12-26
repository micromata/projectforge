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

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.charset.StandardCharsets
import java.time.LocalDate
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** The changelogs of the external apps ([AppChangelog]): import, the rules of the contract, the pages. */
class AppChangelogTest {
  private val changelog = """
    {"releases": [
      {"release": "1.1.0", "date": "2026-12-28",
       "public": [{"en": "New <b>search</b> & {{ liquid }}", "de": "Neue Suche", "fr": "Recherche",
                   "items": [{"en": "Across all areas.", "de": "Über alle Bereiche."}]}],
       "tenant": [{"en": "TENANT ONLY", "de": "NUR MANDANT"}]},
      {"release": "1.0.10", "date": "2026-12-27", "tenant": [{"en": "TENANT ONLY", "de": "NUR MANDANT"}]},
      {"release": "1.0.0", "date": "2026-12-26", "public": [{"en": "First release.", "de": "Erstes Release."}]}
    ]}
  """.trimIndent()

  @Test
  fun importTakesThePublicEntriesOnly(@TempDir root: File) {
    val written = AppChangelog.importApp(root, "cvepilot", "CVE-Pilot", changelog, LocalDate.of(2026, 12, 28), "test")
    val json = AppChangelog.appFile(root, "cvepilot").readText(StandardCharsets.UTF_8)
    assertFalse(json.contains("TENANT") || json.contains("MANDANT") || json.contains("tenant"), json)
    assertFalse(json.contains("Recherche"), "only en and de")
    assertFalse(json.contains("1.0.10"), "a release without public entries is left out")
    val fragment = File(root, "changelog/unreleased/20261228-cvepilot-release.json")
    assertEquals(listOf(AppChangelog.appFile(root, "cvepilot"), fragment), written)
    assertTrue(fragment.readText().contains("docs/cve-pilot-changelog/#release-1-1-0"))
    // The fragment is a valid fragment of the changelog of ProjectForge.
    assertEquals(1, GenerateChangelogMain.readFragments(root).size)
  }

  @Test
  fun aNewReleaseReplacesTheFragmentAndKeepsTheIntro(@TempDir root: File) {
    val older = """{"releases": [{"release": "1.0.0", "date": "2026-12-26", "public": [{"en": "First.", "de": "Erstes."}]}]}"""
    AppChangelog.importApp(root, "cvepilot", "CVE-Pilot", older, LocalDate.of(2026, 12, 26), "test")
    val file = AppChangelog.appFile(root, "cvepilot")
    file.writeText(file.readText().replace("\"name\": \"CVE-Pilot\",", "\"name\": \"CVE-Pilot\",\n  \"intro\": {\"en\": \"See [docs](/docs/cve-pilot/).\", \"de\": \"Siehe [Doku](/de/docs/cve-pilot/).\"},"))
    // The same release again: no fragment.
    File(root, "changelog/unreleased/20261226-cvepilot-release.json").delete()
    AppChangelog.importApp(root, "cvepilot", "CVE-Pilot", older, LocalDate.of(2026, 12, 27), "test")
    assertTrue(File(root, "changelog/unreleased").listFiles().orEmpty().isEmpty())
    File(root, "changelog/unreleased/20261226-cvepilot-release.json").writeText("{}")
    AppChangelog.importApp(root, "cvepilot", "CVE-Pilot", changelog, LocalDate.of(2026, 12, 28), "test")
    assertEquals(listOf("20261228-cvepilot-release.json"), File(root, "changelog/unreleased").list()!!.toList())
    val app = AppChangelog.readApp(file)
    assertEquals("See [docs](/docs/cve-pilot/).", app.intro!!["en"].asString(""))
    assertTrue(AppChangelog.page(app, german = false).contains("See link:/docs/cve-pilot/[docs]."))
  }

  @Test
  fun importFromAJar(@TempDir root: File) {
    val jar = File(root, "app.jar")
    ZipOutputStream(jar.outputStream()).use { zip ->
      zip.putNextEntry(ZipEntry(AppChangelog.JAR_APP_PROPERTIES))
      zip.write("id=cvepilot\nname=CVE-Pilot\n".toByteArray())
      zip.putNextEntry(ZipEntry(AppChangelog.JAR_CHANGELOG))
      zip.write(changelog.toByteArray())
    }
    val other = File(root, "other.jar")
    ZipOutputStream(other.outputStream()).use { zip -> zip.putNextEntry(ZipEntry("a.txt")) }
    AppChangelog.importJars(root, listOf(jar, other), LocalDate.of(2026, 12, 28))
    assertEquals("1.1.0", AppChangelog.readApps(root).single().releases.first().release)
  }

  @Test
  fun theRulesOfTheContractAreChecked() {
    fun fails(json: String) = assertThrows<IllegalArgumentException> { AppChangelog.parse(json, "t") }
    fun release(release: String = "1.0.0", date: String = "2026-12-26", public: String = """[{"en": "a", "de": "b"}]""") =
      """{"release": "$release", "date": "$date", "public": $public}"""
    AppChangelog.parse("""{"releases": [${release()}]}""", "t")
    fails("""not json""")
    fails("""{"releases": []}""")
    fails("""{"releases": [${release(release = "1.0")}]}""")
    fails("""{"releases": [${release(release = "01.0.0")}]}""")
    // An invalid release before a valid one is a fault, not an exception of the comparison.
    fails("""{"releases": [${release(release = "1.0")}, ${release("1.0.0")}]}""")
    fails("""{"releases": [${release(date = "26.12.2026")}]}""")
    fails("""{"releases": [${release("1.0.0")}, ${release("1.0.0")}]}""")
    fails("""{"releases": [${release("1.0.9")}, ${release("1.0.10")}]}""")
    fails("""{"releases": [${release("1.0.10", "2026-12-25")}, ${release("1.0.9", "2026-12-26")}]}""")
    AppChangelog.parse("""{"releases": [${release("1.0.10")}, ${release("1.0.9")}]}""", "t")
    fails("""{"releases": [{"release": "1.0.0", "date": "2026-12-26", "internal": []}]}""")
    fails("""{"releases": [${release(public = "[]")}]}""")
    fails("""{"releases": [${release(public = """[{"en": "a"}]""")}]}""")
    fails("""{"releases": [${release(public = """[{"en": "a", "de": "line\nbreak"}]""")}]}""")
    fails("""{"releases": [${release(public = """[{"en": "${"x".repeat(501)}", "de": "b"}]""")}]}""")
    fails("""{"releases": [${release(public = """[{"en": "a", "de": "b", "items": []}]""")}]}""")
    fails("""{"releases": [${release(public = """[{"en": "a", "de": "b", "items": null}]""")}]}""")
    fails("""{"releases": [${release(public = """[{"en": "a", "de": "b", "items": [{"en": "c", "de": "d", "items": [{"en": "e", "de": "f"}]}]}]""")}]}""")
    val sixteen = (1..16).joinToString(",") { """{"en": "c$it", "de": "d$it"}""" }
    fails("""{"releases": [${release(public = """[{"en": "a", "de": "b", "items": [$sixteen]}]""")}]}""")
    assertTrue(AppChangelog.compareReleases("10.0.0", "9.99.99") > 0)
    // Another case of items, as a language or as a list, in an entry or an item.
    fails("""{"releases": [${release(public = """[{"en": "a", "de": "b", "Items": "x"}]""")}]}""")
    fails("""{"releases": [${release(public = """[{"en": "a", "de": "b", "ITEMS": [{"en": "c", "de": "d"}]}]""")}]}""")
    fails("""{"releases": [${release(public = """[{"en": "a", "de": "b", "items": [{"en": "c", "de": "d", "Items": "x"}]}]""")}]}""")
    // A member twice, a language that is no tag, a lone surrogate.
    fails("""{"releases": [${release(public = """[{"en": "a", "en": "b", "de": "c"}]""")}]}""")
    fails("""{"releases": [${release(public = """[{"en": "a", "de": "b", "items": [{"en": "c", "de": "d"}], "items": [{"en": "e", "de": "f"}]}]""")}]}""")
    fails("""{"releases": [${release(public = """[{"en": "a", "de": "b", "x_y": "c"}]""")}]}""")
    fails("""{"releases": [${release(public = """[{"en": "a\ud800", "de": "b"}]""")}]}""")
    // More than 256 KiB (padded with spaces, as the golden file of the contract).
    fails("""{"releases": [${release()}]}""".padEnd(256 * 1024 + 1))
    // As the contract: a text of spaces is a text, a further language with a valid tag is allowed.
    AppChangelog.parse("""{"releases": [${release(public = """[{"en": " ", "de": "b", "fr-CH": "c"}]""")}]}""", "t")
  }

  @Test
  fun anOlderChangelogIsRefused(@TempDir root: File) {
    AppChangelog.importApp(root, "cvepilot", "CVE-Pilot", changelog, LocalDate.of(2026, 12, 28), "test")
    val older = """{"releases": [{"release": "1.0.0", "date": "2026-12-26", "public": [{"en": "First.", "de": "Erstes."}]}]}"""
    assertThrows<IllegalArgumentException> {
      AppChangelog.importApp(root, "cvepilot", "CVE-Pilot", older, LocalDate.of(2026, 12, 29), "test")
    }
    // A release imported before missing (its public entries gone) is refused as well.
    val without = """{"releases": [{"release": "1.1.0", "date": "2026-12-28", "public": [{"en": "a", "de": "b"}]}]}"""
    assertThrows<IllegalArgumentException> {
      AppChangelog.importApp(root, "cvepilot", "CVE-Pilot", without, LocalDate.of(2026, 12, 29), "test")
    }
  }

  @Test
  fun theNewestReleaseIsNamedAlsoWithoutPublicEntries(@TempDir root: File) {
    AppChangelog.importApp(root, "cvepilot", "CVE-Pilot", changelog, LocalDate.of(2026, 12, 28), "test")
    val newer = changelog.replace("""{"release": "1.1.0",""", """{"release": "1.2.0", "date": "2026-12-29", "tenant": [{"en": "T", "de": "M"}]}, {"release": "1.1.0",""")
    AppChangelog.importApp(root, "cvepilot", "CVE-Pilot", newer, LocalDate.of(2026, 12, 29), "test")
    val fragment = File(root, "changelog/unreleased/20261229-cvepilot-release.json").readText()
    assertTrue(fragment.contains("**CVE-Pilot 1.2.0**"), fragment)
    assertTrue(fragment.contains("/docs/cve-pilot-changelog/)"), "no anchor of a release not on the page: $fragment")
    assertEquals("1.2.0", AppChangelog.readApp(AppChangelog.appFile(root, "cvepilot")).newest)
  }

  @Test
  fun theNameOfTheAppIsChecked(@TempDir root: File) {
    listOf("", "CVE\"Pilot", "A]b", "{{x}}", "<b>").forEach { name ->
      assertThrows<IllegalArgumentException>(name) {
        AppChangelog.importApp(root, "cvepilot", name, changelog, LocalDate.of(2026, 12, 28), "test")
      }
    }
  }

  @Test
  fun aStaleGeneratedPageIsRemovedOnly(@TempDir root: File) {
    val docs = File(root, "site/_docs").also { it.mkdirs() }
    File(docs, "old-changelog.adoc").writeText("---\n---\n// ${AppChangelog.GENERATED_MARK}old.json by GenerateChangelogMain\n")
    File(docs, "written-changelog.adoc").writeText("---\n---\nBy hand.\n")
    assertEquals(listOf("old-changelog.adoc"), GenerateChangelogMain.staleFiles(root, emptySet()).map { it.name })
  }

  @Test
  fun thePageEscapesThePlainTexts(@TempDir root: File) {
    AppChangelog.importApp(root, "cvepilot", "CVE-Pilot", changelog, LocalDate.of(2026, 12, 28), "test")
    val pages = AppChangelog.pages(root)
    assertEquals(setOf("site/_docs/cve-pilot-changelog.adoc", "site/_docs/de/cve-pilot-changelog.adoc"), pages.keys)
    val page = pages.getValue("site/_docs/cve-pilot-changelog.adoc")
    assertTrue(page.contains("<li>New &lt;b&gt;search&lt;/b&gt; &amp; &#123;&#123; liquid &#125;&#125;\n<ul>\n<li>Across all areas.</li>"), page)
    assertTrue(page.contains("[[release-1-1-0]]\n== CVE-Pilot 1.1.0"))
    assertTrue(page.contains("render_with_liquid: false"))
    assertTrue(pages.getValue("site/_docs/de/cve-pilot-changelog.adoc").contains("<li>Über alle Bereiche.</li>"))
  }
}
