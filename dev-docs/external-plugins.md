# External plugins

A plugin whose backend is developed in a repository of its own, while its next pages and texts stay here. The
release jar (and so the Docker image) contains it as a binary. First (and so far only) one: the CVE-Pilot (formerly CVE-Radar: the display name, the next route `cvepilot` and the
docs anchors changed, the technical names did not: plugin id, tables, settings and package stay `cveradar`/`Cvr*`;
since it is an external app (`external-apps.md`, the app id `cvepilot`) the old `next/cveradar/**` links answer 404).

## How it works

- **Declared by the plugin, not known to the core:** its next pages by REST category (`AbstractPlugin.nextPages`) and the former names of
  its section (`renamedNextSections`) join `PageRoutes` when the plugin is initialized, the redirects of old links in
  `OrphanedLinkFilter` follow; its settings are documented in its jar (below); its frontend is loaded at runtime
  ([plugin-frontend.md](next/plugin-frontend.md)).
- **Nothing registered here:** the core has no list of such plugins. The generators tell the entities of an external plugin
  by its jar (`pf.extraPlugins`): `gen` writes the field metadata of this repository's entities only, and
  `generatePluginMetadata` (gradle task of `projectforge-application`, `-Ppf.metadata.out=<dir>`, `-Ppf.metadata.check=true`
  to verify) writes the metadata of the plugin's entities for its frontend (`bin/pf.sh metadata` in the plugin repository).
- **Binary into the build:** `-Ppf.extraPlugins=<jar or directory>[,...]` (or the environment variable
  `PF_EXTRA_PLUGINS`) adds the jars to the runtime classpath of `projectforge-application`: boot jar
  (`BOOT-INF/lib`), `bootRun` and the generators. The plugin is found by the `ServiceLoader` as every other one
  (`META-INF/services/org.projectforge.plugins.core.AbstractPlugin`); its own libraries, if any, come as further jars.
- **Pinned binary:** the release pins the jar in `plugins-bin/<name>.properties` (`version`, `url`, `sha256`); the jar
  is a GitHub release asset of its own (`plugin-<name>-X.Y.Z`, never delete it). `downloadPinnedPlugins`
  (`projectforge-application/build.gradle.kts`) downloads it, checks the hash and `bootJar` takes it into
  `BOOT-INF/lib`, so a community build from the sources has the plugin without the plugin repository. The pin
  applies to the boot jar only: `bootRun`, the tests and the generators use `pf.extraPlugins` (a jar of the last release
  might not fit a newer snapshot), which also wins over a pin of the same jar name.
- **Build info:** the plugin build writes `META-INF/projectforge/plugin-build-<id>.properties` into its jar (version, git branch
  and commit, commit time, dirty flag); the startup banner (`PluginBuildInfo`) lists it per plugin. The "build date" is the
  commit time, not the wall clock, so that the jar stays byte-identical for the same commit (pin reuse). A jar without the
  file (older plugin) is listed as "no build info".
- **Without the plugin** (no pin, e.g. before the first release with one):
  - `FeaturePathIndex` blocks its next routes: 404 on loading, `FeatureGuard` while navigating, no menu entry anyway.
  - `GenerateNextFieldMetadataTest` keeps its `lib/metadata/<prefix>*.generated.ts`, no orphans.
- **Menu:** entries go below a core group (`menuCreator.register(MenuItemDefId.MISC, …)`), or into a top-level group of
  the plugin's own: `menuCreator.registerTopLevel(MenuItemDef("CVE_PILOT", "<i18n key>"), after = null)` returns the
  group, its entries follow with `register("CVE_PILOT", …)` (each with its own access check). Without `after` (or with
  an unknown id) the group goes to the end, before `MISC`; `after = "REPORTING"` places it behind that group. Everything
  registered in `initialize()` belongs to the plugin (`PluginAdminService` runs it inside `MenuCreator.registeringPlugin`):
  hidden while the plugin isn't active and by `projectforge.features.disabled=<plugin id>` (or `=<group id>`). A group
  without visible entries isn't shown (`Menu.postProcess`), the next menu renders any group the backend sends.
- **Texts** stay in this repository (resource bundle of the plugin module), so `gen` exports them to next as before.
- **Integration settings** (timeouts, size limits) of the plugin: `IntegrationConfig.registerBuiltin`, called by the
  plugin; the `projectforge.plugin.<id>.*` keys are documented by the plugin itself, in
  `META-INF/projectforge/plugin-application.properties` of its jar (own `### Group`, same format as `application.properties`);
  `PropertiesMetadata` appends the files of all plugins on the class path (unknown keys would be flagged as obsolete). Spring
  doesn't read them: the defaults are those of the plugin's `@ConfigurationProperties` class.
- **Flyway:** the plugin migrates with its own history table (`t_flyway_<id>_schema_version`), the scripts live in
  its repository; versioning as in CLAUDE.md.

