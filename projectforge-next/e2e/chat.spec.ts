import type { Locator, Page } from "@playwright/test";
import { test, expect, goto, loginWithOwnSession } from "./fixtures/auth";
import { hasRole } from "./fixtures/credentials";
import { userFormat } from "./fixtures/format";
import { isPluginActive } from "./fixtures/plugins";
import { uniqueSuffix, writeHeaders } from "./fixtures/seed";

/** The id of the user logged in on the page. */
async function userId(page: Page): Promise<number> {
  const status = await page.request.get("/rs/userStatus");
  return ((await status.json()) as { userData: { userId: number } }).userData
    .userId;
}

/** Shows the actions of a message by a click on its bubble (not on the menu of its author, also expandable). */
async function showActions(message: Locator): Promise<void> {
  await message.locator('div[role="button"][aria-expanded]').click();
}

/**
 * The chat (PF-CHAT) with a room of the default test user and the normalo user as participant, in two browsers:
 * a message with a mention chosen from the suggestions appears live at the other one, who replies in the thread;
 * a user outside the room is refused. The room is deleted afterwards (with its conversation). Direct messages
 * between the two, with a file in the personal box of the recipient; files of a room in its data transfer area;
 * a coloured text, inline code and a code block of several lines; a confidential message (end-to-end encrypted,
 * received once, in no message of the conversation); a message quoting another one.
 */
