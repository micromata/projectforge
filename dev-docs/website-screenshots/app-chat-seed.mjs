// Creates the sample chat of the app store screenshots: a direct conversation between admin and ann (lunch at the
// fictional restaurant "Le Jardin" with a rendered city map, a proposal as PDF). Skips everything if the conversation
// has messages already.
// Usage: node app-chat-seed.mjs
// Env: PF_URL, PF_PASSWORD (password of admin and the sample users), PF_ADMIN_NAME ("First Last": display name of
// admin, optional), PW_PACKAGE as in run-script.mjs.
import { createRequire } from "module";
import path from "path";
import { fileURLToPath } from "url";

const here = path.dirname(fileURLToPath(import.meta.url));
const require = createRequire(process.env.PW_PACKAGE || path.join(here, "../../projectforge-next/package.json"));
const { request, chromium } = require("playwright");
const baseURL = process.env.PF_URL || "http://localhost:8085";
const password = process.env.PF_PASSWORD || "Screenshots-2026!";

async function session(username) {
  const ctx = await request.newContext({ baseURL });
  const res = await ctx.post("/rsPublic/nextLogin", { data: { username, password } });
  if (!res.ok() || (await res.json())?.status !== "SUCCESS") throw new Error(`Login as ${username} failed (HTTP ${res.status()}).`);
  const status = await (await ctx.get("/rs/userStatus")).json();
  return { ctx, id: status.userData.userId, headers: { "X-PF-CSRF-Token": status.csrfToken } };
}

async function check(res, what) {
  if (!res.ok()) throw new Error(`${what}: HTTP ${res.status()} ${(await res.text()).slice(0, 300)}`);
  return res.status() === 200 && (res.headers()["content-type"] || "").includes("json") ? res.json() : null;
}

async function send(s, conversationId, html, file) {
  const url = `/rs/chat/conversation/${conversationId}/messages`;
  const res = file
    ? await s.ctx.post(url, {
        headers: s.headers,
        multipart: {
          message: { name: "message.json", mimeType: "application/json", buffer: Buffer.from(JSON.stringify({ html })) },
          files: file,
        },
      })
    : await s.ctx.post(url, { headers: s.headers, data: { html } });
  return check(res, "send");
}

/** A fictional city map with the pin of the restaurant, rendered by the browser. */
async function cityMap(browser) {
  const page = await browser.newPage({ viewport: { width: 600, height: 400 }, deviceScaleFactor: 2 });
  const label = (x, y, text, size = 11, color = "#555", rotate = 0) =>
    `<text x="${x}" y="${y}" font-size="${size}" fill="${color}" transform="rotate(${rotate} ${x} ${y})">${text}</text>`;
  await page.setContent(`<body style="margin:0;font-family:system-ui,sans-serif">
    <svg width="600" height="400" style="display:block;background:#f1efe9">
      <g fill="#e4e1da">
        ${Array.from({ length: 7 }, (_, i) => Array.from({ length: 5 }, (_, j) =>
          `<rect x="${12 + i * 62}" y="${14 + j * 78}" width="50" height="64" rx="3"/>`).join("")).join("")}
      </g>
      <path d="M60 40 h120 v90 h-120 z" fill="#cfe5c4"/><ellipse cx="125" cy="85" rx="32" ry="16" fill="#a9d3f0"/>
      <path d="M465 0 C 430 120, 520 220, 470 400 L 540 400 C 590 230, 500 120, 535 0 Z" fill="#9fcbee"/>
      <path d="M540 260 h60 v80 h-60 z" fill="#cfe5c4"/>
      <g stroke="#fff" stroke-linecap="round" fill="none">
        <path d="M0 160 C 150 150, 300 175, 600 150" stroke-width="12"/>
        <path d="M0 290 C 200 300, 350 270, 600 300" stroke-width="9"/>
        <path d="M200 0 C 190 140, 230 260, 205 400" stroke-width="10"/>
        <path d="M330 0 L 350 400" stroke-width="8"/>
        <path d="M410 120 L 600 210" stroke-width="10"/>
        <path d="M20 360 L 300 220" stroke-width="6"/>
      </g>
      <path d="M0 395 L 600 340" stroke="#b9b6ae" stroke-width="3" stroke-dasharray="10 6"/>
      ${label(90, 128, "City Park", 11, "#4b7a3d")}
      ${label(230, 150, "Main Street", 10)}
      ${label(255, 285, "Station Road", 10)}
      ${label(212, 60, "Market Lane", 10, "#555", 85)}
      ${label(490, 90, "Blue River", 11, "#2a6fb0", 75)}
      ${label(450, 200, "Bridge Street", 10, "#555", 25)}
      ${label(540, 252, "Castle", 11, "#4b7a3d")}
      <g transform="translate(300 175)">
        <circle r="34" fill="#dc2626" opacity="0.12"/>
        <path d="M0 0 C -14 -18, -14 -38, 0 -38 C 14 -38, 14 -18, 0 0 Z" fill="#dc2626" stroke="#fff" stroke-width="2"/>
        <circle cy="-27" r="5" fill="#fff"/>
        <rect x="14" y="-50" width="150" height="40" rx="8" fill="#fff" stroke="#ddd"/>
        ${label(24, -34, "Restaurant Le Jardin", 12, "#dc2626")}
        ${label(24, -18, "★ 4.6 · French cuisine · €€", 10, "#666")}
      </g>
      <rect x="10" y="10" width="200" height="30" rx="15" fill="#fff" stroke="#ddd"/>
      ${label(26, 30, "🔍  Restaurant", 12, "#333")}
    </svg></body>`);
  const buffer = await page.screenshot();
  await page.close();
  return { name: "Le-Jardin.png", mimeType: "image/png", buffer };
}

