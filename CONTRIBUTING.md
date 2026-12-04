# Contributing to ProjectForge

Thanks for your interest in ProjectForge! Bug reports, ideas and pull requests are welcome.

## Before you start

- **Open an issue first** (or comment on an existing one) before larger work. Parts of ProjectForge are being
  reworked, and a short discussion keeps your effort from going into code that is about to change or be removed.
- **Security vulnerabilities** are not reported in a public issue, but privately via
  [GitHub security advisories](https://github.com/micromata/projectforge/security/advisories/new).

## Where things are

- Backend: Kotlin and Java (legacy code), Spring Boot, JPA/Hibernate, in the `projectforge-*` Gradle modules
  (`projectforge-business`, `projectforge-rest`, …) and `plugins/`.
- Web frontend: Next.js in `projectforge-next`.
- Mobile app: Expo/React Native in `projectforge-app`.
- Website and documentation: `site/` (English and German).

The [development guide](https://projectforge.org/docs/development/) (source:
[`site/_docs/development.adoc`](site/_docs/development.adoc)) describes the architecture, the REST API, how to add
a page, plugins and tests. Further notes for developers are in [`dev-docs/`](dev-docs/README.md).

## Build and test

- JDK 21 or newer.
- Build: `./gradlew build -x test`, run: `./gradlew bootRun` (http://localhost:8080).
- Backend tests: `./gradlew test --tests "org.projectforge.business.book.*"` or `./gradlew :projectforge-business:test`.
- Frontend (in `projectforge-next`): `npm test` (Vitest); `bin/pfDev.sh check` runs type check, ESLint and Prettier.
- End-to-end tests (Playwright): `bin/pfDev.sh e2e`.

## Conventions

- Code, comments, commit messages and documentation are written in English.
- New source files carry the ProjectForge license header (copy it from any existing file).
- Kotlin for new backend code, 4-space indentation; the frontend is formatted with Prettier.
- A change for users gets its own changelog file `changelog/unreleased/yyyyMMdd-<slug>.json` with English and
  German text, see [`changelog/unreleased/README.md`](changelog/unreleased/README.md). Don't edit
  `changelog/changelog.json` directly.
- Database changes are Flyway migrations named by the release that ships them, `V<release>.<n>__RELEASE-<Name>.sql`
  (see [Flyway migrations](https://projectforge.org/docs/development/#_flyway_migrations)).
- Generated files (`projectforge-next/messages/generated.*.json`, `i18nKeys.json`, the changelog pages of the
  website, …) are never edited by hand: run `bin/pfDev.sh gen` after changing i18n texts or the changelog.
- A change of the website goes into the English and the German version (see [`site/README.adoc`](site/README.adoc)).
- Access is checked on the server for every REST endpoint; hiding a button in the client protects nothing.
  State-changing requests use POST/PUT/DELETE, never GET.

## Pull requests

- One topic per pull request, kept as small as reasonable; refactorings separate from functional changes.
- Describe what changes and why, link the issue, and say how to test it. The pull request template has a
  checklist for the points above.
- Tests for new behavior, and for access rules both halves: refused for an ordinary user, allowed for the user
  it is meant for.

## License

ProjectForge is dual-licensed; the community edition is published under the GNU General Public License v3, see
[`LICENSE.txt`](LICENSE.txt).
