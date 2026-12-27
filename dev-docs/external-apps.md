# External apps

An app with a binary of its own (any language), which ProjectForge starts, supervises and passes through: its pages
below `/<id>/` of ProjectForge's origin, its users the users of ProjectForge, their roles in it given by groups of
ProjectForge. Module `projectforge-external-apps` (package `org.projectforge.externalapps`). An app needs no code in
ProjectForge: its jar on the class path carries a descriptor and the binaries, nothing else. Unlike an external plugin
([external-plugins.md](external-plugins.md)) it has no tables, REST endpoints or next pages in ProjectForge.

## The descriptor

`META-INF/projectforge/app.properties` in the jar of the app (one per jar), read at the start (`ExternalAppRegistry`):

```properties
# [a-z][a-z0-9]{1,30}, not a path of ProjectForge (rs, next, users..., ...): the pages /<id>/, the settings
# projectforge.app.<id>.*, the plugin id, the audience of the tokens, the data <base dir>/apps/<id>/.
id=myapp
# The plugin administration.
name=My App
description=What it does.
# Optional: a resource bundle of the jar; the title of the menu entry and of the tile of the system status.
i18n.bundle=MyAppI18nResources
title.key=myapp.menu
# The menu group (MenuItemDefId, MISC by default); the entry opens /<id>/ in a window of its own.
menu.group=MISC
# The roles of the app, each given to the members of a group of ProjectForge (comma separated).
roles=READER,WRITER,ADMIN
# Optional: the machine API (calls with an API key of the app), a path below /rsApiKey/, passed to /apikey/v1/ of the app;
# machine.public: paths below it the app answers to a GET without a key.
machine.prefix=/rsApiKey/myapp/
machine.public=scripts/install.sh
# The binaries in the jar: <binary>-<os>-<arch>.gz (linux or darwin, amd64 or arm64), <binary>-<os>-<arch>.sha256 and
# version.txt in the same directory.
binary=myapp/bin/myapp
```

## The changelog of an app

An app with releases of its own (the CVE-Pilot) keeps its changelog in its own repository and ships it in its jar,
`META-INF/projectforge/changelog.json` beside the descriptor, in the form of a product changelog of the platform
contract (section 17: releases newest first, entries for `public` and `tenant`, each with its `type`, the types of the
changelog of ProjectForge, each text in `en` and `de`, plain text; an entry may have `items`, one level of sub entries;
a release may have a `summary` and an `overview` by audience). Its rules are checked against a copy of the golden file
of the contract (`projectforge-application/src/test/resources/platform-contract/changelog.json`, `AppChangelogTest`;
replace it with a new version of the contract). `GenerateChangelogMain` (`bin/pfDev.sh release`, which builds
the external apps; by hand `./gradlew :projectforge-application:developmentMainForRelease --args="--import-app
<absolute path of changelog.json> --app-id <id> --app-name <name>"`) imports only what is `public` (the entries,
`summary.public`, `overview.public`) into `changelog/apps/<id>.json` (its `intro` is written by hand there), never the
`tenant` ones, and generates the page `/docs/<slug of the name>-changelog/` of the website (`site/_docs/`, German in
`site/_docs/de/`, linked from the changelog page), its releases built like those of ProjectForge: the summary shown (as
plain text), the overview and all changes collapsible, the changes grouped by type with their pills (a release without
summary and overview shows its changes at once). An older changelog than the one imported (a checkout behind, an old jar) is refused. A newer release of the app adds the fragment `changelog/unreleased/<yyyyMMdd>-<id>-release.json` (of the first
type of its public entries):
the next release of ProjectForge names the release of the app it contains. The changes of such an app are not
written as fragments of ProjectForge, only what concerns ProjectForge itself (e.g. its settings
`projectforge.app.<id>.*`, the host).

An invalid descriptor, a second one of the same id or the same `machine.prefix` is logged and left out. An app whose
settings (below) are invalid isn't run: its paths answer 404.

## Switching on