test.describe("chat", { tag: "@parallel" }, () => {
  test("mentions, live updates and threads between two participants", async ({
    loggedInPage: page,
    browser,
  }) => {
    test.skip(!hasRole("normalo-user"), "No normalo account on this instance.");
    const { t } = await userFormat(page);
    const other = await browser.newPage({
      baseURL: test.info().project.use.baseURL,
    });
    await loginWithOwnSession(other, "normalo-user");
    const otherId = await userId(other);
    const name = `ZZ e2e chat ${uniqueSuffix()}`;
    const saved = await page.request.post("/rs/chatRoom/save", {
      headers: await writeHeaders(page.request),
      data: { name, users: [{ id: otherId, displayName: "" }] },
    });
    expect(saved.ok()).toBeTruthy();
    const room = (await saved.json()) as { id: number; conversationId: number };
    try {
      await goto(page, `/chat/${room.conversationId}`);
      await expect(page.getByRole("heading", { name })).toBeVisible();
      await goto(other, `/chat/${room.conversationId}`);
      const { t: otherT } = await userFormat(other);
      await expect(
        other.getByText(otherT("chat.conversation.empty"))
      ).toBeVisible();

      // A mention chosen from the suggestions, sent by Enter.
      const editor = page.getByRole("textbox", {
        name: t("chat.message.placeholder"),
      });
      await editor.click();
      await editor.pressSequentially("Hello @Norm");
      await page
        .getByRole("option")
        .getByRole("button", { name: /Normalo/ })
        .waitFor();
      await editor.press("Enter");
      await editor.pressSequentially(" welcome");
      await editor.press("Enter");
      const sent = page.locator("article").filter({ hasText: "welcome" });
      await expect(sent.locator('[data-type="mention"]')).toContainText(
        "Normalo"
      );

      // Live at the other participant, marked as mentioning them.
      const received = other.locator("article").filter({ hasText: "welcome" });
      await expect(received).toBeVisible({ timeout: 10_000 });
      await showActions(received);
      await received
        .getByRole("button", { name: otherT("chat.message.reply") })
        .click();
      const reply = other.getByRole("textbox", {
        name: otherT("chat.thread.placeholder"),
      });
      await reply.pressSequentially("Thanks!");
      await reply.press("Enter");
      await expect(
        other.getByRole("dialog").getByText("Thanks!")
      ).toBeVisible();

      // The thread summary at the author, live.
      await expect(
        page.getByRole("button", { name: new RegExp(t("chat.thread.reply")) })
      ).toBeVisible({
        timeout: 10_000,
      });

      // Somebody outside the room is refused (finance user, if there is one).
      if (hasRole("finance-user")) {
        const outsider = await browser.newPage({
          baseURL: test.info().project.use.baseURL,
        });
        await loginWithOwnSession(outsider, "finance-user");
        const refused = await outsider.request.get(
          `/rs/chat/conversation/${room.conversationId}`
        );
        expect(refused.status()).toBe(403);
        await outsider.close();
      }
    } finally {
      await page.request.delete(`/rs/chatRoom/${room.id}`, {
        headers: await writeHeaders(page.request),
      });
      await other.close();
    }
  });

  test("a message is reported with the author blocked, and unblocked again", async ({
    loggedInPage: page,
    browser,
  }) => {
    test.skip(!hasRole("normalo-user"), "No normalo account on this instance.");
    const { t } = await userFormat(page);
    const other = await browser.newPage({
      baseURL: test.info().project.use.baseURL,
    });
    await loginWithOwnSession(other, "normalo-user");
    const otherId = await userId(other);
    const name = `ZZ e2e chat report ${uniqueSuffix()}`;
    const saved = await page.request.post("/rs/chatRoom/save", {
      headers: await writeHeaders(page.request),
      data: { name, users: [{ id: otherId, displayName: "" }] },
    });
    expect(saved.ok()).toBeTruthy();
    const room = (await saved.json()) as { id: number; conversationId: number };
    try {
      const text = `reportable ${uniqueSuffix()}`;
      const sent = await other.request.post(
        `/rs/chat/conversation/${room.conversationId}/messages`,
        {
          headers: await writeHeaders(other.request),
          data: { html: `<p>${text}</p>` },
        }
      );
      expect(sent.ok()).toBeTruthy();

      await goto(page, `/chat/${room.conversationId}`);
      const message = page.locator("article").filter({ hasText: text });
      await expect(message).toBeVisible();
      // The actions appear on a click on the message.
      await showActions(message);
      await message
        .getByRole("button", { name: `${t("chat.message.edit")} …` })
        .click();
      await page
        .getByRole("menuitem", { name: t("chat.message.report._") })
        .click();
      const dialog = page.getByRole("dialog");
      await dialog
        .getByLabel(t("chat.message.report.reason"))
        .fill("e2e: not a real problem");
      await dialog.getByLabel(t("chat.message.report.block")).click();
      await dialog
        .getByRole("button", { name: t("chat.message.report._") })
        .click();
      // Exact: the notification of the report ("Chat message reported by …") may show at the same time.
      await expect(
        page.getByText(t("chat.message.report.done"), { exact: true })
      ).toBeVisible();

      // The author is blocked with the report: the message is folded for the reporter, the author sees it as before.
      await expect(page.getByText(t("chat.block.folded"))).toBeVisible();
      const blocked = await page.request.get("/rs/chatBlock");
      expect(
        ((await blocked.json()) as { id: number }[]).map((user) => user.id)
      ).toEqual([otherId]);
      await goto(other, `/chat/${room.conversationId}`);
      await expect(other.getByText(text)).toBeVisible();
    } finally {
      // The report notifies the admins with a banner that would stay above every page of later runs.
      const notifications = (await (
        await page.request.get("/rs/notification/my")
      ).json()) as { id: number }[];
      for (const notification of notifications) {
        if (!JSON.stringify(notification).includes(name)) continue;
        await page.request.post(`/rs/notification/${notification.id}/done`, {
          headers: await writeHeaders(page.request),
        });
      }
      await page.request.delete(`/rs/chatBlock/${otherId}`, {
        headers: await writeHeaders(page.request),
      });
      await page.request.delete(`/rs/chatRoom/${room.id}`, {
        headers: await writeHeaders(page.request),
      });
      await other.close();
    }
  });

  test("direct messages with a file in the personal box of the recipient", async ({
    loggedInPage: page,
    browser,
  }) => {
    test.skip(!hasRole("normalo-user"), "No normalo account on this instance.");
    test.skip(
      !(await isPluginActive(page.request, "datatransfer")),
      "Data transfer plugin not active."
    );
    const { t } = await userFormat(page);
    const other = await browser.newPage({
      baseURL: test.info().project.use.baseURL,
    });
    try {
      await loginWithOwnSession(other, "normalo-user");
      const otherName = (
        (await (await other.request.get("/rs/userStatus")).json()) as {
          userData: { fullname: string };
        }
      ).userData.fullname;

      // Started by the dialog on the chat page, choosing the other one.
      await goto(page, "/chat");
      await page.getByRole("button", { name: t("chat.direct.new") }).click();
      const dialog = page.getByRole("dialog");
      await dialog.getByRole("combobox").click();
      await page.keyboard.type("Normalo");
      await page
        .getByRole("option", { name: /Normalo/ })
        .first()
        .click();
      await dialog.getByRole("button", { name: t("chat.direct.open") }).click();
      await expect(page).toHaveURL(/\/chat\/\d+/);
      await expect(
        page.getByRole("heading", { name: otherName })
      ).toBeVisible();
      const conversationId = Number(page.url().match(/\/chat\/(\d+)/)![1]);

      // A text with a file: the file goes into the personal box of the other one.
      const text = `private ${uniqueSuffix()}`;
      await page.locator('input[type="file"]').setInputFiles({
        name: "e2e-offer.pdf",
        mimeType: "application/pdf",
        buffer: Buffer.from("%PDF-1.4 e2e"),
      });
      await expect(
        page.getByText(t("chat.file.directTarget", { arg0: otherName }))
      ).toBeVisible();
      const editor = page.getByRole("textbox", {
        name: t("chat.message.placeholder"),
      });
      await editor.click();
      await editor.pressSequentially(text);
      await editor.press("Enter");
      const sent = page.locator("article").filter({ hasText: text });
      await expect(
        sent.getByRole("link", {
          name: `${t("chat.file.download")}: e2e-offer.pdf`,
        })
      ).toBeVisible();
      // Besides the download, its data transfer area (the personal box of the other one).
      await expect(
        sent.getByRole("link", {
          name: `${t("chat.file.openArea")}: e2e-offer.pdf`,
        })
      ).toHaveAttribute("href", /\/datatransfer\/\d+$/);

      // The other one: listed, the same conversation, the file downloadable, answers.
      const { t: otherT } = await userFormat(other);
      await goto(other, "/chat");
      await expect(
        other.locator(`a[href$="/chat/${conversationId}"]`)
      ).toBeVisible();
      await goto(other, `/chat/${conversationId}`);
      const received = other.locator("article").filter({ hasText: text });
      await expect(received).toBeVisible({ timeout: 10_000 });
      const href = await received
        .getByRole("link", {
          name: `${otherT("chat.file.download")}: e2e-offer.pdf`,
        })
        .getAttribute("href");
      const download = await other.request.get(href!.replace(/^\/next/, ""));
      expect(download.ok()).toBeTruthy();
      expect(download.headers()["content-disposition"]).toContain("attachment");
      const reply = other.getByRole("textbox", {
        name: otherT("chat.message.placeholder"),
      });
      await reply.click();
      await reply.pressSequentially(`Thanks, got it ${text}`);
      await reply.press("Enter");
      await expect(page.getByText(`Thanks, got it ${text}`)).toBeVisible({
        timeout: 10_000,
      });

      // Nobody else reads it.
      if (hasRole("finance-user")) {
        const outsider = await browser.newPage({
          baseURL: test.info().project.use.baseURL,
        });
        await loginWithOwnSession(outsider, "finance-user");
        const refused = await outsider.request.get(
          `/rs/chat/conversation/${conversationId}`
        );
        expect(refused.status()).toBe(403);
        await outsider.close();
      }
    } finally {
      await other.close();
    }
  });

  test("a direct message started from a user found in the menu search", async ({
    loggedInPage: page,
    browser,
  }) => {
    test.skip(!hasRole("normalo-user"), "No normalo account on this instance.");
    const { t } = await userFormat(page);
    const other = await browser.newPage({
      baseURL: test.info().project.use.baseURL,
    });
    let otherName: string;
    try {
      await loginWithOwnSession(other, "normalo-user");
      otherName = (
        (await (await other.request.get("/rs/userStatus")).json()) as {
          userData: { fullname: string };
        }
      ).userData.fullname;
    } finally {
      await other.close();
    }
    const label = t(
      (await isPluginActive(page.request, "datatransfer"))
        ? "chat.direct.startOrSendFile"
        : "chat.direct.start"
    );
    await goto(page, "/chat");
    await page.getByRole("button", { name: t("menu.main.title") }).click();
    await page
      .getByPlaceholder(t("menu.quickAccess.placeholder"))
      .fill(otherName);
    await page
      .getByRole("button", { name: `${otherName}: ${label}` })
      .first()
      .click();
    await expect(page).toHaveURL(/\/chat\/\d+/);
    await expect(page.getByRole("heading", { name: otherName })).toBeVisible();
    const conversationUrl = page.url();

    // By the keyboard, the same chat.
    await goto(page, "/chat");
    await page.getByRole("button", { name: t("menu.main.title") }).click();
    await page
      .getByPlaceholder(t("menu.quickAccess.placeholder"))
      .fill(otherName);
    const button = page
      .getByRole("button", { name: `${otherName}: ${label}` })
      .first();
    await expect(button).toBeVisible();
    // The menu hits lead the list, the users found follow: walk down to the user, then Ctrl/Cmd+Enter starts
    // the chat right away.
    const selected = page.locator('[role="option"][aria-selected="true"]');
    for (let i = 0; i < 20; i++) {
      if (((await selected.textContent()) ?? "").includes(otherName)) break;
      await page.keyboard.press("ArrowDown");
    }
    await expect(selected).toContainText(otherName);
    await page.keyboard.press("ControlOrMeta+Enter");
    await expect(page).toHaveURL(conversationUrl);
  });

  test("users found as contacts by who may not open their pages", async ({
    browser,
  }) => {
    test.skip(
      !hasRole("normalo-user") || !hasRole("finance-user"),
      "No normalo or finance account on this instance."
    );
    const other = await browser.newPage({
      baseURL: test.info().project.use.baseURL,
    });
    const page = await browser.newPage({
      baseURL: test.info().project.use.baseURL,
    });
    try {
      await loginWithOwnSession(other, "normalo-user");
      const otherName = (
        (await (await other.request.get("/rs/userStatus")).json()) as {
          userData: { fullname: string };
        }
      ).userData.fullname;
      // Finance: sees every user (user selection), but no user pages (admin group).
      await loginWithOwnSession(page, "finance-user");
      const { t } = await userFormat(page);
      const found = await page.request.get(
        `/rs/search/query?q=${encodeURIComponent(otherName)}&contacts=true`
      );
      const users = (
        (await found.json()) as {
          areas: {
            areaId: string;
            listUrl?: string;
            hits: { viewUrl?: string }[];
          }[];
        }
      ).areas.filter((area) => area.areaId === "user");
      expect(users).toHaveLength(1);
      // Omitted, as every null of the backend.
      expect(users[0].listUrl).toBeUndefined();
      expect(users[0].hits.every((hit) => !hit.viewUrl)).toBeTruthy();

      // The row itself starts the chat.
      await goto(page, "/chat");
      await page.getByRole("button", { name: t("menu.main.title") }).click();
      await page
        .getByPlaceholder(t("menu.quickAccess.placeholder"))
        .fill(otherName);
      await expect(page.getByRole("option").first()).toContainText(otherName);
      await page.keyboard.press("Enter");
      await expect(page).toHaveURL(/\/chat\/\d+/);
      await expect(
        page.getByRole("heading", { name: otherName })
      ).toBeVisible();
    } finally {
      await page.close();
      await other.close();
    }
  });

  test("a confidential conversation, end-to-end encrypted, ended by one side", async ({
    loggedInPage: page,
    browser,
  }) => {
    test.skip(!hasRole("normalo-user"), "No normalo account on this instance.");
    const { t } = await userFormat(page);
    const other = await browser.newPage({
      baseURL: test.info().project.use.baseURL,
    });
    let sessionId: string | undefined;
    try {
      await loginWithOwnSession(other, "normalo-user");
      const opened = await page.request.post("/rs/chatDirect/open", {
        headers: await writeHeaders(page.request),
        data: { userId: await userId(other) },
      });
      expect(opened.ok()).toBeTruthy();
      const { conversationId } = (await opened.json()) as {
        conversationId: number;
      };
      const { t: otherT } = await userFormat(other);
      await goto(page, `/chat/${conversationId}`);
      await goto(other, `/chat/${conversationId}`);
      // The dev server's indicator covers the buttons of the composer (bottom left).
      for (const it of [page, other])
        await it.addStyleTag({
          content: "nextjs-portal { display: none !important; }",
        });

      // The initiator offers, the recipient accepts: both see the same fingerprint.
      await page.getByRole("button", { name: t("chat.secret.action") }).click();
      const sendDialog = page.getByRole("dialog");
      const offered = page.waitForResponse((res) =>
        res.url().endsWith("/rs/chatSecret/offer")
      );
      // Shown in the open chat, the offer's notification is resolved (its banner would point here).
      const seen = other.waitForResponse(
        (res) => res.url().endsWith("/rs/chatSecret/seen") && res.ok()
      );
      await sendDialog
        .getByRole("button", { name: t("chat.secret.start") })
        .click();
      sessionId = ((await (await offered).json()) as { id: string }).id;
      // The direct conversation of the two users is the same in every run: an offer a failed run left open is
      // shown as well, only this run's one counts.
      const offer = other.locator(
        `[data-testid="chat-secret-offer"][data-session-id="${sessionId}"]`
      );
      await expect(offer).toBeVisible({ timeout: 10_000 });
      await seen;
      await offer
        .getByRole("button", { name: otherT("chat.secret.accept") })
        .click();
      const receiveDialog = other.getByRole("dialog");
      const fingerprint = sendDialog.getByTestId("chat-secret-fingerprint");
      await expect(fingerprint).toBeVisible({ timeout: 10_000 });
      const digits = await fingerprint.locator("span").textContent();
      expect(digits).toMatch(/^\d{5} \d{5} \d{5} \d{5}$/);
      await expect(
        receiveDialog.getByTestId("chat-secret-fingerprint").locator("span")
      ).toHaveText(digits!);

      // Both write: the text arrives decrypted, the answer too, and the first is marked as read.
      const secret = `pw-${uniqueSuffix()}`;
      const answer = `re-${uniqueSuffix()}`;
      await sendDialog
        .getByRole("textbox", { name: t("chat.secret.text") })
        .fill(secret);
      await sendDialog
        .getByRole("button", { name: t("chat.secret.send") })
        .click();
      await expect(receiveDialog.getByTestId("chat-secret-text")).toContainText(
        secret,
        { timeout: 10_000 }
      );
      await receiveDialog
        .getByRole("textbox", { name: otherT("chat.secret.text") })
        .fill(answer);
      await receiveDialog
        .getByRole("button", { name: otherT("chat.secret.send") })
        .click();
      await expect(sendDialog.getByTestId("chat-secret-text")).toContainText(
        answer,
        { timeout: 10_000 }
      );
      await expect(sendDialog.getByText(t("chat.secret.read"))).toBeVisible({
        timeout: 10_000,
      });

      // Nothing left: not taken twice, not in the messages of the conversation.
      const again = await other.request.post(
        `/rs/chatSecret/${sessionId}/take`,
        { headers: await writeHeaders(other.request), data: {} }
      );
      expect(again.ok()).toBeTruthy();
      expect(await again.json()).toEqual([]);
      const messages = await page.request.get(
        `/rs/chat/conversation/${conversationId}/messages`
      );
      expect(await messages.text()).not.toContain(secret);

      // One side ends it: the other one learns, and nothing of it is left on the page that ended it.
      await receiveDialog
        .getByRole("button", { name: otherT("chat.secret.end") })
        .click();
      await expect(other.getByText(secret)).toHaveCount(0);
      await expect(sendDialog.getByText(t("chat.secret.ended"))).toBeVisible({
        timeout: 10_000,
      });
    } finally {
      // A failed run leaves no open offer behind (an ended session answers an error, that's fine).
      if (sessionId) {
        await page.request.post(
          `/rs/chatSecret/${encodeURIComponent(sessionId)}/cancel`,
          { headers: await writeHeaders(page.request), data: {} }
        );
      }
      await other.close();
    }
  });

  test("files of a room: an image as thumbnail, a document as download", async ({
    loggedInPage: page,
  }) => {
    test.skip(
      !(await isPluginActive(page.request, "datatransfer")),
      "Data transfer plugin not active."
    );
    const name = `ZZ e2e chat files ${uniqueSuffix()}`;
    const saved = await page.request.post("/rs/chatRoom/save", {
      headers: await writeHeaders(page.request),
      data: { name, users: [], fileExpiryDays: 7 },
    });
    expect(saved.ok()).toBeTruthy();
    const room = (await saved.json()) as { id: number; conversationId: number };
    try {
      const { t } = await userFormat(page);
      await goto(page, `/chat/${room.conversationId}`);
      await page.locator('input[type="file"]').setInputFiles([
        {
          name: "e2e-pixel.png",
          mimeType: "image/png",
          buffer: Buffer.from(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==",
            "base64"
          ),
        },
        {
          name: "e2e-notes.txt",
          mimeType: "text/plain",
          buffer: Buffer.from("notes"),
        },
      ]);
      // Files only, sent by Enter (the send button is covered by the dev overlay of next dev).
      await page
        .getByRole("textbox", { name: t("chat.message.placeholder") })
        .press("Enter");
      // Exact: while sending, the remove and cancel buttons of the composer carry the name too.
      await expect(
        page.getByRole("button", { name: "e2e-pixel.png", exact: true })
      ).toBeVisible();
      await expect(
        page.getByRole("link", {
          name: `${t("chat.file.download")}: e2e-notes.txt`,
        })
      ).toBeVisible();
      // The expiry chosen is the one of the room.
      const stored = (await (
        await page.request.get(`/rs/chatRoom/${room.id}`)
      ).json()) as { fileExpiryDays: number };
      expect(stored.fileExpiryDays).toBe(7);
    } finally {
      await page.request.delete(`/rs/chatRoom/${room.id}`, {
        headers: await writeHeaders(page.request),
      });
    }
  });

  test("several images of a message stand side by side and are paged in the full size view", async ({
    loggedInPage: page,
  }) => {
    test.skip(
      !(await isPluginActive(page.request, "datatransfer")),
      "Data transfer plugin not active."
    );
    const name = `ZZ e2e chat images ${uniqueSuffix()}`;
    const saved = await page.request.post("/rs/chatRoom/save", {
      headers: await writeHeaders(page.request),
      data: { name, users: [], fileExpiryDays: 7 },
    });
    expect(saved.ok()).toBeTruthy();
    const room = (await saved.json()) as { id: number; conversationId: number };
    try {
      const { t } = await userFormat(page);
      await goto(page, `/chat/${room.conversationId}`);
      const png = Buffer.from(
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==",
        "base64"
      );
      await page.locator('input[type="file"]').setInputFiles(
        ["e2e-first.png", "e2e-second.png"].map((fileName) => ({
          name: fileName,
          mimeType: "image/png",
          buffer: png,
        }))
      );
      await page
        .getByRole("textbox", { name: t("chat.message.placeholder") })
        .press("Enter");
      // Side by side, no pager in the message.
      const first = page.getByRole("button", {
        name: "e2e-first.png",
        exact: true,
      });
      await expect(first).toBeVisible();
      await expect(
        page.getByRole("button", { name: "e2e-second.png", exact: true })
      ).toBeVisible();
      await expect(
        page.getByRole("button", { name: t("chat.file.next") })
      ).toHaveCount(0);
      // The full size view pages by arrow keys.
      await first.click();
      const dialog = page.getByRole("dialog");
      await expect(dialog.getByText("1 / 2")).toBeVisible();
      await page.keyboard.press("ArrowRight");
      await expect(dialog.getByText("2 / 2")).toBeVisible();
      await page.keyboard.press("ArrowLeft");
      await expect(dialog.getByText("1 / 2")).toBeVisible();
      await page.keyboard.press("Escape");
      await expect(dialog).toHaveCount(0);
    } finally {
      await page.request.delete(`/rs/chatRoom/${room.id}`, {
        headers: await writeHeaders(page.request),
      });
    }
  });

  test("colours, inline code and a code block of several lines", async ({
    loggedInPage: page,
  }) => {
    const name = `ZZ e2e chat code ${uniqueSuffix()}`;
    const saved = await page.request.post("/rs/chatRoom/save", {
      headers: await writeHeaders(page.request),
      data: { name, users: [] },
    });
    expect(saved.ok()).toBeTruthy();
    const room = (await saved.json()) as { id: number; conversationId: number };
    try {
      const { t } = await userFormat(page);
      await goto(page, `/chat/${room.conversationId}`);
      const editor = page.getByRole("textbox", {
        name: t("chat.message.placeholder"),
      });
      const toolbar = page.getByRole("toolbar", {
        name: t("richTextEditor.toolbar"),
      });
      const marker = `colour ${uniqueSuffix()}`;
      await editor.click();
      await editor.pressSequentially(marker);
      await page.keyboard.press("ControlOrMeta+a");
      await toolbar
        .getByRole("button", { name: t("richTextEditor.color._") })
        .click();
      await page
        .getByRole("menuitem", { name: t("richTextEditor.color.red") })
        .click();
      // The menu returns no focus to the editor and the text stays selected: click into the editor once the
      // menu has closed and collapse the selection to the end, or the next typing replaces the marker. Wait for
      // the editor's own selection (ProseMirror), not the browser's: the editor takes the collapsed browser
      // selection over only on its next selectionchange, typed at once the text would still replace the marker.
      await expect(page.getByRole("menu")).toBeHidden();
      await expect(async () => {
        await editor.click();
        await page.keyboard.press("ControlOrMeta+End");
        expect(
          await editor.evaluate(
            (element) =>
              (
                element as HTMLElement & {
                  editor?: { state: { selection: { empty: boolean } } };
                }
              ).editor?.state.selection.empty
          )
        ).toBe(true);
      }).toPass();
      // Inline code by its markdown, then a code block from the toolbar: Enter is a new line there.
      await editor.pressSequentially(" run `ls -la` now");
      await editor.press("Shift+Enter");
      await toolbar
        .getByRole("button", { name: t("richTextEditor.codeBlock") })
        .click();
      await editor.pressSequentially("fun a() {");
      await editor.press("Enter");
      await editor.pressSequentially("    b()");
      await editor.press("Enter");
      await editor.pressSequentially("}");
      await editor.press("ControlOrMeta+Enter");

      const sent = page.locator("article").filter({ hasText: marker });
      await expect(sent.locator('span[style*="color"]')).toContainText(marker);
      await expect(sent.locator("p code")).toHaveText("ls -la");
      // Exactly, with its lines and indentation (toHaveText would collapse the whitespace).
      await expect(sent.locator("pre code")).toHaveJSProperty(
        "textContent",
        "fun a() {\n    b()\n}"
      );
      await expect(editor).toHaveText("");

      // The copy button of the code block: copies its text, confirms with a tick and offers to copy again.
      await page
        .context()
        .grantPermissions(["clipboard-read", "clipboard-write"]);
      const codeBlock = t("richTextEditor.codeBlock");
      await sent.locator("pre").hover();
      await sent
        .getByRole("button", {
          name: `${t("copy")}: ${codeBlock}`,
          exact: true,
        })
        .click();
      expect(await page.evaluate(() => navigator.clipboard.readText())).toBe(
        "fun a() {\n    b()\n}"
      );
      await expect(
        sent.getByRole("button", {
          name: `${t("copied")}: ${codeBlock}`,
          exact: true,
        })
      ).toBeVisible();
      await expect(
        sent.getByRole("button", {
          name: `${t("copy")}: ${codeBlock}`,
          exact: true,
        })
      ).toBeVisible();

      // A code block by ``` and Enter, Tab indenting in it.
      const fenced = `fenced${uniqueSuffix()}`;
      await editor.pressSequentially("```");
      await editor.press("Enter");
      await editor.pressSequentially("if (x)");
      await editor.press("Enter");
      await editor.press("Tab");
      await editor.pressSequentially(fenced);
      await editor.press("ControlOrMeta+Enter");
      await expect(
        page.locator("article").filter({ hasText: fenced }).locator("pre code")
      ).toHaveJSProperty("textContent", `if (x)\n    ${fenced}`);
    } finally {
      await page.request.delete(`/rs/chatRoom/${room.id}`, {
        headers: await writeHeaders(page.request),
      });
    }
  });

  test("a message quoting another one shows it on a click", async ({
    loggedInPage: page,
  }) => {
    const name = `ZZ e2e chat quote ${uniqueSuffix()}`;
    const saved = await page.request.post("/rs/chatRoom/save", {
      headers: await writeHeaders(page.request),
      data: { name, users: [] },
    });
    expect(saved.ok()).toBeTruthy();
    const room = (await saved.json()) as { id: number; conversationId: number };
    try {
      const { t } = await userFormat(page);
      await goto(page, `/chat/${room.conversationId}`);
      const editor = page.getByRole("textbox", {
        name: t("chat.message.placeholder"),
      });
      const original = `original ${uniqueSuffix()}`;
      await editor.click();
      await editor.pressSequentially(original);
      await editor.press("Enter");
      // The first one: the message quoting it contains its text as well.
      const first = page
        .locator("article")
        .filter({ hasText: original })
        .first();
      await expect(first).toBeVisible();

      await showActions(first);
      await first
        .getByRole("button", { name: t("chat.message.quote._") })
        .click();
      // The quote above the editor, which has the focus.
      await expect(
        page.getByRole("button", { name: t("chat.message.quote.remove") })
      ).toBeVisible();
      const answer = `answer ${uniqueSuffix()}`;
      await editor.pressSequentially(answer);
      await editor.press("Enter");
      const quoting = page.locator("article").filter({ hasText: answer });
      const quote = quoting.locator("button").filter({ hasText: original });
      await expect(quote).toBeVisible();
      await expect(
        page.getByRole("button", { name: t("chat.message.quote.remove") })
      ).toHaveCount(0);

      await quote.click();
      await expect(first).toHaveClass(/bg-primary\/10/);
    } finally {
      await page.request.delete(`/rs/chatRoom/${room.id}`, {
        headers: await writeHeaders(page.request),
      });
    }
  });
});
