// @ts-check
/**
 * The id of a frontend build, which lets the backend recognize an outdated frontend (a tab opened before a deploy).
 *
 * - `node scripts/pf-build-id.mjs create` (before `next build`): writes a new id to `.pf-build-id`; next.config.ts
 *   compiles it into the bundle as `NEXT_PUBLIC_PF_BUILD_ID`. Created here once rather than in next.config.ts,
 *   which is evaluated by several build workers.
 * - `node scripts/pf-build-id.mjs export` (after `next build`): writes the id to `out/pf-build-id.txt`, where the
 *   backend reads the id of the frontend it serves. Taken from the compiled bundle, not from `.pf-build-id`: a second
 *   build started in the same directory meanwhile (two Gradle runs, the IDE) overwrites that file, and the backend
 *   would then announce an id no page has, so every tab stayed "outdated" for good, reload or not.
 *
 * @see org.projectforge.rest.config.FrontendVersionFilter (consumer)
 */
import { readFileSync, readdirSync, writeFileSync } from "node:fs";
import { randomBytes } from "node:crypto";
import { join } from "node:path";

const root = process.cwd();
const ID_FILE = join(root, ".pf-build-id");
/** The form of an id written by `create`: the time stamp of the build and a random suffix. */
const ID_PATTERN = /\b\d{8}T\d{9}Z-[0-9a-f]{8}\b/g;

/** The ids compiled into the scripts of the export. */
function compiledIds() {
  const ids = new Set();
  const dir = join(root, "out", "_next", "static");
  for (const entry of readdirSync(dir, { recursive: true })) {
    const file = String(entry);
    if (!file.endsWith(".js")) continue;
    for (const match of readFileSync(join(dir, file), "utf8").matchAll(
      ID_PATTERN
    ))
      ids.add(match[0]);
  }
  return ids;
}

const mode = process.argv[2];
if (mode === "create") {
  const id = `${new Date().toISOString().replace(/[-:.]/g, "")}-${randomBytes(4).toString("hex")}`;
  writeFileSync(ID_FILE, id);
  console.log(`Frontend build id: ${id}`);
} else if (mode === "export") {
  const ids = compiledIds();
  if (ids.size !== 1) {
    console.error(
      `Expected one frontend build id in the bundle, found ${ids.size} (${[...ids].join(", ")}): did two builds run at once?`
    );
    process.exit(1);
  }
  const [id] = ids;
  const created = readFileSync(ID_FILE, "utf8").trim();
  if (id !== created) {
    console.warn(
      `Frontend build id ${created} was replaced by another build meanwhile; exporting the compiled one, ${id}.`
    );
  }
  writeFileSync(join(root, "out", "pf-build-id.txt"), id);
} else {
  console.error("Usage: node scripts/pf-build-id.mjs create|export");
  process.exit(1);
}