An app is a plugin of ProjectForge (`ExternalAppPlugin`, provided by `PluginProvider`): listed in the plugin
administration and switched on and off there (taking effect on a restart, as for every plugin), forced on by
`projectforge.plugins.ensure-active=<id>`, switched off as a feature by `projectforge.features.disabled=<id>` (its pages
answer 404 then, the API and the machine API included; it isn't run and has no tile on the system status). Its id is never the one of another plugin (the app is left out then). Apps aren't
run on the gateway.

## The settings of an installation

`application.properties` of ProjectForge, read at the start:

```properties
# managed (the binary of the jar, started by ProjectForge, default), external (an app run elsewhere, url), off.
projectforge.app.myapp.mode=managed
# managed: a binary of its own instead of the one of the jar (e.g. on a Mac).
projectforge.app.myapp.binary=
# external: its base url and the shared secret of the tokens (at least 32 bytes; managed: a new one at every start).
projectforge.app.myapp.url=
projectforge.app.myapp.tokenSecret=
# managed: seconds until it listens.
projectforge.app.myapp.startTimeoutSeconds=30
# The group of ProjectForge (by its name) of each role; a role without one: nobody.
projectforge.app.myapp.roles.READER=myapp-readers
projectforge.app.myapp.roles.WRITER=myapp-writers
# The machine API from these addresses or networks only (comma separated); empty: from everywhere.
projectforge.app.myapp.machine.allowedNetworks=10.8.0.0/16
```

The settings only the app needs (its database, its imports, ...) are in its own file, `<base dir>/apps/<id>/<id>.properties`
(owner only), which ProjectForge passes but never reads. Its format is the app's.

## The contract between the host and the app

**Start (managed mode).** The binary is unpacked into `<base dir>/apps/<id>/bin/<version>/` (owner only; its sha256
checked before every start) and started in its data dir with an environment built from scratch (`PATH`, `TZ`, `LANG`,
`LC_ALL` inherited, nothing else, no arguments):

| Variable | |
|---|---|
| `PROJECTFORGE_APP_LISTEN=127.0.0.1:0` | Listen on a free port of the loopback, then print `PROJECTFORGE_APP_LISTENING <host:port>` on stdout. |
| `PROJECTFORGE_APP_WATCH_STDIN=true` | End when stdin ends (ProjectForge holds it: no orphan, even after a kill -9). |
| `PROJECTFORGE_APP_TOKEN_SECRET` | The shared secret of this run: the key of the tokens (HS256), the key of the client tokens of the directory. |
| `PROJECTFORGE_APP_DIRECTORY_URL` | The directory of the users and groups (loopback, a port of its own). |
| `PROJECTFORGE_APP_DATA_DIR` | `<base dir>/apps/<id>/`, owner only: the data of the app. |
| `PROJECTFORGE_APP_CONFIG_FILE` | `<base dir>/apps/<id>/<id>.properties`, if it exists. |
| `PROJECTFORGE_APP_TRUSTED_PROXIES=127.0.0.1` | ProjectForge calls from the loopback, `X-Forwarded-For` its caller. |

stderr is the log of the app, `<base dir>/logs/apps/<id>.log` (rotated at 10 MB, one older file). Closing stdin ends it,
then SIGTERM, then a kill.

**Health.** `GET /healthz` (200 `{"status":"ok","version":"..."}` while alive) and `GET /readyz` (200 when ready, 503
`{"reason":"..."}` while not, e.g. `starting`), every 5 s. A crash or three failed checks in a row restart it (backoff
from 1 s up to 60 s); after ten failures in a row it is given up until ProjectForge restarts. The state is a tile of
the system status (`app-<id>`).

**The token of a call.** Every call for a user carries `Authorization: Bearer <JWT>`, HS256 with the secret, the claims
in this order: `iss` `projectforge`, `aud` the id of the app, `sub` the id of the user, `typ` `user` (`system` for a
call of ProjectForge itself, subject `system`, no roles), `iat`, `exp` (60 s), `jti`, `roles` (the names of the
descriptor whose group the user is a member of, sorted; left out if none) and `groups` (the ids of the user's groups,
positive, sorted, at most 1000; left out if none). Whether a role includes another is the app's to decide.

**The pages** `/<id>/...`: the first segment `api` (then `v1`) is the API, for the user logged in at ProjectForge only
(its session, stay-logged-in cookie and second factor), with the token; `assets` and every other path are pages (GET
and HEAD), passed without a token, a page without a login leading to the login of ProjectForge and back. A
state-changing call needs the header `X-App-Request: 1` and the same site (no CSRF on the session cookie). Not passed:
`auth`, `platform`, `apikey`, `healthz`, `readyz`. Only plain paths pass (letters, digits, `.`, `_`, `-`; nothing
encoded). What reaches the app: the method, the path without `/<id>`, the query, the body (JSON up to 1 MB, or an
upload of a plain media type with its length, up to 1 GB; not a form), `Accept`, the language of the user (`Accept-Language`),
`X-Request-Id`; never the cookies or other headers. What comes back: the status, the body (up to 64 MB) and the headers
`Content-Type`, `Content-Security-Policy`, `Cache-Control`, `Referrer-Policy`, `X-Frame-Options`,
`X-Content-Type-Options`, `Content-Disposition`, `Retry-After`, `Content-Language`, `Vary`. A 401 of the app (the token
refused), a redirect and a 5xx other than 503 become a 502 of ProjectForge; the refusals of ProjectForge itself are
`{"message": ..., "key": "externalApp.proxy.*"}`.

**The machine API** `<machine.prefix>**` to `/apikey/v1/**`: the key (`Authorization: Bearer <token>` or `X-Api-Key`,
of the form of a token only) passed, the app decides; the address of the caller as `X-Forwarded-For`; the body as it is,
its length given (a PUT, PATCH or DELETE not as a form: Spring reads a form before); the networks of `machine.allowedNetworks` checked first. Refusals of ProjectForge are plain text
(`<name>: <reason>`), the answers of the app pass with their status (JSON or text).

**The directory** `PROJECTFORGE_APP_DIRECTORY_URL` + `/directory/v1/`: `users/<id>` (with its groups),
`groups/<id>`, `groups/<id>/members`, `users/<id>/visible-groups[/<id>]`, `users/<id>/visible-users[/<id>]` (search
`q`, pages of `limit` up to 50 with `cursor`). GET only, with the header `Platform-Contract: 1.0` and a client token:
HS256 with the key `HMAC-SHA256(secret, "<id>-client")`, header `typ` `<id>-client+jwt`, `iss` and `sub` the id of the
app, `aud` `projectforge`, valid for at most 60 s, a `jti`, `contract_version` `1.x`.

The token, the client token and the answers of the directory are pinned by the golden files in
`projectforge-external-apps/src/test/resources/golden/` (copies of the contract of the first app).

## Core code calling an app

`ExternalAppHost.endpoint(id)` gives the base url and the tokens (`systemAuthorization()`, `authorization(userId,
roles, groups)`; the roles of a user by `ExternalAppHost.roles`) while the app is ready, null otherwise.
