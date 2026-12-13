# ProjectForge as a product of the Micromata Hub

The Micromata Hub is a platform after the platform contract (`docs/platform-contract.md` in the repository of the
CVE-Pilot, 1.0-draft): it owns tenants, persons, users, groups and the login (ZITADEL), and embeds products by the
contract only. The CVE-Pilot is the first product; ProjectForge is meant to be the second, id `projectforge`. The
integration is also a test of the contract: where ProjectForge doesn't fit without a change, the change is requested
below, not worked around.

Code: module `projectforge-m-hub`, package `org.projectforge.m_hub`; configuration `projectforge.m-hub.*`
(`MHubConfig`), off by default.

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

## Proof of concept (first)

Before the phases below, a proof of concept, the smallest path through (decided 2026-12-13):
1. The Hub creates the tenant in ProjectForge (provisioning).
2. A user clicks on ProjectForge at the Hub and is logged in by the launch: the user and its groups mirrored, the
   members of the admin group of the tenant in `PF_Admin`.
3. A logout or a deactivation at the Hub ends the session (events).

Not in the proof of concept: OIDC, the outbox, the directory client (refresh every 5 minutes, full reconciliation),
the page of the role mapping, the app, the read-only user pages.

State (2026-12-13): built and tested inside ProjectForge (`MHubPocTest`, the Hub simulated by `TestHub`); the run
against the real Hub is open.
- `V9.2.24.1__RELEASE-MHub.sql`: the tenant binding, the mirrored groups (a mapping table, `GroupDO` unchanged), the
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
- **A. Section 14.2 ProjectForge:** id `projectforge`, its `typ` values and scopes (`provision`, `outbox`), the roles
  (the system groups), session cookie and base path, no bundle, one tenant per deployment.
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
