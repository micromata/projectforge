// @ts-check
/**
 * The id of a frontend build, which lets the backend recognize an outdated frontend (a tab opened before a deploy).
 *
 * - `node scripts/pf-build-id.mjs create` (before `next build`): writes a new id to `.pf-build-id`; next.config.ts
 *   compiles it into the bundle as `NEXT_PUBLIC_PF_BUILD_ID`. Created here once rather than in next.config.ts,
 *   which is evaluated by several build workers.
 * - `node scripts/pf-build-id.mjs export` (after `next build`): copies it to `out/pf-build-id.txt`, where the
 *   backend reads the id of the frontend it serves.
 *
 * @see org.projectforge.rest.config.FrontendVersionFilter (consumer)
 */
import { copyFileSync, writeFileSync } from "node:fs";
import { randomBytes } from "node:crypto";
import { join } from "node:path";

const root = process.cwd();
const ID_FILE = join(root, ".pf-build-id");

const mode = process.argv[2];
if (mode === "create") {
  const id = `${new Date().toISOString().replace(/[-:.]/g, "")}-${randomBytes(4).toString("hex")}`;
  writeFileSync(ID_FILE, id);
  console.log(`Frontend build id: ${id}`);
} else if (mode === "export") {
  copyFileSync(ID_FILE, join(root, "out", "pf-build-id.txt"));
} else {
  console.error("Usage: node scripts/pf-build-id.mjs create|export");
  process.exit(1);
}
