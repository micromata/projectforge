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
- **The browser talks to ProjectForge directly** after the login, not through a proxy: the app, api keys, the CalDAV
  and WebSockets keep working. Only the paths of the contract (`<url>/auth/launch` and what the kit serves) are routed
  to the connector, on the origin of the instance.
- **The login:** the Hub's launch reaches the connector (`/auth/launch`, checked by the kit); the connector mirrors the
  user into ProjectForge (internal interface), asks it for a one-time ticket (single use, 30 s, bound to the user) and
  answers a page posting the ticket to ProjectForge (`POST /auth/m-hub/enter`, same origin); ProjectForge redeems it
  and makes its session (`LoginService.internalLogin`). A logout or deactivation at the Hub reaches the connector as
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
- `PUT /tenant` `{"id", "name", "status"}` (`active`, `suspended`, `deleting`): the one tenant of the instance (another
  id 409); sessions and logins only while it is active.
- `PUT /users/{id}` `{"name", "email", "active", "groups": [{"id", "name"}], "roles": ["PF_Admin", …]}`: the user
  created or updated (`HubUser`, `MHubMirrorService.syncUser`), its mirrored groups and its system groups set to those
  given (the roles are the connector's, from the kit's role mapping); a deleted user stays deleted; deactivated: its
  sessions end. `DELETE /users/{id}`: pseudonymized, its sessions end.
- `PUT /groups/{id}` `{"name"}`, `DELETE /groups/{id}`.
- `POST /sessions/end` `{"user"}` or `{"sid"}`.
- `POST /tickets` `{"user", "sid", "target"}`: a ticket of the login (`MHubTicketService`: 32 random bytes, kept by
  their hash in memory, single use, 30 s); the connector's page posts it to `POST /auth/m-hub/enter` (`MHubEnterRest`:
  `Sec-Fetch-Site: same-origin` or an `Origin` of the request's host, a form, the ticket once; a new session, 303 to the
  target by the rule of 6.1).
