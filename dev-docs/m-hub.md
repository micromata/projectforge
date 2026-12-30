# ProjectForge as a product of the Micromata Hub

The Micromata Hub is a platform after the platform contract (`docs/platform-contract.md` in the repository of the
CVE-Pilot, 1.0-draft): it owns tenants, persons, users, groups and the login (ZITADEL), and embeds products by the
contract only. The CVE-Pilot is the first product; ProjectForge is meant to be the second, id `projectforge`. The
integration is also a test of the contract: where ProjectForge doesn't fit without a change, the change is requested
below, not worked around.

Code: module `projectforge-m-hub`, package `org.projectforge.m_hub`; configuration `projectforge.m-hub.*`
(`MHubConfig`), off by default.

## Architecture (decided 2026-12-22): a connector in Go, ProjectForge behind it

The proof of concept implemented the contract inside ProjectForge (Kotlin). Since then the Hub has its own
repository (`Micromata-Hub`, the contract in `contract/`), a **Product Kit** in Go (`productkit/`: the product side of
the contract, verifiers, launch, sessions, mirror and daily reconciliation, directory client, role mapping, outbox,
settings, conformance) and, as the template for an existing application with users of its own and one instance per
tenant, the **OpenProject connector** (contract 14.5, `Micromata-Hub-Products/OpenProject`). ProjectForge follows that
pattern, but without the workarounds an unmodifiable application needs (LDAP shim, a proxy keeping its cookies,
blocked admin routes):

- **The connector** (Go, on the kit; a module of its own, e.g. `Micromata-Hub-Products/ProjectForge`) is the product
  `projectforge` towards the Hub: provisioning, launch, events, directory, role mapping, outbox, by the kit. It runs
  the **instances per tenant** (the reconciler of the OpenProject connector as the template: a namespace per tenant,
  ProjectForge's image, its own Postgres, backups, upgrades; `url` and `instance` of the provisioning, contract 4.1).
  The kit maintains the contract once; ProjectForge doesn't implement it a second time.
- **ProjectForge** gets a narrow **internal interface** reached only by the connector of its instance (a port of its
  own, not routed by the ingress, a NetworkPolicy, a secret per instance): users and groups (create, change,
  deactivate, delete, memberships, the system groups of the role mapping), the handover of a login, the end of
  sessions, the mails as outbox entries. ProjectForge stays the master of nothing but its own data and authorization
  (user rights, access of the structure tree).
- **The browser talks to ProjectForge directly** after the login, not through a proxy: the app, api keys, CardDAV,
  the calendar subscriptions and WebSockets keep working. Only the paths of the contract (`<url>/auth/launch` and what the kit serves) are routed
  to the connector, on the origin of the instance.
- **The login:** the Hub's launch reaches the connector (`/auth/launch`, checked by the kit); the connector mirrors the
  user into ProjectForge (internal interface), asks it for a one-time ticket (single use, 30 s, bound to the user) and
  answers a `303` to ProjectForge's `GET /auth/m-hub/enter` with the ticket in a cookie (contract 14.8, built
  with C3); ProjectForge redeems it and makes its session (`LoginService.internalLogin`). A logout or deactivation at the Hub reaches the connector as
  an event, which ends the user's sessions in ProjectForge (internal interface, `SessionValidityCheck`).

