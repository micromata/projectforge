# Major library upgrades (Spring Boot 4, Hibernate 7, Jackson 3, …)

> Plan for the major upgrades. Phase 0, Phase 1 (Spring Boot 4, Spring 7, Hibernate 7, Tomcat 11), Phase 2
> (Jackson 3) and Phase 3 (Flyway 12, HikariCP 7, Groovy 5, Kotlin 2.4) are done; open are Flyway 13 and the
> optional upgrades.
> Versions researched on Maven Central, as of 2026-10-05; "Current" as of 2026-12-09.

## Why

- Phase 1 moved off Spring Boot 3.5, whose OSS support ends in 2026.
- Phase 2 moved off Jackson 2, which Boot 4 kept only as a deprecated fallback (`spring-boot-jackson2`); webauthn4j
  0.31+ needs Jackson 3.

## Target versions

The reference is the BOM of Spring Boot **4.1.1** (`spring-boot-dependencies-4.1.1.pom`). Where a newer
version exists, it is in parentheses.

| Area | Current (`develop`) | Target | Notes |
|---|---|---|---|
| Spring Boot | 4.1.3 | 4.1.1 | modularised auto-configuration, new packages |
| Spring Framework | 7.0.11 | 7.0.9 | JSpecify null-safety, requires Kotlin 2.2+ |
| Spring Security | 7.1.3 | 7.1.1 | lambda DSL only, `PathPatternRequestMatcher` |
| Spring Data JPA | 4.1.3 | 4.1.x (train 2026.0.1) | |
| Tomcat | 11.0.29 | 11.0.24 (11.0.26) | Jakarta EE 11, Servlet 6.1 |
| Hibernate ORM | 7.4.17 | 7.4.5 (7.4.17) | Jakarta Persistence 3.2 |
| Hibernate Search | 8.4.1 | 8.x (8.4.1) | needs ORM 7; Lucene 9.11 → 9.12 (no new major), old indexes need `lucene-backward-codecs` |
| Hibernate Validator | 9.1.4 | 9.1.3 (9.1.4) | Jakarta Validation 3.1 |
| jakarta.persistence-api | 3.2.0 | 3.2.0 | |
| Jackson | 3.2.4 (`tools.jackson.*`), annotations 2.22 | 3.1.5 (3.2.3) | above the Boot BOM (3.1.x): webauthn4j 0.31 needs 3.2.3+. Jackson 2 (2.21.9) only for mpxj, mustang and ez-vcard (Flyway 12 uses Jackson 3) |
| jackson-datatype-hibernate | hibernate7 3.2.4 | hibernate7 (2.22.x or 3.x) | |
| webauthn4j | 0.31.11 | 0.31.x | only possible together with Jackson 3 (0.32.x exists) |
| Flyway | 12.4.0 | 12.4.0 (13.9.0) | done (Phase 3); 13 later |
| HikariCP | 7.0.2 | 7.0.2 (7.1.0) | done (Phase 3) |
| JUnit Jupiter / Platform | 6.0.3 | 6.0.3 (6.1.3) | Jupiter and Platform share one version from 6.0 on |
| Kotlin | 2.4.21 | 2.3.21 (2.4.21) | done (Phase 3), above the Boot BOM (the Boot plugin follows the Kotlin plugin's version); **scripting engine**, see below |
| Groovy | 5.0.8 | 5.0.8 (5.1.x) | done (Phase 3); user scripts, mail and PDF templates (core + datetime, dateutil, json, templates, xml; no `groovy-all`), as managed by Boot 4.1 |
| Gradle | 9.8.0 | 9.x (9.8.0) | Boot 4 supports Gradle 8.14+ and 9 |
| mockito-kotlin | 6.4.0 | 6.x | |
| kotlin-logging | `io.github.oshai` 7.0.6 (develop) | – | out of scope, logging is addressed separately |
| logback | 1.5.38 | 1.5.38 (Boot 4.1); 1.6.x is optional | |

Java target: 21 from 9.2 on (Boot 4 itself still requires only Java 17; 9.1.x is the last release on Java 17).

## Impact on the code (inventory)

Counted in `plugins/` and `projectforge-*` (main and test, Kotlin and Java), excluding `build/`.

| Topic | Files | Hotspots |
|---|---|---|
| Jackson (`com.fasterxml.jackson.*`), before Phase 2 | 214 (2026-12-07) | 117 databind, 89 annotations only, 24 custom (de)serializers, 67 `ObjectMapper()` (half of them in tests and dev tools), 29 × `JsonProcessingException`, 27 × `SerializerProvider` – done |
| Hibernate ORM API (`org.hibernate.*`, without Search) | ~40 | `MyJpaWithExtLibrariesScanner.kt` (internal `boot.archive.scan`), `SqmNode`, `HibernateCriteriaBuilder`, `AbstractLazyInitializer`, `SingleTableEntityPersister`, `StatisticsImplementor` |
| JPA Criteria / `createQuery` | 37 | mostly JPA API, stable |
| Hibernate Search | 97 | mainly mapping annotations; bridges (`TypeBinder`, `ValueBridge`), `MassIndexer`, `LuceneAnalysisConfigurer`, `SearchPredicateFactory` |
| Spring Boot packages | ~45 | `ServerProperties`, `DataSourceBuilder`, `TomcatServletWebServerFactory`, `ErrorController`, `ServletContextInitializer`, `RestTemplateBuilder`, `EntityScan` (packages moved in Boot 4) |
| Spring Security | 2 | `SpringSecurityConfig.kt`, `GatewaySecurityConfig.kt` (already lambda DSL with `requestMatchers`) |
| RestTemplate / WebClient | 13 | sipgate, d.velop, Keycloak/Authentik, gateway push, `RestCallService` |
| Flyway API | 11 | |
| JUnit 5 | 443 | mostly annotations/assertions, compatible |
| webauthn4j | 5 | passkeys |

## Order and dependencies

```
Phase 0 (on Boot 3.5) – done
   └─> Phase 1: Boot 4 + Spring 7 + Hibernate 7 + Tomcat 11  (still Jackson 2) – done
          └─> Phase 2: Jackson 3 (+ webauthn4j 0.31) – done
                 └─> Phase 3: remaining majors (Flyway, HikariCP, Groovy 5, …)
```

Boot 4, Spring 7, Spring Data 4, Hibernate 7, Hibernate Search 8 and Tomcat 11 only fit together and
must move in **one** step. Jackson 3 can be split off because Boot 4 still supports Jackson 2 (deprecated
module `spring-boot-jackson2`). This keeps the largest single change (177 files plus the JSON wire format
to next/React) out of Phase 1.

Every phase gets its own branch and is merged to `develop` separately.

## Phase 0 and 1 – done

Phase 0 (preparations on Boot 3.5: Kotlin 2.3, JUnit 6, Gradle 9, dead code removed) and Phase 1 are on
`develop`; the details are in the git history. What is still worth knowing:

- Open leftover of Phase 0 (optional): replace `RestTemplate` call sites that have a `RestClient` equivalent
  (`RestTemplate` still exists in Spring 7).
- The hand-pinned Boot module list in `projectforge-application/build.gradle.kts` needs `spring-boot-flyway`
  (without it the migrations silently do **not** run), `spring-boot-security` and
  `spring-boot-security-oauth2-client`, `spring-boot-restclient`, `spring-boot-jdbc`, `spring-boot-web-server`.
- `lucene-backward-codecs` (same version as Hibernate Search's Lucene) is required: existing indexes are read
  without a reindex, but an index written by Phase 1 cannot be opened by a Boot 3 release. A rollback needs
  an index backup or a reindex. Take a database and index backup before the first start.
- `tomcat-embed-el` is needed by Hibernate Validator 9.
- The Boot 4 BOM manages Groovy 5; Groovy stayed on 4 via `extra["groovy.version"]` until Phase 3 (pin removed).
- Not caused by the upgrade: Hibernate 7 derives `NOT NULL` for primitive booleans (`deleted`); the schema
  comes from Flyway, so nothing changes in existing databases.
- The gateway answers blocked paths with 403 (Spring Security denies them before `GatewayEndpointFilter`
  would answer 404); `dev-docs/HOWTO-TEST-GATEWAY.md` is corrected. OAuth2 login (Keycloak/Authentik) needs the
  real IdP and is checked live after a release.
- A full reindex takes about a minute on a database with tens of thousands of invoices.

## Phase 2 – Jackson 3 – done

Jackson 3.2.4 (`tools.jackson`) with the defaults of Jackson 2, webauthn4j 0.31.11. What is worth knowing:

- **Every mapper starts from `PfJsonMapper.builder()`** (`projectforge-common`): `JsonMapper.builderWithJackson2Defaults()`
  plus `DEFAULT_VIEW_INCLUSION` on and `ALLOW_VOID_VALUED_PROPERTIES` off, and `PfJsonMapper.kotlinModule()`
  without `SingletonSupport`/`StrictNullChecks` (both on in the Kotlin module 3). So nothing of the wire format to
  next/React/the app or of the stored JSON changes: property order, enums by name (not `toString()`, e.g.
  `OperationType`, `ProjectForgeGroup`), dates as timestamps where no serializer of ours applies, `null` for
  primitives, final fields and collection getters as mutators, `FAIL_ON_UNKNOWN_PROPERTIES`, trailing tokens, number
  parsers, the maximum nesting depth (1000, Jackson 3: 500). `JsonMapper.builder()`, `ObjectMapper()` and `jacksonObjectMapper()` come with the Jackson 3 defaults:
  don't use them. A mapper without configuration of its own: `PfJsonMapper.plain` / `PfJsonMapper.kotlin`.
- Pinned by `Jackson2WireFormatTest` (JsonUtils, user prefs, order book snapshots, polls, chat, list filters) and
  `RestJsonWireFormatTest` (REST mapper, passkey options): fixtures written by Jackson 2.21, never regenerate them.
- Only difference in the REST api: the order of getter-only properties (`@get:JsonProperty` without a field, e.g.
  `Book.statusAsString`); Jackson 2 took the JVM's reflection order, Jackson 3 the source order.
- **HTTP clients built without `RestTemplateBuilder`** (Keycloak, Authentik, Sipgate, gateway push, Lanes & Planes) use
  `HttpClientJson` (`restTemplate()`, `restClientBuilder()`): Spring 7's default converter for Jackson 3 has the
  Jackson 3 defaults, these keep the former Spring default for Jackson 2.
- `JacksonException` is unchecked (Jackson 2's `JsonProcessingException` was an `IOException`): a `catch (IOException)`
  around Jackson no longer catches its errors (was the case in `UserPrefDao.fromJson`).
- `JsonNode.asString()` (was `asText()`) and `asInt()`, … throw for values that can't be coerced (Jackson 2: `""`/`0`),
  `NullNode.asString()` is `""` (Jackson 2: `"null"`). `JsonNode.map {}` is a member since 3.1 (applies the function to
  the node itself) and wins over Kotlin's `Iterable.map`: iterate with `node.values().map {}`.
- webauthn4j 0.31 serializes its own types (`COSEAlgorithmIdentifier`, …) only with its `WebAuthnJSONModule`, which
  also changes the format of every `byte[]`: the REST DTOs use own types (`WebAuthnCredentialParameters`,
  `WebAuthnAuthenticatorSelection`) instead. Passkeys registered with 0.30 still authenticate (tested live).
- Chrome refuses the AppID extensions (`appid`, `appidExclude`) of the passkey options for an http origin ("invalid
  domain"): on a local slot (http://localhost) a passkey can only be registered without them.
- Jackson 2 (`jackson-core`/`-databind` 2.21.9) stays on the class path for mpxj, mustang and ez-vcard (flyway-core 12
  uses Jackson 3), aligned in `buildlogic.pf-module-conventions`; the annotations (2.22) serve both.
- **The CVE-Pilot plugin** is adapted on its branch `feature/jackson3` (merged and released together with the core:
  the binary pinned in `plugins-bin/` is built against Jackson 2, a jar with it doesn't start). Besides the renames:
  `textValue()` became `stringValue()`, which throws for anything but a string (use `stringValue(null)`), and Jackson 3
  wraps an `IOException` of the stream in `JacksonIOException` (a `catch (IOException)` behind a
  `catch (JacksonException)` no longer sees it).
- Kotlin and Groovy scripts stored in a database that use Jackson themselves must switch to `tools.jackson` (Jackson 2
  is still on the class path, but not ProjectForge's types).

## Phase 3 – Remaining majors (each on its own)

- [x] Flyway 12 (12.4.0, as managed by Boot 4.1): no change of configuration, scripts or code (`BaseJavaMigration`,
      `Flyway.configure()` of the plugins, `FlywayNoDataWarningFilter` unchanged). Tested on HSQLDB: a schema history
      written by Flyway 11 validates (124 migrations) and a new migration is applied; a fresh database runs all
      migrations incl. the plugins'. Open: start against a production-like PostgreSQL copy.
- [ ] Flyway 13: later, read the release notes first.
- [x] HikariCP 7 (7.0.2, as managed by Boot 4.1): no change of configuration or code; `MassIndexingLeakWarningFilter` still matches `ProxyLeakTask`.
- [x] Groovy 5 (5.0.8, as managed by Boot 4.1), the `extra["groovy.version"]` pin is removed. No change of code; all tests
      green (mail templates, PDF/business assessment, Groovy engine), `GroovyScriptExecutionTest` compiles and runs scripts
      with the auto imports of `ScriptExecutor`. For script authors (changelog): `java.time.*` is a default import; a
      non-existent `File`/`Path` is falsy. Duplicate imports of the same class are still accepted by 5.0.
- [x] Kotlin 2.4 (2.4.21, the Boot BOM still has 2.3.21; all Kotlin artifacts of the runtime class path follow the
      catalog, `kotlin-build-tools-api` is a new dependency of the compiler and extracted into the fat jar with it).
      No change of code. The new default of annotation use-site targets (`param` + property/field) changes nothing
      here: a compile with `-Xannotation-default-target=first-only-warn` reports no site. Coroutines stay on 1.10.2.
      For script authors (changelog): 2.4 turns some warnings into errors (e.g. an `is` check that can never be true,
      see the compatibility guide for Kotlin 2.4); a stored script hitting one shows a compile error.
- [ ] Optional: logback 1.6, log4j 2.26, mockserver 6+, apacheds 2.0.

Verified together (HikariCP 7, Flyway 12, Groovy 5): the dependency tree differs only in these three; fat jar on a
slot (HSQLDB) starts, Groovy 5.0.8 scripts (auto imports, `java.time` default import), the Kotlin examples and compile
errors of both run through `/rs/scriptExecute/execute`; e2e suite green against the fat jar (one flaky chat test,
green on rerun). Open: PostgreSQL copy, passkey and OAuth2 login live.

## Kotlin scripting engine (in every phase)

Phase 2 (fat jar on a slot): `helloWorld`, `simpleExcelExport`, `advancedExcelExport` and a compile error as
expected; no change of `JarExtractor.copyJars` (no Jackson in the example scripts, as before).
Kotlin 2.4 (fat jar on a slot): the examples, a `when` guard (2.4) and a compile error as expected.

Build the fat jar for a slot with `bin/pfDev.sh bootjar`: it builds the external plugins against the checkout. A plain
`./gradlew build` packs the pinned plugin binaries of `plugins-bin/`, and one built against an older core (e.g. the
CVE-Pilot 9.2.22, still Jackson 2) stops the start.


The embedded Kotlin compiler (`kotlin-compiler-embeddable`, `KotlinScriptExecutor`, `JarExtractor`) is the
most fragile part of each Kotlin or Spring change, and the class path mode differs from the fat jar mode.
The Kotlin 2.2 upgrade broke the fat jar: K2 doesn't resolve Kotlin classes from jars under a symlinked
path (see `JarExtractor.createFixedTempDirectory`). Check for each phase:

1. `./gradlew :projectforge-business:test --tests "org.projectforge.business.scripting.*"`
   (`KotlinScriptExecutionTest`: example scripts, parameters, compile errors).
2. Build the fat jar (`./gradlew :projectforge-application:bootJar`), start it on a pfDev slot and run
   `helloWorld`, `simpleExcelExport` and `advancedExcelExport` through `/rs/scriptExecute/execute`, plus a script
   with a compile error.
3. If new modules end up in the fat jar that scripts reference (e.g. split Boot modules or `tools.jackson`
   classes in the bindings), check `JarExtractor.copyJars`.

## Verification (per phase)

- `./gradlew build` (all tests) and the e2e suite (`pfDev.sh e2e <n>`).
- Fat jar smoke test on a pfDev slot (HSQLDB) and against a production-like PostgreSQL database:
  start incl. Flyway, login (password, passkey/WebAuthn, OAuth2/Keycloak), full-text search (old and new entries),
  list/edit pages of next and React, invoice PDF/ZUGFeRD (Mustang), Excel export (POI), iCal export,
  CardDAV, Kotlin and Groovy scripting, attachments (file store), DATEV import.
- Compare the dependency tree before and after (`./gradlew :projectforge-application:dependencies
  --configuration runtimeClasspath`) for unwanted downgrades or two versions of the same library.

## Open questions

- Jackson 3 defaults: decided (Phase 2) – the behaviour of Jackson 2 is kept by `PfJsonMapper`. Adopting the new
  defaults would need the frontends and a migration of the stored JSON adapted in the same step.
