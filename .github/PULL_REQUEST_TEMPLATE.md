## What and why

<!-- What does this change, and why? Link the issue, e.g. "Closes #123". -->

## How to test

<!-- Steps to verify the change, test classes or e2e specs that cover it. -->

## Checklist

<!-- Check what applies, delete what doesn't. See CONTRIBUTING.md. -->

- [ ] Tests added or adjusted, and run (`./gradlew test …`, `npm test`, `bin/pfDev.sh e2e`)
- [ ] Changelog file in `changelog/unreleased/` (English and German), if users notice the change
- [ ] Flyway migration named `V<release>.<n>__RELEASE-<Name>.sql`, if the database changes
- [ ] `bin/pfDev.sh gen` run after i18n or changelog changes; no generated file edited by hand
- [ ] Website changes in English and German
- [ ] New or changed REST endpoints check access on the server
