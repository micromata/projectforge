import type { NextConfig } from "next";
import { existsSync, readFileSync } from "node:fs";
import path from "node:path";
import { BASE_PATH, PUBLIC_ASSET_PREFIX } from "./lib/config";

const isProd = process.env.NODE_ENV === "production";
const backendUrl = process.env.PF_BACKEND_URL ?? "http://localhost:8080";
// The id of this build (scripts/pf-build-id.mjs), sent with every backend call: the backend refuses writes of an
// outdated frontend (lib/rs/client.ts, FrontendVersionFilter). Dev has none, the check is off there.
const buildIdFile = path.join(__dirname, ".pf-build-id");
const pfBuildId =
  isProd && existsSync(buildIdFile)
    ? readFileSync(buildIdFile, "utf8").trim()
    : "";

// No next-intl plugin: the static export has no server, so the locale and
// message catalogs are resolved on the client (see i18n/locale-provider.tsx).
const nextConfig: NextConfig = {
  env: { NEXT_PUBLIC_PF_BUILD_ID: pfBuildId },
  // Served by Spring under /next, side-by-side with the legacy /react app.
  basePath: BASE_PATH,
  // Prod ships as a static export (no Node server); Spring serves the assets.
  //
  // Dev must NOT use it: with `output: "export"` the dev server rejects any dynamic param that
  // `generateStaticParams()` does not list, so every deep link (/next/book/5, /next/contract/edit/42)
  // answers 500 - exactly the urls that need testing. Those work in prod because Spring falls back
  // to the SPA shell (404.html) and the client reads the params at runtime; the dev server has no
  // such fallback and insists on pre-rendering instead. `npm run build` (the CI gate) still runs
  // with the export on, so export-incompatible code is caught there.
  output: isProd ? "export" : undefined,
  // The assets (_next/static: scripts, styles, fonts) are linked as /next/public/_next/..., although the
  // export keeps them in _next/ (Spring serves them under both paths, see WebApplicationConfig). The
  // external access of a data transfer area (/next/public/datatransfer/<token>) is opened to anonymous
  // users by an authenticating proxy in front of ProjectForge, which then has to open just /next/public
  // rather than the assets of the whole app. The export allows one prefix only, so it applies to every
  // page. Dev serves its assets itself and keeps /next/_next.
  assetPrefix: isProd ? `${BASE_PATH}${PUBLIC_ASSET_PREFIX}` : undefined,
  // Emit <route>/index.html so Spring can serve clean nested paths, and give
  // deep links (e.g. /next/book/5) a canonical trailing-slash URL. Paths
  // without their own file fall back to the SPA shell (404.html) via Spring's
  // /next/** view-controller forward.
  trailingSlash: true,
  // …but without redirecting to add that slash. The rule applies to the dev proxy below too, so a
  // POST to /rs/... answered 308 and the browser then sent the whole body a second time — for a file
  // upload that is the file twice. Prod is unaffected either way (a static export has no server to
  // redirect, Spring serves the pre-rendered <route>/index.html), so switching it off makes dev
  // behave like prod rather than diverging from it.
  skipTrailingSlashRedirect: true,
  // Dev-only as well (the static export has no server to compress): gzip buffered the server-sent events of the
  // chat proxied below, no event arrived and the chat fell back to polling every 3 s (use-chat-live.ts). Locally
  // the size gained by compression doesn't matter.
  compress: false,
  turbopack: {
    root: __dirname,
  },
  experimental: {
    // @projectforge/shared (TypeScript shared with the app) is a symlink into ../projectforge-shared, outside the
    // root; Turbopack follows it only into an additional root. Not the repository as root: it would watch all of it.
    turbopackAdditionalRoots: {
      shared: { path: path.join(__dirname, "../projectforge-shared") },
    },
    // Dev-only, for the rewrites below: the proxy gives up after 30s by default and answers 500,
    // while the forecast export of the whole order book takes just over that on a large database
    // (ForecastExport walks every order and every invoice of three years). Prod has no proxy — Spring
    // serves both — so this only makes dev behave like it.
    proxyTimeout: 300_000,
    // Dev-only as well: the dev server buffers a request body for the rewrites below and passes on only the first
    // 10 MB by default, while the content length stays the full one; Spring then waits for the rest until the read
    // times out. As the cap of a bulk import of SBOMs of a plugin (1 GB).
    proxyClientMaxBodySize: "1gb",
  },
  // Dev-only: proxy backend calls to Spring, on :8080 or wherever PF_BACKEND_URL points (a dev
  // instance of another slot, see bin/pfDev.sh). `basePath: false` keeps
  // the source paths at the root (/rs, /rsPublic) instead of /next/rs, matching
  // the root-relative calls in lib/rs/client.ts. rewrites() do NOT run in the
  // static export, so prod relies on same-origin serving under Spring instead.
  async rewrites() {
    return [
      {
        source: "/rs/:path*",
        destination: `${backendUrl}/rs/:path*`,
        basePath: false,
      },
      {
        source: "/rsPublic/:path*",
        destination: `${backendUrl}/rsPublic/:path*`,
        basePath: false,
      },
      // The bundles, styles and texts of the frontend plugins, which only Spring serves (from the plugin jars).
      {
        source: "/next/plugins-assets/:path*",
        destination: `${backendUrl}/next/plugins-assets/:path*`,
        basePath: false,
      },
      // The icons, which the root layout links at the root (served by Spring, see app/layout.tsx).
      ...["/favicon.ico", "/apple-touch-icon.png"].map((icon) => ({
        source: icon,
        destination: `${backendUrl}${icon}`,
        basePath: false as const,
      })),
    ];
  },
};

export default nextConfig;