What of the proof of concept stays: the Hub mode (`MHubConfig`, the login page leading to the Hub, no password
login), the mirror (`MHubMirrorService`), the end of sessions (`MHubSessionCheck`, `SessionValidityCheck`), the tables
of the mirrored groups and the logouts. What goes to the kit: the verifier of the tokens, the provisioning and the
events endpoints, the jti store, the tenant binding (the connector's).

Changes of the contract since the proof of concept that the kit covers: the `slug` of a tenant in every `PUT` (4.1),
`restore` of a deletion and `resume` of a tenant `deleting` refused (409 `tenant_deleting`), the scope `<p>.read`
dropped, deny by default (6.3), the logo of the tenant by the directory (7.1 to 7.3, change request G done), the
navigation (7.2), `url` and `instance` of a product with an instance per tenant (4.1, 14.3; change requests A of the
Hub and B mostly done).

### The internal interface (C1, done 2026-12-22)

`projectforge.m-hub.mode=connector` (the default of the Hub mode): `MHubInternalRest` below `/internal/m-hub`,
authenticated by the secret of the instance (`internal-secret-file`, at least 32 bytes, open to its owner only, the
bearer token of the connector, compared in constant time; anybody else gets 404); with `internal-port` a Tomcat
connector of its own (`TomcatConfig`), and `MHubInternalPortFilter` lets the interface answer there only and nothing
else there.
- `PUT /tenant` `{"id", "name", "status", "as_of"}` (`active`, `suspended`, `deleting`): the one tenant of the
  instance (another id 409); sessions and logins only while it is active. `as_of` (optional, epoch milliseconds, the
  kit's `status_changed`): a push older than the last one taken changes nothing (in memory, `MHubTenantOrder`), so a
  push delayed (a launch read before a suspension) never undoes a newer status. Written only when the name or the
  status changed.
- `PUT /users/{id}` `{"name", "email", "active", "groups": [{"id", "name"}], "roles": ["PF_Admin", …]}`: the user
  created or updated (`HubUser`, `MHubMirrorService.syncUser`), its mirrored groups and its system groups set to those
  given (the roles are the connector's, from the platform's role mapping, `projectforge_roles`); a deleted user stays deleted; deactivated: its
  sessions end. `"as_of"` (optional, epoch milliseconds, the Hub's clock): the time of the state pushed (a launch
  token's `iat`); a push older than the last one taken with one of the user changes nothing (kept 10 minutes, longer
  than a launch token lives; older than that: nothing changed, a user unknown `409 stale`), so a launch token issued
  before a change of the Hub never gives back a group, a role or the activity the change took. Only times of the Hub
  are compared: a push without `as_of` is taken and leaves the order; the events and the refresh of the connector
  (C3, open) must send the Hub's time of the change.
  `"known_only": true` (the connector's events and refresh): `404` for a user unknown, none made (the kit's mirror
  knows users of events who never launched ProjectForge); its `as_of` is kept for the order all the same, so a launch
  token issued before it is refused (`409 stale`) instead of giving a role the change took away. A user unknown
  logged out at the Hub since the state pushed (less 5 s of skew; a deletion or deactivation of a user unknown writes
  such a row, none again for one at its time or later) is not made; both decided under the lock of the mirror, as
  the deletion and the deactivation, (`409 session_ended`): a first launch racing a deletion makes no
  account.
  `POST /users/{id}/deactivate` `{"as_of"}`: deactivated without the rest of its state (the event `user.deactivated`,
  the directory not asked), its sessions ended and its tickets revoked; older than the last push taken nothing
  changes, else it is the last one (a launch token issued before it doesn't activate the user again); never refused as
  too old (fail closed). A user unknown (`404`, of this endpoint and of `DELETE /users`) gets a logout row all the
  same: a first launch racing the event gets no ticket. Older than a push taken since (the user active again), what logged in or got a ticket before
  it ends all the same. The `as_of` of a push and of a deactivation counts at most 5 s (the skew) after its receipt. `404` for a user unknown.
  `DELETE /users/{id}`: pseudonymized, its sessions end.
- `PUT /groups/{id}` `{"name", "known_only"}` (`known_only`: `404` for a group not mirrored, none made),
  `DELETE /groups/{id}`: answers `{"users"}`, its members of the Hub before (read with the deletion under the lock
  of the mirror; a repeat within an hour answers them again), whom the connector pushes again (their roles by the
  mapping without the group, ordered after a launch token issued before). A group deleted stays deleted: a push
  naming it assigns nobody to it, `PUT /groups` answers `404`; the members are kept before the deletion, so a
  repeat finishes one failed halfway; a group not mirrored yet is kept as deleted (a tombstone, answer `{"users": []}`),
  so a launch token naming it never makes it. The connector's handover refuses a launch token naming a group the
  kit's mirror has deleted since (a token lives up to a minute; its roles may be those of the group's mapping): the
  user launches again; one deleted while it was pushed refuses it too and pushes the user again as the directory
  says it.
- `POST /sessions/end` `{"user"}` or `{"sid"}`, `"as_of"` (optional, the Hub's time of the logout, at most an hour
  back (the connector's retries), never after the receipt; none: the receipt): of a user only the sessions and tickets of a login at that time
  or before end (a login after a logout survives its event delivered late), of a sid all.
- `POST /tickets` `{"user", "sid", "target", "as_of"}`: a ticket of the login (`MHubTicketService`: 32 random bytes, kept by
  their hash in memory, single use, 30 s); redeemed by `GET /auth/m-hub/enter` with the ticket in a cookie (`MHubEnterRest`, since C3, see there).
- The login page leads to `/auth/login` (the kit's, on to the Hub).
- Operation: `internal-port` with `internal-address` `127.0.0.1` when the connector runs as a sidecar in the pod of
  the instance, else a NetworkPolicy lets only the connector in; without a port ProjectForge warns at the start
  (development only). The secret is checked at the start; as a Kubernetes Secret mounted with `defaultMode: 0400`
  and without `fsGroup` (0644 or 0440 are refused).
- The Hub owns the memberships of every system group (`PF_Admin`, `PF_Finance`, …) and of the mirrored groups, and
  whether a user is active: an assignment or a deactivation by an admin of ProjectForge is undone by the next push of
  that user (a launch or the connector's sync); since C3 refused at once (`MHubManagedDirectory`). The rights of a user (`UserRightDO`) and the access of the structure tree stay ProjectForge's.
- The logout of the Hub ends every session of its user (`MHubSessionCheck` by `idpExternalId`), not only those of a
  ticket. A deleted user stays deleted (marked deleted, out of the Hub's groups; a later `PUT` changes nothing).

Review (a fresh agent on the diff, 2026-12-22), found and fixed: a deleted user brought back by a later `PUT` (it was
pseudonymized, not marked deleted), a launch of the mode direct undoing a deactivation arriving at the same time (the
check now under the lock of the mirror), the interface on the public port without a warning (now warned, checked in
the endpoints as well, `internal-address`, the filter first), the secret checked only at the first call (now at the
start), a warning logged for every refused call (now debug), a logout row at every sync of an inactive user (now at
the change only), a session of another login of a Hub user surviving its logout (now by `idpExternalId`).

### C3, ProjectForge's part (built 2026-12-27)

What contract 14.8 asks of ProjectForge; the connector's part follows (below). Decided 2026-12-28 by the user: the
kit lets a product take over a launch it checked (`kit.Config.Handover`, Hub branch `projectforge`), the connector
doesn't serve the launch itself (as the OpenProject proxy does).
- **The handover** (`MHubEnterRest`): the connector answers the launch with a `303` to `GET /auth/m-hub/enter` and
  the ticket in the cookie `__Host-pf_handover` (`HttpOnly`, `Secure`, `SameSite=Lax`, `Path=/`, `Max-Age` at most
  60). ProjectForge deletes it at every answer (every method; only a `GET` redeems, `405` else), `no-store`,
  `no-referrer`, no check of the origin (cross-site after the launch; the `__Host-` cookie can't be set by another
  origin), the `target` the ticket's, `400` for every refusal. It ends the sessions of all session cookies of the
  browser and makes one with a new id. The ticket lives 30 s, by its hash in memory; `sid` is optional as in the
  contract (bound when given). A logout of the user at the Hub since the launch refuses it: the login counts from the
  launch (`as_of` of `POST /tickets`, the launch token's `iat`, as the kit checks it, less 5 s for the skew of the
  clocks of the Hub and ProjectForge, at most 90 s back; none: the ticket's request; the ticket lives 30 s from its
  request), `/tickets` refuses a user logged out since then (`409 session_ended`), `/sessions/end`, a deactivation and a
  deletion revoke the tickets in flight, and the redemption refuses a ticket whose user logged out since its login
  time (a race with its issue); the session's login time is that one too (a logout racing the redemption ends it). The path is known to `LoggingFilter` (no "suspicious request" at every
  launch).
- **The sessions** (`MHubSessions`, `MHubSessionCheck`, `MHubSessionCookieFilter`): the start is refused unless
  `server.servlet.session.cookie.name=__Host-pf_session`, `…secure=true`, no other path, no domain. Every session is
  registered (an `HttpSessionListener`, re-keyed at a new id), its idle timeout at most 30 minutes, absolute 10
  hours; a session of a Hub user ends when not confirmed by the connector for 15 minutes (fail closed, per session: a
  late confirmation ends it instead, a sweep every minute ends those without a request); a session without a Hub user
  (the external access of the data transfer) has the timeouts only; a session of a local user is refused. Internal
  interface: `GET /sessions` (the Hub users with an open session, the sids of each), `POST /sessions/confirm` `{"users", "as_of"}` (the
  confirmation counts from the connector's read, at most from its receipt, a later one kept); a logout, a
  deactivation, a deletion and a tenant not active end the sessions at once. Two session cookies: `400` (except at
  the handover). Open: no test with a real Tomcat that the listener is registered (Boot does it for a listener bean).
- **Tokens** (`MHubTokenLoginPolicy`, `TokenLoginPolicy` of the core): the api keys, the app, the calendar
  subscriptions and CardDAV only for a Hub user in the mode connector; the token of the old REST clients never in the
  Hub mode (not listed by 14.8).
- **The memberships are the Hub's** (`MHubManagedDirectory`, `ManagedDirectory` of the core): an admin of ProjectForge
  can't change the members of a system group or a mirrored group, delete a mirrored group, or deactivate or delete a
  Hub user (`GroupDao`, `UserDao`; the mirror by `checkManaged = false`); its own groups and local users stay its
  own. Open: the pages show these memberships still as editable (the save is refused); a user saved with a changed
  managed group is saved without that change, with the error.
- **The routes without a session** (`MHubOffRoutes`): off in the Hub mode (`404`, a filter before everything): the
  password login, its second factor, the password reset, the setup of an empty database, the token exchange of the
  old app, the phone lookup and the SMS gateway (keys of the operator, not listed by 14.8). Every route without a
  session is listed with its state in `projectforge-application/src/test/resources/m-hub-public-routes.txt`, pinned
  by `MHubPublicRoutesTest` against the `@RestController` endpoints (open: `@Controller` classes and plugins outside
  the test class path, e.g. the CVE-Pilot's, refused with C4 anyway; better by `RequestMappingHandlerMapping` in a
  Spring context). Not built yet: the routes of the API keys for a gate, and the machine API below `/api/v1/` over
  `/api/v1/platform/` (change request H, or ProjectForge's API moved).
- **No script runs** (`ScriptExecutor.disabled`, set at the start of the Hub mode): no script page, no execution, no
  compilation of Groovy (`GroovyExecutor`: compiling runs code already, by AST transformations), the formulas of the
  business assessment (`fibu.accounting`, editable by `PF_Finance`) not computed and refused when saved. The templates
  of ProjectForge's own resources (pdf, mails) still render. Open point (2026-12-27, the user): scripts are an
  important function; without a sandbox they stay off until ProjectForge runs isolated (see the open points). Simple
  formulas of the business assessment could get an evaluator of their own (no Groovy).
- **Done before** (from the reviews of 14.8): no password login and no emergency access, no OAuth2 client and no
  gateway beside the Hub (the start refused, `SsoLoginConfig.checkHubMode`), no stay-logged-in cookie taken
  (`LoginService`), the cookies never logged with their values (`RequestLog`), the handover cookie never passed on to
  the app (`AppAuthService`).
- **`tenant_admin`** gives no `PF_Admin` (decided 2026-12-27 by the user): the connector passes only the roles of the
  role mapping (`projectforge_roles`).
- Built with C4 (see below): the start refused with the CVE-Pilot's plugin (14.8, bundle); the setup of an empty
  database by the connector (the public one is off).

### C3, the connector's part (begun 2026-12-28)

- **The handover** (`instance.go` of the connector, the kit's `Config.Handover`): the kit checks the launch as always
  (origin, token, `jti` once, the user in its mirror, a logout) and ends its own session in the browser; the
  connector reads the tenant's status from the kit (refused unless active), pushes the tenant (`PUT /tenant`, `as_of`
  its `status_changed`) and the user (`PUT
  /users/{id}`, its groups of the token, its roles by `projectforge_roles` alone, `tenant_admin` none, `as_of` the
  token's `iat`), asks for a ticket (`POST /tickets` with the `sid`, the target and `as_of`) and answers the `303`
  to `/auth/m-hub/enter` with the cookie; 10 s for all of it. A tenant not the instance's (before ProjectForge is
  asked), a user ProjectForge keeps inactive or a push older than its own, and a ticket refused: `400`; ProjectForge
  not reached or refusing a call as malformed (a fault of the connector): `503`.
- **The provisioning** (`tenants.Instances`): the tenant pushed at every answer (a suspension, a resumption and a
  deletion are told only so), as of its `status_changed`: ProjectForge keeps the newest (a launch racing a suspension
  leaves it suspended). `url` (`PROJECTFORGE_PUBLIC_URL`) and the phase
  (`ready`, `stopped`, `pending` while ProjectForge isn't reached, `failed` for another tenant, never pushed); another
  tenant refused (`400`); an error of the kit's database `503`.
- **One instance** until C4: `PROJECTFORGE_INSTANCE_URL`, `PROJECTFORGE_INSTANCE_SECRET_FILE` and
  `PROJECTFORGE_INSTANCE_TENANT`, the tenant it serves (the connector's README): the first tenant pushed doesn't
  bind the instance, the configuration does.
- **The events** (`events.go` of the connector, the kit's `Config.Applied`, built 2026-12-28): the kit applies an
  event to its mirror, the connector queues it (in memory, one task per kind and id with the newer time of both, the
  end of sessions first and with a reserve of the queue) and one worker brings it to ProjectForge; a task failed is
  tried again (10 s doubled up to 5 minutes, about 35 minutes, given up after 12 attempts, logged). `session.logout` ends the sessions of the sid or the user as of the logout; `user.deactivated`
  deactivates without the directory; `user.deleted` deletes; `user.reactivated`, `user.changed` and
  `membership.changed` of a user push it as the directory says it now (its groups, its roles by `projectforge_roles`;
  not active there: deactivated; `known_only`, no account made); `membership.changed` of a group pushes its members
  of the mirror (one taken out among them; pushed even when the directory fails) and of the directory (at most 5000,
  more logged); `group.renamed` renames a group of the mirror and of ProjectForge only (`known_only`); `group.deleted`
  deletes and pushes its members as ProjectForge had them (the kit dropped them from the mirror); `roles.changed`
  pushes every user of the mirror, a page at a time (its next page once the queue has room); a task whose pushes
  didn't all fit into the queue is tried again. Only events of the tenant of
  the instance. Every push carries the Hub's time: an event's `iat` at the end of its second (a launch token of the
  same second counts as before it, fail closed), a state read of the directory the time of the call less 5 s of
  skew, never before the event. A session of a token login (the app, DAV) counts from its creation less the 5 s of
  skew when a logout of the Hub's time is compared with it.
- Required of the operation: the clocks of the Hub and ProjectForge differ by at most 5 s (`CLOCK_SKEW`, NTP); beyond
  it the order of logouts and launch tokens fails open.
- Accepted: a deactivation whose event was lost (also one the connector queued and lost by a restart) and that only a sweep of the connector sees (`known_only`, no logout
  row of a user unknown) lets a first launch already in flight through until the next push of the user; a logout row
  at every sweep couldn't be deduplicated safely (the rows have no kind).
- Open: a role-mapping change waiting for room in a full queue waits as long as the queue stays full (a page every
  100 ms tried, nothing lost); the tombstones of groups deleted before ProjectForge mirrored them stay.
- **The refresh and the reconciliation** (`refresh.go` of the connector, built 2026-12-28): two tasks of the same
  queue, queued at the start, each due again 5 minutes (a day) after the start of its round, never given up (a failed
  round tried again with the backoff of the events). The refresh goes before every task but the end of sessions, a
  page at a time (50 users, at most 15 s; other tasks waiting get a fifth of the worker): for each user of
  `GET /sessions` a logout the kit keeps (10 minutes, of the user or of one of its sids, at most 20 sids a user listed)
  is told again (`/sessions/end` as of the logout as the kit keeps it, the later of its `iat` and the kit's receipt: a
  login between them ends too, fail closed; one the queue lost by a restart), then the user is pushed as the directory says it (`known_only`, as of the read less the skew; not
  active there deactivated, deleted in the mirror deleted with `?known_only=true`), then `POST /sessions/confirm` of
  those active in the directory and in ProjectForge (`stale`, a newer state there, counts as active: its sessions are
  as that one left them, a state not active ended them), as of the first read of their page less the skew. Fail
  closed: a user unknown to the directory or to the mirror, an answer of it refused, a `4xx` of ProjectForge: not
  confirmed, the round goes on; the directory, ProjectForge or the database down (`5xx`, `408`, `429`): the page again
  after 10 s (a user failing so three times in a row passed over, in the rounds after after once); the directory missing (`PLATFORM_DIRECTORY_URL`), the tenant unknown to the kit or
  not active: nobody confirmed. A session ends 15 minutes after its last confirmation, so a round must stay below 10
  minutes (logged beyond; about 3000 users with an open session). The reconciliation, at the start (once the tenant is
  at the kit) and then daily: every user of the mirror pushed so (a page of 1000 at a time, once the queue has room),
  so what a restart lost of the queue, an event dropped or a task given up comes in step within a day.
- Open: the pin of the tenant by the issuer too, once a deployment knows more than one platform (until then a kit
  with two tenants of the pinned id refreshes neither); with more than one replica of the connector each has its own
  queue (an event reaches one of them) and each refreshes and reconciles (the same pushes twice); a user ProjectForge
  has but the mirror lost (purged by the kit) isn't reconciled (its sessions aren't confirmed); ProjectForge's members
  of a group deleted (answered by `DELETE /groups` for an hour, in memory) are lost by a restart of ProjectForge; a
  logout the queue lost (a restart, the queue full beyond its reserve, a task given up) and the kit no longer keeps
  (10 minutes after it: the connector down so long, or a round longer than about 5 minutes) isn't told again: its
  sessions in ProjectForge stay until their timeouts (30 minutes idle, 10 hours) while the directory has the user active
  (for the kit: keep the logouts longer, or give the connector the logouts since a time); a deletion whose event was
  lost (or of the kit's own reconciliation) is swept with `known_only`, so a first launch racing it isn't refused by a
  row: its session lasts until the next refresh deletes the user (5 to 10 minutes, never confirmed); with more than
  about 3000 users with an open session a round takes longer than 10 minutes, and sessions end unconfirmed (logged).
- For the kit (with change request E or the next kit change): `tenant_set_status` stamps `status_changed = now()`,
  the start of its transaction, so two status changes at once (a suspension and a resumption within microseconds)
  may be stamped in the other order than they took the row lock; `clock_timestamp()` after the lock, or a revision
  of the status, would order them. The connector reports `pending` when ProjectForge answers another status than
  the one pushed, so such a case shows.

### C4, instances per tenant (begun 2026-12-28)

- **The routing** (decided 2026-12-28 by the user): the kit refuses an Ingress in a tenant's namespace
  (`tenantns.Kinds`), and an Ingress elsewhere can't reach a Service there. So `https://<slug>.<domain>/` reaches the
  connector's wildcard ingress, as with OpenProject and XWiki, and a **thin proxy** of the connector passes every
  request on to the tenant's ProjectForge: no session and no cookie of its own (ProjectForge's cookies go to the
  browser), WebSockets and bodies streamed, the routes of the contract (`/auth/launch`, what the kit serves) the
  connector's, the internal port never reached through it. The app, the API keys, CardDAV and the calendar
  subscriptions keep working.
- **Blocks:**
  1. ProjectForge's part (built 2026-12-28): the setup by the connector, the CVE-Pilot refused, an image without the
     pinned plugins (below).
  2. The connector's instances: the store (a row and the secrets per tenant), the objects of an instance (the
     namespace, ProjectForge with its home on a claim, Postgres by CloudNativePG, the backups, the NetworkPolicies,
     `projectforge.properties` of the operator from a Secret), the reconciler (template OpenProject: phases, upgrades
     with a backup before, the purge), a client of the internal interface per tenant (the events, the refresh and the
     reconciliation per tenant).
  3. The thin proxy (built 2026-12-29, below).
  4. The chart of the connector and ProjectForge's image for the Hub (built 2026-12-30, below).
- **The setup** (`MHubSetupService`, block 1): `GET /internal/m-hub/setup` (`required`, `running`, `done` with its
  target, `failed`, `unknown`; ProjectForge's version) and `POST /internal/m-hub/setup` `{"target": "empty" |
  "test_data", "time_zone", "domain"}` (`202`, in the background: test data takes minutes); `SetupService.finish`
  without a password (the admin and the sample users are local users, who can't log in in the Hub mode), the regional
  settings the operator's (`projectforge.properties`). A setup is recorded when it starts and when it finished
  (`T_PF_M_HUB_SETUP`, one row, key 1: a second setup, of another process too, is refused by the key): one started and
  never finished failed or was interrupted (`failed`, also after a restart: a new database needed); a database with
  entries but no record wasn't set up by the connector (`unknown`: a development instance, it keeps working; the
  connector drives only an instance it set up). Until the setup finished, the interface takes nothing else (`409`
  `setup_required`): a user mirrored before would make the database one with entries; after a failure neither
  (`setup_failed`). An error of the database reading whether it is empty: `503`, never taken for empty. The setup
  runs in a thread of its own (it leaves the admin as the user of its thread). One replica per instance (another
  process sees a setup running as `failed`). Open: `TestDataSeeder` passes over a contributor failing, so `done` with
  test data may mean some of it; a failure recording the end of a setup that succeeded leaves it `failed` (a new
  database, or the record by hand).
- **The CVE-Pilot** (`MHubService.pluginErrors`): its plugin (`cveradar`, since 9.2.24 the external app `cvepilot`
  of its jar) refuses the start in the Hub mode, a product
  of its own at the Hub (14.8, its bundle). The image for the Hub is built without the pinned plugins
  (`-Ppf.pinnedPlugins=false`). Open: a denylist (an external app of another id would pass; an allowlist of the
  plugins of the Hub mode would close it); a Hub image never runs in the development mode (its e2e accounts), not
  refused at the start since the local slot servers of C6 use it.
- Open: ProjectForge's mark of an instance with test data (a banner, the open point below); the time zone and the
  domain of the setup from the provisioning (the regional settings of a tenant aren't in the contract).
- **The connector's instances** (block 2, its first part built 2026-12-29; `PROJECTFORGE_IMAGE`): a row and three
  keys per tenant in the connector's store (the secret of the internal interface, the password pepper, the key of
  the authentication tokens; random, made once, sealed). In the tenant's namespace: ProjectForge as **one pod**
  (Recreate: its caches, the setup and the index are its own, its home a claim `ReadWriteOnce`), its home on the
  claim (attachments, index, logs), `projectforge.properties` in a Secret, mounted read only (the operator's lines,
  then the connector's: the Hub mode, the internal port, every address, the session cookie `__Host-pf_session`, the
  database with its pool, the domain, the keys; the operator may set only the regional settings, an allow-list
  compared as Spring binds a key, each value of its form (no `${…}` or `#{…}`: ProjectForge's `@Value` resolves
  placeholders, a secret's too, and evaluates SpEL), no carriage return and no backslash: a denylist was bypassed by
  Spring's relaxed spellings; characters beyond ASCII escaped, the file is read as ISO-8859-1), the password of the database CloudNativePG's
  (`SPRING_DATASOURCE_PASSWORD`, an environment variable wins over the file), the Postgres by CloudNativePG with its
  backups, NetworkPolicies: only the connector into ProjectForge (the port of the application for the proxy, the
  internal port for its calls), out of ProjectForge only DNS and its Postgres. The secret of the internal interface
  is copied by an init container into a file open to ProjectForge's user only (a Secret's volume is open to the group
  of `fsGroup` too, which ProjectForge refuses).
- **The reconciler** (template OpenProject): a new instance starts once its Postgres is ready (it migrates its empty
  database itself), is set up by `POST /setup` once it is ready (the target and time zone of the deployment, the host
  of the tenant), ready once `done`; `failed` or `unknown`, or `not_empty` refused: the instance failed (its pod
  stopped), never set up again. A new instance runs until its setup is done even if its tenant is suspended or
  deleted meanwhile (a setup interrupted would leave its database failed for good); its start and its setup have a
  step's time each (45 minutes), decided after ProjectForge is asked. A pending instance stays pending on an error
  for 10 minutes. The details in the answers of the provisioning name no error of the API about a Secret (the log
  only its method, path and status: an admission webhook might quote it) and no message of a backup (the connector's
  log has it). A
  running instance whose setup isn't `done` (its database lost or replaced) fails after 10 minutes. An upgrade: a
  backup, then the pod of the new version (Flyway migrates at its start; the downtime of a start): the database
  counts as migrated from then on, a failure is never rolled back, an older image refused; the canaries first, a
  failure stops the rollout. Suspended: no pod, the Postgres hibernated. Past the grace period: everything of
  ProjectForge in the namespace deleted, its home and database with it.
- **ProjectForge** (2026-12-29, from the security review): the properties editor refuses to save a file it can't
  write before it takes its backup (`ProjectForgePropertiesFile.save`): a backup of the operator's file, with the
  pepper and the key of the tokens, would land in clear in the home.
- **Per tenant** (block 2b, built 2026-12-29): the launch, the events, the refresh and the reconciliation go to the
  tenant's own instance, by its own secret. The connector's sessions are those of the tenants' hosts (the kit's
  `SessionHosts`): a launch is taken only at `<slug>.<domain>` of its tenant (a token of another tenant, or at the
  connector's own host, refused before ProjectForge is asked), handed over once the instance is set up and ready
  (`503` before). A tenant not active gets only the end of sessions and access. The refresh and the reconciliation
  run per tenant whose instance runs; one queue and one worker for all tenants (a flood of one tenant's pushes delays
  the others', the end of sessions always first; about 3000 users with an open session per round of the refresh for
  all tenants together).
- **The thin proxy** (block 3, built 2026-12-29): at `<slug>.<domain>` every request but `/auth/launch` goes on to
  the tenant's ProjectForge (the port of the application), bodies and WebSockets streamed (another upgrade, e.g.
  `h2c`, as a plain request). ProjectForge's cookies and headers as they are, but: no `Domain` on a cookie (never one
  for all tenants' hosts), the connector's `Strict-Transport-Security`, `X-Content-Type-Options` and `X-Request-Id`,
  `frame-ancestors 'self'` and `SAMEORIGIN` where ProjectForge sends no policy or frame option (an error of Tomcat's
  before the filters). The host the tenant's in one spelling; every `X-Forwarded-*`, `Forwarded` and `X-Real-Ip` of
  the client dropped, the connector's set (ProjectForge takes them: `forward-headers-strategy=framework`; the client
  by the kit's `TRUSTED_PROXIES`, which must never cover the tenants' pods). Refused: the internal interface and the
  contract's paths of the direct mode (`404`, ProjectForge refuses them itself as well), a path Tomcat maps otherwise
  than Go decodes it (`;`, an escaped slash, backslash, percent or period: `400`); a host of no tenant `404`, a tenant
  not active `503`. The tenants' hosts are a table in memory (no query per request at the wildcard), loaded at most
  every 30 s, one load at a time, the last table answering for 5 minutes while the database fails; a call of the
  provisioning updates its tenant at once (another replica's within 30 s). A request has 30 minutes for its body and
  its answer (the kit's server a minute); slow clients are the ingress's to end (block 4).
- **The chart and the image** (block 4, built 2026-12-30): the connector's chart (`deploy/helm/projectforge-connector`
  of its repository): its pods (one port for the API and the proxy), the wildcard Ingress of the tenants' hosts (or
  one per slug), the API's paths for the Hub at the connector's own host (never below the domain: refused), its
  NetworkPolicy, the kit's admission policies of the tenants' namespaces, and a ClusterRole of the kinds of an
  instance only, Secrets created, patched and deleted by name, never read (pinned by tests, as is every variable the
  chart sets). No buffering of the ingress (Traefik's holds an answer until it is complete: ProjectForge's event
  streams, the chat's and the user's, never arrive); a slow client is ended by the read timeout of the ingress
  controller's entry point (60 s in Traefik 3 by default), the platform's. ProjectForge's image for the Hub:
  `docker/build-hub.sh` (the jar without the pinned plugins, refused with one), the Dockerfile unchanged: checked to
  start, be set up by the internal interface and start again as user 1001 with a read-only root file system (its
  home a volume, `/tmp` writable), its Postgres beside it.
- Open (block 2): a change of the configuration while a new instance sets up restarts its pod (its digest) and fails it (accepted:
  rare, the operator's change); the claim of the home created once (its class and size of the configuration for new
  instances only); **one key of S3 for the backups of every tenant in every tenant's namespace (H71): a blocker for
  production** (a key per tenant, or the backups written by the platform);
  the home isn't backed up (only the database: snapshots of the claim, or the files in S3).
- Open (block 4): an upload must reach the ingress within its entry point's read timeout (110 MB in 60 s needs about
  15 Mbit/s): a longer timeout of the platform's Traefik, or one for the tenants' hosts' entry point; the chart and
  both images not deployed yet (no environment's values, no registry, no CI); at the first install the admission
  policies may become active a moment after the connector's pod starts (Helm creates them last).

### C5, the outbox (begun 2026-12-30)

Decided 2026-12-30 by the user: on the contract as it is (section 9; change request D later). The platform mails a
notification, a subject of at most 200 characters and a link, to users of the tenant only, in its own design.

- **ProjectForge's part** (block 1, built 2026-12-30): in the Hub mode (the mode connector) `SendMail` sends nothing
  itself. A mail goes to the `MailOutbox` of the core instead (`MHubMailOutbox`), and `isConfigured` is true without a
  mail server. `T_PF_M_HUB_OUTBOX` (`V9.2.25.3`) gets one row per recipient that is an active user of the Hub. The
  recipients are read and the rows written after the commit of the caller's transaction (none after a rollback; a
  user created in it is found), on a connection of their own; a failure then is logged as `mail.sendFailed`.
  - **Recipients:** the users the mail is addressed to (`Mail.setTo(user)`, `setCC(user)`: `Mail.recipientUserIds`,
    a user without an address too). A plain address of `To` or `Cc` counts only if exactly one user that isn't
    deleted has it (any case, trimmed) and that one is of the Hub. An address several users share names none of them,
    so a user who sets a colleague's address gets none of the colleague's mails. The addresses put in by
    `setTo(user)` are never looked up as plain ones (the user may have another one by now).
  - **A row** holds the subject and the path of `Mail.link`. The subject loses `[ProjectForge]`, is cleaned as the Hub
    does (broken text dropped) and is cut to 200 code points. `Mail.link` is set by the notifications and the vacation
    mails; a link of another host, one the launch's rules (6.1) refuse or one with `..` anywhere (its query too)
    becomes no link, and the Hub opens the start page then.
  - **Dropped:** the body, the attachments, the invitation (ICS), and every recipient not an active user of the Hub
    (customers, external attendees, a mailbox like HR's or an operator's). A mail without such a recipient isn't
    written (`send` false; within a transaction `send` is true, the mail handed over) and is logged as
    `mail.outboxNoRecipient` (problem dashboard): the alerts to an operator's mailbox (error digest, jobs, a session
    mix-up) end there in this mode. Rows are kept 30 days.
  - **No code of a second factor by mail** (`My2FAService.isMail2FADisabledForUser`): the outbox delivers no body, so
    in the Hub mode the second factor is TOTP or WebAuthn, or the Hub's login (`trustedAmr`).
- **The internal interface, ids only** (the kit's outbox keeps no text of a user, `outbox.Insert`):
  - `GET /outbox?limit=` (1 to 500, default 100): the oldest rows not taken over, by key, with their `id` and
    `created`. It only reads.
  - `POST /outbox/ack` `{"ids"}`: marks the rows taken over (`taken`).
  - `POST /outbox/resolve` `{"ids"}`: when the platform fetches the entries, `user`, `subject` and `link` of the rows
    whose recipient is an active user of the Hub now (contract 9: entitled when fetched).

  There is no cursor: the keys come from a sequence, not in the order of the commits.
- **The connector's part** (block 2, built 2026-12-30, `outbox.go` of the connector):
  - **The copy:** every 30 s, for each active tenant whose instance runs, its pending rows are copied into the kit's
    outbox of the tenant, then marked taken over. The kit's rows hold the key and the time of the row only, no user
    text. `projectforge_data.outbox_taken` (key, time) copies a row once: a lost acknowledgement lists it again, two
    replicas copy at once. A key given again after a restore has another time, so it is a mail of its own.
  - **Bounds:** at most 50,000 mails of a tenant a day (the Hub's quota; the rest waits at ProjectForge). A round
    gives each tenant 20 s, four at a time, so an instance that hangs holds up no other. Rows not of the rules are left
    out and logged.
  - **The resolution:** when the platform fetches, the tenant's own instance answers recipient, subject and link,
    within 5 s. The platform's read transaction is open meanwhile, so the tenant's state and the slug and sealed
    secret of its instance are read by it (no connection of the pool more). The rows of a tenant gone, or without an
    instance or with one being made anew (its old mails are gone with its database), are passed over. A suspended or
    deleting tenant's are resolved too, and the platform decides (contract 4.1 keeps its outbox read; the Hub mails
    those of a product suspended while the tenant is active there, e.g. for an unpaid bill, and ends those of a
    tenant suspended at the Hub). In the cluster its instance is stopped then, so they answer 503 until it runs again,
    as does an instance not running for now (an upgrade, `failed`), one whose secret is missing or can't be opened, one
    not reached, a deployment without its instance configured, and a read before the connector's start (asked again,
    nothing passed over). With one instance of the deployment the tenant pinned must be the read's and the only one
    of its external id not purged (not a bundle). An entry whose recipient or subject isn't of the rules, or whose
    time differs (a restore), is passed over; a link not of them left out.
  - **The acknowledgement** at ProjectForge names key and time (`{"rows": [{"id", "created"}]}`): after a restore a key
    names another row, which stays pending.
  - **Contract 14.8** (branch `projectforge` of the Hub): the type `projectforge.mail`, one recipient per entry.
- **Open:**
  - Only the notifications, the vacation and the poll mails have a link so far; the others (orders, to-dos, booking
    grants, data transfer) open the start page.
  - `send` is true within a transaction even if after the commit no recipient is left (logged only); a caller that
    records "sent" (the delivery of a notification) would then record it too. None runs in a transaction today.
  - Some callers give up on a recipient without an address before `send` (polls, the app's notice, data transfer),
    and some address users by a plain address (data transfer, the birthday butler); these should address the user.
  - A mail sent in a new transaction nested in one that created its recipient doesn't find the recipient after the
    inner commit.
  - The alerts to an operator's mailbox (the security alert of a session mix-up, the error digest, the cron check) are
    dropped in this mode, reported once as `mail.outboxNoRecipient`: they need a way of their own (a platform's
    alerting).
  - Whether an object named in the subject may still be seen by the recipient is decided when the mail is written; at
    the fetch only the recipient's active state is checked.
  - A user of a production instance with an `idpExternalId` of another IdP (change request J) would count as a user
    of the Hub.
  - The link is the path below the url of the instance; one with a context path isn't supported (none in the Hub).
  - The connector calls ProjectForge while the kit's read of the outbox holds a transaction (5 s at most): a hook of
    the kit resolving after it would avoid that. Every replica copies (the key keeps it once; the daily bound may be
    passed by a page per replica). A 503 for a tenant (its instance upgraded, failed, or stopped while it is suspended)
    counts for the Hub's breaker of the whole product (5 in a row pause it 30 s, provisioning and events too): a
    rollout of many instances, or many suspended tenants with mails waiting, may trip it. Each 503 is an error in the
    kit's log too, and a suspended tenant's rows don't expire (the kit expires those of active tenants): one 503 an
    hour (the Hub's backoff) for as long as it stays suspended in the cluster.
  - With one instance of the deployment: a typo in `PROJECTFORGE_INSTANCE_TENANT` passes the real tenant's rows over
    (lost), where a missing instance answers 503; the issuer isn't pinned either (another issuer's tenant of the same
    external id, after the first one's purge, would get the instance's mails).
  - The vacationer is in `Cc` of every mail of a vacation, so they get each notification, without the body that told
    them apart.

### C6, end to end with the dev Hub (built 2026-12-30)

ProjectForge, its connector and the Hub on one machine, no containers:
1. A slot of ProjectForge with a database: `bin/pfDev.sh setup 5`, `bin/pfDev.sh run 5` once (its test data), stopped.
2. `bin/pfDev.sh run-hub 5`: the slot in the Hub mode (connector): no pinned or extra plugins (the CVE-Pilot refused),
   the session cookie `__Host-pf_session`, secure; the internal interface on `127.0.0.1:8180+slot`, its secret made once
   in `~/ProjectForge-5/m-hub/instance.secret` (owner only, never printed); the domain `http://127.0.0.1:8095`
   (the router's port, 8095 by `bin/hub.sh`), the application's port on the loopback only. The setup page is off in this
   mode, hence step 1; the database counts as one the connector didn't set up (`unknown`, a development instance) and
   works. The slot keeps the first tenant it is given: after `bin/hub.sh reset` (a new Demo GmbH, another id) it refuses
   every provisioning and launch (`409 tenant_conflict`), so the slot anew too (`pfDev.sh renew 5`, `run 5`, `run-hub 5`).
3. In the Hub's repository: `bin/hub.sh run --projectforge 5` (`PROJECTFORGE_CONNECTOR_DIR` the connector's checkout).
   It builds the connector with that checkout's kit (a `go.work` of its own), starts it in its single mode (an embedded
   Postgres of its own, the one instance the slot's, serving Demo GmbH, which alone books `projectforge`) and a dev
   router at `http://127.0.0.1:8095`, the ingress of operation: the connector's paths of 14.8 ("Base path") to the
   connector, every other to ProjectForge. Slots 1 to 4 are refused: their ports are hubdev's.

`127.0.0.1` and not `projectforge.localhost`: the kit takes plain http only at `localhost` or a loopback address, and
`localhost`'s cookies are the Hub's (cookies don't tell ports apart).

Run on 2026-12-30, by a script in place of the browser (the cookies `Secure` as a browser sends them to a loopback
address): the provisioning (the Hub: `active`), the launch of Ann (the admin group, a second factor) through
`/auth/launch`, `/auth/m-hub/enter` into `/next/` with a session of ProjectForge, her menus with the administration
(configuration, system, plugins, job monitor), Bob's without; a poll of Ann with Bob as attendee: its invitation as two
mails of the Hub (subject as text, the link by the Hub's `/open` to the poll's answer page); the logout at the Hub: the
session of ProjectForge refused within 2 s (`session.logout` to the connector). Found and fixed: every call of the
connector on the internal port was logged as a suspicious request (`LoggingFilter`, a warning every 30 s and read by
fail2ban); known now on that port only (on the port of the application `MHubInternalPortFilter` answers `404` before
the logging, unlogged as before).

The kit also serves `PUT /api/v1/me/preferences`, which 14.8's row "Base path" doesn't name (it names `GET
<base>/api/v1/me` only): the dev router takes everything below `/api/v1/me/` as the connector's, the contract's row is
to be completed (with the change request on ProjectForge's own `/api/v1/me` there). A call of the internal interface with
a wrong secret on the internal port is logged as a security warning (only there; on the application's port, where anybody
may knock, it is refused unlogged). Checked in the run: the connector's calls no longer logged, a wrong secret on the
internal port a warning of the security log.

Open of the logging (a review, low): a probe below `/internal/m-hub/` on the internal port that never reaches the
interface (a path not mapped, a wrong method) is no longer logged; the address logged for a wrong secret there can be
forged by `X-Forwarded-For` if `projectforge.security.trustedProxies` covers the network of the pods (as every line of
the security log).

Open: the run by hand (no test of the Hub runs it; the dev router and the flags of hubdev are tested); the cluster mode
(an instance per tenant) is the kind cluster's of the connector, not this; a run in a browser (the cookies on a loopback
address, the next frontend through the router).

### Contract 4.1, the gate (built 2026-12-30)

Rule 4.1 [Entwurf] of the contract, "the hosts of the tenants tell nothing": without a valid credential of the host's
tenant every host of a tenant answers alike, whether a tenant has it and whatever its state. The connector can't
check ProjectForge's sessions and tokens, so:

- **The gate** (connector, `gate.go`): the cookie `__Host-pf_gate`, set at the handover of a launch and at the app's
  web session (`POST /rs/appAuth/webSession`, for its WebView); an HMAC of the slug, the tenant's id and the expiry
  (10 hours) by a key derived from the kit's `SESSION_KEY`, never passed on to ProjectForge. With it a request goes on
  as before (the state of the instance shown: `503`, `404`).
- **Without a credential** the proxy answers before it looks the tenant up, alike at every host: a page `303` to the
  kit's `/auth/login` (on to the platform, 6.1 item 6), a client of CardDAV `401` with `Basic` (its `OPTIONS` and
  discovery answered by the connector), the status read by the app before its first login the connector's constant,
  anything else `401`; a path not in its one spelling `400`. So ProjectForge's assets, logos and the external access
  of the data transfer need the gate (open points).
- **ProjectForge's tokens** (its API keys, the app, REST clients, CardDAV, the calendar subscriptions, the images of
  addresses, the code of the app) go on only on the routes where ProjectForge checks them. ProjectForge marks an
  answer to a credential it took with `X-Pf-M-Hub-Authenticated` (`CredentialMark`, in the mode connector only; at
  `RestAuthenticationUtils.doFilter`, `ApiKeyAuthenticationFilter`, `CardDavService`, `ContactImagePublicRest`,
  `AppAuthPublicRest`); the connector passes on only a marked answer and answers any other by its own `401` (fail
  closed: a refusal of the firewall, of a filter before the authentication or of the binding of a body is never
  ProjectForge's to mark), not before 250 ms after the start.
- **Reviews:** a review and a security review by fresh agents found that marking the refusals failed open (answers
  before the authentication), the app's WebView without a gate, CardDAV's `PROPFIND /` and `/principals`, a slug given
  again, 100-continue and the draining of a body, non-canonical paths, the calendar's key in a log line, timing; the
  security review of the fixes a second `100 Continue` of ProjectForge's passed on, the size of the app's code in the
  body, the deadlines set after the lookup, a `503` of an upstream not made; fixed, or listed as open below.

### Plan of the connector

| # | Content | Where |
|---|---|---|
| C1 | The internal interface of ProjectForge (users, groups, memberships, system groups, tickets, end of sessions), authenticated by the secret of the instance; the proof of concept's mirror and session check behind it; tests of both halves | ProjectForge, done |
| C2 | The connector's skeleton on the kit: product `projectforge` (contract 14.8 [Entwurf]), roles (the system groups, `ADMIN` = `PF_Admin` the admin role; the role mapping the platform's, by the admin manifest of contract 16), conformance A and B | connector (`Micromata-Hub-Products/ProjectForge`) and Hub (branch `projectforge`: 14.8, the product bookable, its module path in the lists of `internal/enforce` (H41), conformance, open point Prod23): done 2026-12-27 |
| C3 | Launch and login handover (ticket in a cookie, `303` to `GET /auth/m-hub/enter`, 14.8), events to the internal interface, the refresh of the sessions, the daily reconciliation pushing the mirror | done (ProjectForge's part 2026-12-27; the connector's handover, provisioning, events, refresh and reconciliation 2026-12-28, see above) |
| C4 | Instances per tenant: the reconciler (template OpenProject), ProjectForge's image and configuration (the operator's, see the open point on the configuration), Postgres per tenant, the thin proxy; the setup empty or with test data, the test data replaceable by a production instance (open point, change request J) | connector; begun 2026-12-28 (ProjectForge's part built, see above) |
| C5 | The outbox: ProjectForge's mails as entries, the kit's resolver (change request D later) | both; begun 2026-12-30 (ProjectForge's part built, see above) |
| C6 | `bin/hub.sh run` with ProjectForge (`hubdev`, `devenv`), end to end | Hub (`bin/hub.sh run --projectforge <slot>`) and ProjectForge (`bin/pfDev.sh run-hub <slot>`): done 2026-12-30, see above |

## Decisions (2026-12-13)

- **One deployment per tenant.** ProjectForge is single-tenant: one instance (container and database) belongs to
  exactly one tenant of the Hub. A second tenant is refused (409).
- **Users and groups are mirrored**, the Hub is their master; in ProjectForge they are read-only. **Hub users only:**
  no password login in this mode.
- **Login by launch (6.1) and by OIDC (6.2)**, both; OIDC after change request E (14.8 says so).
- **Authorization stays ProjectForge's** ("the product authorizes"): the system groups (`PF_Admin`, `PF_Finance`, …)
  are the roles, mapped to groups of the Hub (role mapping, 5.3); the admin group of the provisioning gets `PF_Admin`.
  User rights and the access of the structure tree are given to the mirrored users and groups.
- **2FA:** a login at the Hub counts as the second factor only if configured (`trustedAmr`), as `ssoAmrValues` today.
- **Mails go through the outbox (9)**: ProjectForge doesn't send them itself in this mode.

## Proof of concept (first, inside ProjectForge; superseded in part by the architecture above)

Before the phases below, a proof of concept, the smallest path through (decided 2026-12-13):
1. The Hub creates the tenant in ProjectForge (provisioning).
2. A user clicks on ProjectForge at the Hub and is logged in by the launch: the user and its groups mirrored, the
   members of the admin group of the tenant in `PF_Admin`.
3. A logout or a deactivation at the Hub ends the session (events).

Not in the proof of concept: OIDC, the outbox, the directory client (refresh every 5 minutes, full reconciliation),
the page of the role mapping, the app, the read-only user pages.

State (2026-12-13): built and tested inside ProjectForge (`MHubPocTest`, the Hub simulated by `TestHub`); the run
against the real Hub is open.
- `V9.2.25.1__RELEASE-MHub.sql` (planned for 9.2.24, renamed after its release): the tenant binding, the mirrored groups (a mapping table, `GroupDO` unchanged), the
  token ids seen, the logouts. Users by `PFUserDO.idpExternalId` (no IdP sync in the Hub mode).
- `MHubProvisioningRest` (`/api/v1/platform/tenants/…`, excluded from the api keys: `ApiPaths.PLATFORM`,
  `ApiEndpointScopeTest` allows only this module there), `MHubLaunchRest` (`POST /auth/launch`), `MHubEventsRest`
  (`POST /platform/v1/events`), `MHubMirrorService` (as the system admin pseudo user: the history of a group
  assignment needs a user), `MHubSessionCheck` (a `SessionValidityCheck` of `LoginService`, new in the core).
- The login page leads to the Hub (`SsoLoginConfig`: the Hub's url as the SSO url, no password login at all; with
  `passwordLoginUsers` the start fails, decided 2026-12-27 by the user: no emergency access outside the Hub); the Hub
  mode refuses to start with LDAP or IdP as `login.handlerClass`.
- Hints of events (`user.changed`, `user.reactivated`, `group.renamed`, `membership.changed`) are taken at the next
  launch of the user: no directory client yet.

Learnings for the contract so far (see the change requests H and I):
- The paths of the provisioning and the outbox (`/api/v1/platform/…`) lie in the namespace of the product's own api;
  ProjectForge had to carve them out of its api of api keys.
- There is no code for "this deployment serves another tenant" (409 `transition_not_allowed` for now).

## Phases

| # | Content | State |
|---|---|---|
| 1 | Module, configuration, the verifier of the tokens (`access`, `system`, `launch`, `event`; 3.1 to 3.5, 3.7) and the JWK Set cache, checked against the golden files (`src/test/resources/golden/`, vendored) | done |
| 2 | Flyway (tenant binding, external ids of users and groups, jti, logouts, role mapping, outbox) with the entities; provisioning (`/api/v1/platform/tenants/…`) and events (`/platform/v1/events`); mirror; role mapping | open |
| 3 | Launch (`/auth/launch`, origins and targets of `golden/launch-token.json`), the registry of sessions, logout, refresh by the directory (client token, `/.well-known/jwks.json`); full reconciliation | open |
| 4 | OIDC (after change E), the login page in this mode, the app | open |
| 5 | Outbox in place of SMTP (B12f of the Hub; change D later) | C5 |

The verifier is a port of the CVE-Pilot's (`service/internal/auth`: `jws.go`, `jwks.go`, `platform.go`, `event.go`),
rule by rule; JSON by a strict reader of its own (no member twice, integers by their text, valid UTF-8, depth 8),
signatures by the JCA (ES256 in P1363 form, the point on the curve checked; RS256 2048 to 8192 bits). The golden files
are written for `cvepilot`; the verifier takes the product as a parameter. When the golden files change, copy them
again from `golden/` of that repository.

`/api/v1/*` is the api of machine clients (`ApiKeyAuthenticationFilter`): `/api/v1/platform/*` of the contract has to
be excluded from it (phase 2).

## Open points

- **The hosts of the tenants tell nothing, what is left** (contract 4.1; built 2026-12-30, see "Contract 4.1, the gate"
  above):
  - in the cluster mode, ProjectForge's routes without any credential are reachable only with the connector's gate
    (decided 2026-12-30 by the user): the external access of the data transfer (people outside the platform) doesn't
    work, it needs a credential the connector can tell. The status the app reads before its first login
    (`GET /rsPublic/systemStatus`) is the connector's own, the same at every host (`appname`, `appLoginPath`; decided
    2026-12-30 by the user). The platform launches into the tenant of its own session (6.1 item 6): a user who typed
    the host of tenant A in the app but has a platform session of tenant B gets a code of B, refused at A (fails
    closed, but an unclear failure for the user);
  - timing beyond the floor of 250 ms (ProjectForge slower than it, a cold start, an instance's dial up to 5 s, one that
    hangs up to the deadline of 30 minutes) still tells; better: the host's entry not ready from the reconciler's
    state, refused at the floor without a dial;
  - the app's WebView after the gate's 10 hours: its pages lead to `/auth/login` and on to the platform, which the app
    doesn't take for its login page (it would renew its web session, a new gate with it): the app to treat the
    host's `/auth/login` as its login;
  - refused now by failing closed (no mark of ProjectForge's): CardDAV's `PUT` (ProjectForge's `503` before the
    check, the client asks for its password again), REST clients with the token in the query, `HEAD` of an image of
    an address;
  - the connector and a ProjectForge that marks (`CredentialMark`) ship together: an older ProjectForge gets every
    token refused;
  - the gate is `SameSite=Lax` and the tenants' hosts are of one site: a page of another tenant's host may learn by
    its loads (or timing) whether the visitor has a gate of a given host (a membership, not a customer list). A
    registrable domain per tenant or the domain on the Public Suffix List would end it;
  - the connector's own routes of 14.8 at the tenant's host (`/auth/logout`, `/auth/backchannel-logout`,
    `/api/v1/me`, `…/navigation`, `…/logo/…`) are not served there (only the launch and the login);
  - contract 14.8 names neither the gate's cookie nor the mark (`X-Pf-M-Hub-Authenticated`) yet.
- **The configuration of a hosted tenant.** Which settings belong to the operator and must not be changed by the
  customer, which ones its admin may change, and how? They are a possible way to attack the server:
  - `projectforge.properties`: paths (`logoFile`, resource directories), the mail server, external urls (SSRF), the
    CSP and the security headers, `login.handlerClass`, the 2FA exemptions (`exemptUsers`), `m-hub.*` itself;
  - the configuration in the database (the admin page "Configuration");
  - what gives a `PF_Admin` code or access on the server: scripting (Groovy/Kotlin; `ScriptDao` lets `PF_Finance` and
    `PF_Controlling` run scripts, code in the tenant's instance; off in the Hub mode since C3, the formulas of the
    business assessment too), plugins, the file store, imports and exports.

  Proposal: in the Hub mode everything of `projectforge.properties` is the operator's; the customer changes only what
  is released explicitly; scripting off or in a sandbox.
- **Scripts in the Hub mode** (2026-12-27, the user: an important function of ProjectForge): off for now. A script runs
  as code in the instance and reads what it can: the secret of the internal interface (it could act as the connector:
  make users, give itself any role), the credentials of its database, the operator's mail server, the network. Once an
  instance is isolated (C4: a namespace of its own, a NetworkPolicy, no service account token, no secret shared with
  other tenants, the internal interface unable to reach beyond the instance) a script endangers its own tenant only;
  then scripts could be allowed again by the operator per instance, to `ADMIN` only (not `FINANCE`, `CONTROLLING`).
  A sandbox (a restricted Groovy, a separate process) is the alternative.
- **An instance with test data** (2026-12-28, the user): the setup of an instance offers "with test data" beside
  "empty"; the test data can be dropped at any time and replaced by a production instance. Proposal (C4):
  - The setup by the connector runs the existing setup of ProjectForge (`SetupService`, `SetupTarget.TEST_DATA` or
    `EMPTY_DATABASE`; built with C4, `POST /internal/m-hub/setup`); no password for the sample users (they are local
    users, who can't log in in the Hub mode; they own the sample timesheets, leaves, orders). The Hub users log in as
    always and see the data by their roles.
  - **Replaced, not cleaned up:** "to production" means a new database (dropped, created, set up empty), then the
    mirror pushed again; the role mapping is the platform's and stays. Deleting the test data selectively would leave
    remains (history, attachments, the index, caches).
  - **One way only:** the instance knows its mode (test data or production, set by the setup). Only an instance with
    test data can be replaced this way; a production instance is never dropped by this action (that stays the
    operator's: deprovisioning, B). The Hub asks before (the tenant's name typed in).
  - Shown in ProjectForge as a test system (a banner), so test data isn't taken for real data.
  - Still open:
    - the mails of an instance with test data (the sample addresses aren't real ones): none, or only to Hub users;
    - who chooses the test data: the tenant admin at booking, or the operator (change request J);
    - the scale of the test data (`projectforge.testdata.scale`).

## Change requests to the contract and the Hub

**Contract**
- **A. Section 14.8 ProjectForge** (written 2026-12-27 as [Entwurf], branch `projectforge` of the Hub): id
  `projectforge`, its `typ` values and scopes (`provision`, `outbox`), the roles `ADMIN`, `FINANCE`, `CONTROLLING`,
  `HR`, `MARKETING`, `ORGANIZATION`, `PROJECT_MANAGER`, `PROJECT_ASSISTANT` (ProjectForge's system groups, none
  including another; short ids as OpenProject's, `projectforge_roles` names the product), the role mapping the
  platform's (admin manifest, 16), an instance per tenant (`url`, `instance`), ProjectForge's own API keys, no MCP, no
  bundle; the id `projectforge` on purpose the same as the issuer and the tenant of the CVE-Pilot's bundle (3.6, 14.1),
  kept apart by the profiles.
- **B. A product deployed per tenant:** a second tenant refused with 409; "purged" means the operator deletes the
  deployment (the product can't purge its own database).
- **C. Listing the users and groups of a tenant** (a minor version, e.g. `GET /directory/v1/users?cursor=` and
  `…/groups?cursor=`): ProjectForge needs every employee (leave, timesheets, reports), not only those who logged in;
  7.2 excludes such a listing so far. Without it: paging `visible-users` and `visible-groups` with an empty `q`,
  which fits only the Hub's present rule (every user sees all).
- **D. Outbox types for the mails of ProjectForge:** html body, attachments (ICS, PDF), recipients outside the tenant
  (customers, external attendees of invitations) — or these written down as an exception.
- **E. OIDC (6.2) and persons:** the `sub` of ZITADEL is the person, the directory knows the user in the tenant (another
  id in every tenant). The ID token needs a claim with the user id in the tenant (and `tenant`), set by the platform.
- **F. Optional:** `amr` and `auth_time` in the launch token, so that a login at the Hub can count as 2FA.
- **G. Branding (logo) per customer:** a customer has a logo of its own, the same in every product. Today the operator
  sets the logo of ProjectForge by a file (`projectforge.logoFile`, `logoFileDark`, `export.logoFile`). Proposal: the
  customer uploads it at the Hub, which gives it to the products (a field `branding` of the provisioning,
  `PUT …/tenants/{id}`, or an endpoint `GET /branding/v1/logo` of the Hub); the product takes it without a file or a
  property. The alternative, an upload of the logo in every product, is the worse one.
- **H. The paths of the platform below a prefix of its own,** e.g. `/platform/v1/tenants/…` and
  `/platform/v1/outbox` like the events (`/platform/v1/events`): `/api/v1/…` is where a product has its own api.
- **I. An error code for a deployment serving another tenant** (e.g. 409 `tenant_limit`), with B.
- **J. Test data at the setup of an instance** (see the open point): a choice at booking or in the provisioning
  (e.g. `"sample": true` at `PUT …/tenants/{id}`), and an action of the tenant admin "replace the test data by a
  production instance", confirmed, offered only while the instance has test data; the product (connector) reports the
  mode.

**Hub**
- A base url per tenant and product (today `HUB_PRODUCTS=<id>=<url>` for all tenants): provisioning, events, launch
  and outbox go to the url of the tenant; the client token of the directory is matched per deployment (`iss`).
- A launch with a `target` started by the product (a deep link of a mail without a session).
- A ZITADEL action or claim mapping for products logging in by OIDC (open point 46, E), and a client per instance.
- B12f (the outbox pulled and sent as mail), with the types of D; the listing of C.
