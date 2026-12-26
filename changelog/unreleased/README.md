# Unreleased changelog entries

One file per change, so that branches working on the same release don't conflict in
`changelog.json`/`changelog.de.json`. The name is `yyyyMMdd-<slug>.json` (the date orders the entries,
the slug is lower case words joined by `-`), the text follows the rules of `changelog.json` (English,
published — no names of persons, customers or internal teams) and comes with its German translation.

An item:

```json
{
  "type": "added",
  "en": "Project list: columns for the last time sheet and the last order date.",
  "de": "Projektliste: Spalten für die letzte Zeitbuchung und das letzte Auftragsdatum."
}
```

A group (one level of sub items):

```json
{
  "type": "changed",
  "en": "Order book",
  "de": "Auftragsbuch",
  "items": [{ "en": "Faster list.", "de": "Schnellere Liste." }]
}
```

`type` is one of the section types of `changelog.json` (`added`, `improved`, `changed`, `fixed`, …).

A change of the mobile app starts with the marker `{app} ` (in both languages), shown as a badge "App"
on the changelog pages; don't write "App: …" (the generator refuses it):

```json
{
  "type": "added",
  "en": "{app} The changelog opens from the \"more\" menu.",
  "de": "{app} Der Changelog öffnet sich über das „Mehr“-Menü."
}
```
## Changes of the app: `app/`

The app reaches the users with its own releases in the store, not with the server. A change that takes effect only
with a new app version goes into `changelog/unreleased/app/` (same file format, every text, in a group every item,
starts with `{app} `). A server release leaves these files there; `/next/changelog` shows them as "Not yet
released" too. Once the app version is in the store, `bin/pfDev.sh app-release <version>` moves them here with an
entry "Version <version> of the app is available in the App Store", and the next server release publishes them.

A change of the app that a current server brings to the app already in the store (a setting of the server, a page in
its WebView) goes here directly, with `{app} ` as well.

## The levels of a release: `release.json`

On the website and on `/next/changelog` a release shows three levels: the `summary` (keywords and
important bug fixes, always shown), the `overview` (one line per topic, opens with a click) and all
changes (its sections, from the files above). Summary and overview are written at release time, for the
whole release, in `release.json` here (optionally also its `title` and `intro`):

```json
{
  "summary": {
    "en": ["**Order book** migrated", "Faster invoice list"],
    "de": ["**Auftragsbuch** migriert", "Schnellere Rechnungsliste"]
  },
  "overview": {
    "en": ["Order book: new list and edit page with mass update.", "Invoice list: loads in a second."],
    "de": ["Auftragsbuch: neue Liste und Bearbeitungsseite mit Massenänderung.", "Rechnungsliste: lädt in einer Sekunde."]
  }
}
```

A summary entry is inline text (2–6 short entries), an overview entry follows the rules of an item;
English and German have the same number of entries. `bin/pfDev.sh release` needs both for the release.

## Validation and release

`bin/pfDev.sh gen` validates the entries and shows them on `/next/changelog` as "Not yet released".
`bin/pfDev.sh release X.Y.Z` moves them into the release entry on top of `changelog.json` and
`changelog.de.json` (it needs `id`, `version`, `date`, `title` and `tag`, in `changelog.de.json` the `title`; sections of
its own are optional) and deletes the files, `release.json` included. `bin/pfDev.sh changelog-fold [id]` does the same by hand, e.g. for a
snapshot entry.

The changes of an external app with a changelog of its own (the CVE-Pilot) are not written here but in its
repository; `<yyyyMMdd>-<id>-release.json` (e.g. `cvepilot`) is added by the import of its changelog and names the
release of the app the next release of ProjectForge contains (`dev-docs/external-apps.md`).
