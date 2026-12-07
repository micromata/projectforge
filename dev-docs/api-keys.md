# API keys and the api (`/api/v1`)

Per user api keys for scripts and other machine clients. A key acts as its user, limited to the scopes it was
given, and never with more rights than the user has at the moment.

## Pieces

| Piece | Where | What |
| --- | --- | --- |
| `ApiKeyDO`, `ApiKeyDao` | `projectforge-business/.../business/user/apikey/` | One row per key (`T_PF_API_KEY`), only the SHA-256 hash of the key; no `BaseDao`, no history (like `StayLoggedInTokenDO`) |
| `ApiKeyService` | same | Create (validation), authenticate, revoke; `projectforge.apiKeys.maxValidityDays` |
| `ApiKeyScope` | same | The catalog of scopes; `isGrantableTo(user, accessChecker)` |
| `ApiKeyAccess` | same | Key id and effective scopes, in `UserContext.apiKey` of an api request only |
| `ApiKeyAuthenticationFilter` | `projectforge-rest/.../rest/api/` | Registered for `/api/v1/*` (`WebXMLInitializer`, not in gateway mode): `Authorization: Bearer pf_…`, nothing else |
| `ApiKeyScopeInterceptor`, `@ApiKeyScopeRequired` | same | Deny by default: an endpoint without a scope annotation, or a key without the scope, gets 403 |
| `MyApiKeysRest` (`/rs/myAccount/apiKeys`), `ApiKeyAdminRest` (`/rs/apiKeys`) | `projectforge-rest/.../rest/apikey/` | Management: own keys (create needs a fresh 2FA), all keys for admins (list, revoke) |
| next | `components/features/api-keys/`, `lib/rs/api-keys.ts`, `/next/apiKeys` | Card in My account, admin page |

## Rules

- **A key is accepted only under `/api/v1`.** `/rs`, DAV, the calendar export and the web pages know nothing of it,
  and the api ignores sessions and all other tokens. So the scopes can't be bypassed through an endpoint that checks
  only the user's rights.
- **Effective rights = scopes of the key ∩ rights of the user.** The scope is checked by the interceptor, the user's
  rights by the endpoint as usual (DAO access checks of the logged-in user, which is the key's user). On every
  request the user is taken fresh from the `UserGroupCache` (deactivated/deleted → 401) and the scopes are narrowed
  to those still grantable to the user.
- **Failed authentications** are written to the security log, but not counted by `LoginProtection`: its per ip
  counter is shared with the normal login, so a forgotten script polling with a revoked key would lock everybody
  behind the same NAT out. Guessing a key (256 random bits) is hopeless anyway.
- **Refused besides an unknown key:** expired, user deactivated/deleted or restricted (`restrictedUser`), client ip
  not in `allowedIps`. At most `ApiKeyService.MAX_KEYS_PER_USER` (20) keys per user; a name with control characters
  is refused (forged log lines).
- **Password change:** the keys stay valid (like the tokens of GitHub or GitLab); the change password page says so
  and points to the revocation.
- **2FA:** creating a key always needs a fresh second factor (`MyApiKeysRest`); the admin endpoints are registered for
  the shortcuts `ADMIN` (list) and `ADMIN_WRITE` (revoke) in `ProjectForge2FAInitialization`.
- **Ip restriction** (`ApiKeyDO.allowedIps`, `org.projectforge.web.IpRanges`) relies on `WebUtils.getClientIp`, i.e.
  on `projectforge.security.trustedProxies`.

## Adding a scope and its endpoint

1. A constant in `ApiKeyScope` with its i18n key (`user.apiKey.scope.<NAME>` and `.description`, English and German)
   and the check whether a user may grant it, e. g. for reading the order book
   `{ user, accessChecker -> accessChecker.hasReadAccess(user, UserRightId.PM_ORDER_BOOK, false) }`. Never rename a
   constant: the name is stored.
2. An endpoint under `ApiPaths.V1` with `@ApiKeyScopeRequired(ApiKeyScope.<NAME>)` and `@AccessChecked`. It reads
   through the DAOs with access checks (never `checkAccess = false` on data of others), so the user's rights apply.
   Prefer DTOs of their own over the internal ones of `/rs`: the api is a published contract, a breaking change
   goes into a new version.
3. Tests: the endpoint refused without the scope and for a user without the right (`TEST_USER`), allowed for the
   user it is meant for. `ApiEndpointScopeTest` (projectforge-application) fails for an api endpoint without scope.
