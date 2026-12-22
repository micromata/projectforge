# Developer documents

Working documents for developers: reference notes and plans that are not for users or administrators.
The documentation for users and administrators is on the website (`site/`, https://projectforge.org).

| Document                                              | Kind      | Status                                                                                |
| ----------------------------------------------------- | --------- | ------------------------------------------------------------------------------------- |
| [api-keys.md](api-keys.md)                            | Reference | Api keys of users and the api for machine clients (`/api/v1`), adding a scope          |
| [next/](next/README.md)                               | Reference | Architecture, page concept, list paging and open points of the Next.js frontend       |
| [deployment.adoc](deployment.adoc)                    | Reference | Release and publish process (`bin/pfDev.sh release`, `publish`)                       |
| [HOWTO-TEST-GATEWAY.md](HOWTO-TEST-GATEWAY.md)        | Reference | Testing the gateway instance locally and on a server                                  |
| [lanes-and-planes.md](lanes-and-planes.md)            | Reference | Lanes & Planes ExtAPI: findings, configuration, checklist for a first push (live) |
| [notification-rules.md](notification-rules.md)        | Reference | Adding a rule type of the notification system (handler, params, texts, tests)          |
| [external-plugins.md](external-plugins.md)            | Reference | Plugins built in a repository of their own and shipped as binary (CVE-Pilot)          |
| [m-hub.md](m-hub.md)                                  | Plan      | ProjectForge as a product of the Micromata Hub: a Go connector on the Product Kit, ProjectForge behind it (plan C1 to C6); proof of concept inside ProjectForge, change requests |
| [external-apps.md](external-apps.md)                  | Reference | Apps with a binary of their own, started, supervised and passed through by ProjectForge |
| [file-store.md](file-store.md)                        | Reference | File store (`projectforge-files`), start-up guard for the former JCR; few open points |
| [major-upgrades.md](major-upgrades.md)                | Plan      | Spring Boot 4 / Hibernate 7 done; Jackson 3 and the remaining majors open             |
| [kost2-reallocation.md](kost2-reallocation.md)        | Plan      | Retroactive Kost2 reallocation of accounting records; phases 1–3 done (experimental), 4–5 open |
| [invoice-from-order.md](invoice-from-order.md)        | Done      | "Create invoice" from an order and per position, with invoice template; button per payment schedule entry open |
| [finance-requests.md](finance-requests.md)            | Plan      | Finance wishes: steps 1, 3, 4 (without payment schedule button), 6 done; debtor on the order, wizard open |
| [backup-encryption.md](backup-encryption.md)          | Proposal  | Encrypting backups with `age`; not implemented                                        |
| [digital-business-card.md](digital-business-card.md)  | Reference | Digital business cards: QR/vCard, photo (token url) and Apple Wallet pass; few open points |
| [app-api-deprecations.md](app-api-deprecations.md)    | Reference | Fields and endpoints the published app still reads, kept for it; when they can go     |
| [mobile-app.md](mobile-app.md)                        | Reference | Mobile app (React Native): app login via browser + PKCE, web session, SSO proxy, push, compatibility |
| [reviews/pr-391-mcp-server.md](reviews/pr-391-mcp-server.md) | Review | PR #391 remote MCP server: findings, open                                       |
| [requirements/](requirements/)                        | Plans     | Specifications: chat (in implementation); the CVE-Pilot ones are in its backend repository               |
| [website-screenshots/](website-screenshots/README.md) | Tooling   | Scripts that shoot the website screenshots, sample chat of the app store screenshots  |
| [logo/](logo/README.md)                               | Assets    | Master SVGs of the ProjectForge logo and the script rendering every logo asset        |
| [misc/](misc/)                                        | Assets    | nginx example configuration, forecast probabilities fixture                           |