## The plugin repository

- This repository as git submodule `projectforge/`, pinned by the release to its tag; composite build
  (`includeBuild`, ProjectForge's `buildSrc` as plugin build `pf-build-logic`, because `buildSrc` is a reserved build
  name; the version catalog from `projectforge/gradle/libs.versions.toml`). Core modules are used as
  `org.projectforge:<module>`. The texts (resource bundle) are in the plugin itself.
- `-PpfCoreDir=<worktree>` builds against a local worktree instead of the submodule.
- Artifact `plugin/build/libs/projectforge-plugin-cveradar-<version>.jar`, the version is the one of ProjectForge.
- `bin/pf.sh <pfDev.sh command>` there builds the jar and runs this repository's `pfDev.sh` with it
  (`PF_EXTRA_PLUGINS`), e.g. `run 1`, or `metadata` (writes the field metadata of the plugin's entities into the plugin's frontend with
  `generatePluginMetadata`; `gen` here writes the metadata of this repository only).

## Development and release

- Pages, texts and changelog entries (`changelog/unreleased/`, the feature is shipped) of a plugin change are made
  here, its backend in its repository; one change may need commits in both. An external app with a changelog of its
  own (the CVE-Pilot) writes its changes there instead, see [external-apps.md](external-apps.md#the-changelog-of-an-app).
- **Test build** with a jar of your own (not yet released, no GitHub asset): `bin/pfDev.sh bootjar <path>.jar` (or
  `PF_EXTRA_PLUGINS`, or `bin/pf.sh bootjar` in the plugin repository, which builds the jar first). The boot jar is
  built without tests and its path printed; the jar replaces the pin of the same plugin, whatever its version.
- **Develop from here:** with the plugin checkout listed in `PF_EXTERNAL_PLUGINS` or `~/.config/projectforge/external-plugins`,
  `bin/pfDev.sh run <n>` and `bootjar` build its jar against this checkout (`-PpfCoreDir=<this checkout>`), copy it
  to `build/external-plugins/` (a later gradle run in the plugin repository can't replace it under a running server) and
  set `PF_EXTRA_PLUGINS`. So the core is always the one you work in. `PF_EXTRA_PLUGINS` set explicitly wins,
  `PF_NO_EXTERNAL_PLUGINS=1` skips it: a dev slot then runs without the plugin (its pages are switched off).
  `bin/pfDev.sh gen` doesn't build it: its output doesn't depend on the plugin (the field metadata excludes its entities,
  its classes have no keys of `i18nKeys.json`); with `PF_EXTRA_PLUGINS` set it is on the class path as before.
  `release` builds it anyway (to pin it) and runs the generators with it.
  A slot created by `setup <n>`/`renew <n>` has `projectforge.plugins.ensure-active=cvepilot` (the external app of the jar) and
  the groups of its roles (`projectforge.app.cvepilot.roles.*`), so the app is active as soon as its jar is there; add these
  lines to a slot made earlier. The same setup makes `e2e-full-access` a reader, writer and security officer
  of the plugin (`projectforge.development.e2e-accounts.groups.<role>`, groups are created when missing, `E2ETestAccountsService`).
- In the plugin repository, `bin/pf.sh [--core <dir>] <command>` does the same the other way round; the submodule is only
  the default there (fresh clone, CI, release pin), `--core`, `PF_CORE_DIR` or `pfCoreDir` choose your checkout.
- `bin/pfDev.sh release` needs the checkouts of the external plugins for a published release: comma separated in
  `PF_EXTERNAL_PLUGINS`, or one per line in `~/.config/projectforge/external-plugins`. It checks them first (clean,
  not behind, tag free), runs their tests with the ones here, builds them against the release sources into the
  jar (with `-Ppf.release=true`: a plugin refuses to build an incomplete jar then, e.g. the CVE-Pilot without its
  service binaries, which need Go on the release machine; refused if one is missing in it), writes the pin `plugins-bin/<name>.properties` into the release commit,
  pins their submodule to the tag and tags them as well. `publish` pushes this repository, then the plugins, creates
  the GitHub release `plugin-<name>-X.Y.Z` with the jar (the hash must be the pinned one) and then the release itself.
  Docker (`docker/push-release.sh`) and the GitHub release take the jar, unchanged. A mini release keeps the pin, and so does a release in which the plugin jar is byte-identical to the pinned one
  (the build is reproducible): no new asset, the pin points to the one of the release that introduced the jar.
- The history of the plugin was extracted with `git filter-repo --paths-from-file` (paths
  `plugins/org.projectforge.plugins.cveradar/` (the texts too, until they moved into the plugin), `dev-docs/requirements/PF-CVR*` with its images and
  `docker/compose/dependency-track/`, moved to `plugin/`, `docs/` and `docker/`).