- The login page leads to `/auth/login` (the kit's, on to the Hub).
- Operation: `internal-port` with `internal-address` `127.0.0.1` when the connector runs as a sidecar in the pod of
  the instance, else a NetworkPolicy lets only the connector in; without a port ProjectForge warns at the start
  (development only). The secret is checked at the start; as a Kubernetes Secret mounted with `defaultMode: 0400`
  and without `fsGroup` (0644 or 0440 are refused).
- The Hub owns the memberships of every system group (`PF_Admin`, `PF_Finance`, …) and of the mirrored groups, and
  whether a user is active: an assignment or a deactivation by an admin of ProjectForge is undone by the next sync
  (for the admin guide). The rights of a user (`UserRightDO`) and the access of the structure tree stay ProjectForge's.
- The logout of the Hub ends every session of its user (`MHubSessionCheck` by `idpExternalId`), not only those of a
  ticket. A deleted user stays deleted (marked deleted, out of the Hub's groups; a later `PUT` changes nothing).

Review (a fresh agent on the diff, 2026-12-22), found and fixed: a deleted user brought back by a later `PUT` (it was
pseudonymized, not marked deleted), a launch of the mode direct undoing a deactivation arriving at the same time (the
check now under the lock of the mirror), the interface on the public port without a warning (now warned, checked in
the endpoints as well, `internal-address`, the filter first), the secret checked only at the first call (now at the
start), a warning logged for every refused call (now debug), a logout row at every sync of an inactive user (now at
the change only), a session of another login of a Hub user surviving its logout (now by `idpExternalId`).

Open for C3: whether the kit lets a product run its own step after the launch (the connector mirrors the user and asks
for the ticket there) or the connector wraps the kit's launch route.

### Plan of the connector

| # | Content | Where |
|---|---|---|
| C1 | The internal interface of ProjectForge (users, groups, memberships, system groups, tickets, end of sessions), authenticated by the secret of the instance; the proof of concept's mirror and session check behind it; tests of both halves | ProjectForge, done |
| C2 | The connector's skeleton on the kit: product `projectforge` (contract 14.x), roles (the system groups, `PROJECTFORGE_ADMIN` = `PF_Admin` the admin role), conformance A and B | connector (`Micromata-Hub-Products/ProjectForge`): skeleton done 2026-12-22; open: the section 14.x, the product in the Hub, its module path in the lists of `internal/enforce` of the Hub and the kit (H41), conformance |
| C3 | Launch and login handover (ticket, `POST /auth/m-hub/enter`), events to the internal interface, the daily reconciliation pushing the mirror | both |
| C4 | Instances per tenant: the reconciler (template OpenProject), ProjectForge's image and configuration (the operator's, see the open point on the configuration), Postgres per tenant | connector |
| C5 | The outbox: ProjectForge's mails as entries, the kit's resolver (change request D) | both |
| C6 | `bin/hub.sh run` with ProjectForge (`hubdev`, `devenv`), end to end | Hub |

## Decisions (2026-12-13)

- **One deployment per tenant.** ProjectForge is single-tenant: one instance (container and database) belongs to
  exactly one tenant of the Hub. A second tenant is refused (409).
- **Users and groups are mirrored**, the Hub is their master; in ProjectForge they are read-only. **Hub users only:**
  no password login in this mode.
- **Login by launch (6.1) and by OIDC (6.2)**, both.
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
- The login page leads to the Hub (`SsoLoginConfig`: the Hub's url as the SSO url, no password login but for
  `passwordLoginUsers`); the Hub mode refuses to start with LDAP or IdP as `login.handlerClass`.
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
| 5 | Outbox in place of SMTP (after change D and B12f of the Hub) | open |

The verifier is a port of the CVE-Pilot's (`service/internal/auth`: `jws.go`, `jwks.go`, `platform.go`, `event.go`),
rule by rule; JSON by a strict reader of its own (no member twice, integers by their text, valid UTF-8, depth 8),
signatures by the JCA (ES256 in P1363 form, the point on the curve checked; RS256 2048 to 8192 bits). The golden files
are written for `cvepilot`; the verifier takes the product as a parameter. When the golden files change, copy them
again from `golden/` of that repository.

`/api/v1/*` is the api of machine clients (`ApiKeyAuthenticationFilter`): `/api/v1/platform/*` of the contract has to
be excluded from it (phase 2).

## Open points

- **The configuration of a hosted tenant.** Which settings belong to the operator and must not be changed by the
  customer, which ones its admin may change, and how? They are a possible way to attack the server:
  - `projectforge.properties`: paths (`logoFile`, resource directories), the mail server, external urls (SSRF), the
    CSP and the security headers, `login.handlerClass`, the 2FA exemptions (`exemptUsers`), `m-hub.*` itself;
  - the configuration in the database (the admin page "Configuration");
  - what gives a `PF_Admin` code or access on the server: scripting (Groovy/Kotlin), plugins, the file store, imports
    and exports.

  Proposal: in the Hub mode everything of `projectforge.properties` is the operator's; the customer changes only what
  is released explicitly; scripting off or in a sandbox.

## Change requests to the contract and the Hub

**Contract**
- **A. A section 14.x ProjectForge** (14.1 to 14.7 are taken): id `projectforge`, its `typ` values and scopes
  (`provision`, `outbox`), the roles `PROJECTFORGE_ADMIN`, `_FINANCE`, `_CONTROLLING`, `_HR`, `_MARKETING`,
  `_ORGANIZATION`, `_PROJECT_MANAGER`, `_PROJECT_ASSISTANT` (ProjectForge's system groups, none including another),
  session cookie and base path, an instance per tenant (`url`, `instance`), no bundle. To be written down: the id
  `projectforge` is on purpose the same as the issuer and the tenant of the CVE-Pilot's bundle (3.6, 14.1); the
  profiles keep them apart (`aud` `projectforge` and the `typ` of the platform's profiles here, `iss` `projectforge`
  with `aud` `cvepilot` there).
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

**Hub**
- A base url per tenant and product (today `HUB_PRODUCTS=<id>=<url>` for all tenants): provisioning, events, launch
  and outbox go to the url of the tenant; the client token of the directory is matched per deployment (`iss`).
- A launch with a `target` started by the product (a deep link of a mail without a session).
- A ZITADEL action or claim mapping for products logging in by OIDC (open point 46, E), and a client per instance.
- B12f (the outbox pulled and sent as mail), with the types of D; the listing of C.