/** A fictional two-page proposal of Example Consulting, printed by the browser. */
async function proposal(browser) {
  const page = await browser.newPage();
  const p = (t) => `<p>${t}</p>`;
  await page.setContent(`<body style="font-family:Georgia,serif;margin:2.5cm;color:#222;line-height:1.5">
    <div style="color:#0f766e;font:600 14px system-ui">Example Consulting</div>
    <h1 style="margin-top:1.5cm">Proposal ACME-123</h1>
    <h2 style="font-weight:normal;color:#555">Customer portal: usability redesign</h2>
    ${p("Prepared for ACME Corporation · Version 1.2")}
    <h3>1. Starting point</h3>
    ${p("The customer portal has grown over ten years. Users need many clicks for frequent tasks, and the mobile view is hard to use.")}
    <h3>2. Approach</h3>
    ${p("Interviews with ten users, wireframes of the dashboard, a clickable prototype and usability tests with five users per iteration.")}
    <h3 style="page-break-before:always">3. Schedule</h3>
    ${p("Discovery: 2 weeks · Design: 4 weeks · Prototype and tests: 3 weeks · Hand-over: 1 week.")}
    <h3>4. Effort</h3>
    <table style="border-collapse:collapse;width:100%">
      ${[["Discovery", "12 days"], ["Design", "24 days"], ["Prototype and tests", "18 days"], ["Hand-over", "4 days"]]
        .map(([a, b]) => `<tr><td style="border-bottom:1px solid #ddd;padding:6px">${a}</td><td style="border-bottom:1px solid #ddd;padding:6px;text-align:right">${b}</td></tr>`).join("")}
    </table>
    ${p("All dates and figures are examples.")}
  </body>`);
  const buffer = await page.pdf({ format: "A4" });
  await page.close();
  return { name: "Proposal-ACME-123.pdf", mimeType: "application/pdf", buffer };
}

const admin = await session("admin");
const ann = await session("ann");

if (process.env.PF_ADMIN_NAME) {
  const [firstname, ...rest] = process.env.PF_ADMIN_NAME.trim().split(/\s+/);
  const { data } = await check(await admin.ctx.get("/rs/myAccount"), "my account");
  await check(
    await admin.ctx.post("/rs/myAccount/save", { headers: admin.headers, data: { data: { ...data, firstname, lastname: rest.join(" ") } } }),
    "rename admin",
  );
  console.log(`admin is now "${firstname} ${rest.join(" ")}".`);
}

const { conversationId: c } = await check(
  await admin.ctx.post("/rs/chatDirect/open", { headers: admin.headers, data: { userId: ann.id } }),
  "direct",
);
const existing = await check(await admin.ctx.get(`/rs/chat/conversation/${c}/messages?limit=1`), "messages");
if (existing.messages.length > 0) {
  console.log(`The conversation admin ↔ ann has messages already, nothing done: /next/chat/${c}`);
  process.exit(0);
}

const browser = await chromium.launch();
const [map, pdf] = [await cityMap(browser), await proposal(browser)];
await browser.close();

await send(admin, c, "<p>Hi Ann, how are you?</p>");
const m2 = await send(ann, c, `<p>I'm fine. Shall we go for lunch? What do you think of <span style="color: #dc2626">Le Jardin</span>?</p>`, map);
await check(await admin.ctx.post(`/rs/chat/conversation/${c}/read`, { headers: admin.headers, data: { messageId: m2.id } }), "read");
await send(admin, c, "<p>Here you can find my paper, which we should discuss.</p>", pdf);

console.log(`Conversation admin ↔ ann: /next/chat/${c}`);
