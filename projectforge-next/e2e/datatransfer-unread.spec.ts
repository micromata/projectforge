import type { APIRequestContext, Page } from "@playwright/test";
import { test, expect, goto, login } from "./fixtures/auth";
import { hasRole } from "./fixtures/credentials";
import { userFormat, type UserFormat } from "./fixtures/format";
import { purgeTestAttachments } from "./fixtures/attachments";
import {
  deleteEntity,
  insert,
  MARKER,
  uniqueSuffix,
  writeHeaders,
} from "./fixtures/seed";

/**
 * The read state of an observed data transfer area: uploads of somebody else are counted in the menu and marked in
 * the list until the observer opens the area, whose new files are marked as such.
 *
 * Two accounts: the full access user (the seed request) administers the area and uploads, the normalo observes it
 * in the browser. An area of its own, created and deleted through the API — no list state stored (`@parallel`).
 */

const FILE = {
  mimeType: "text/plain",
  buffer: Buffer.from("ProjectForge e2e data transfer read state\n"),
};

async function userIdOf(request: APIRequestContext): Promise<number> {
  const res = await request.get("/rs/userStatus", {
    headers: { "X-PF-Frontend": "next" },
  });
  const { userData } = (await res.json()) as { userData: { userId: number } };
  return userData.userId;
}

async function upload(
  request: APIRequestContext,
  areaId: number,
  name: string
): Promise<void> {
  const headers = await writeHeaders(request);
  delete headers["Content-Type"];
  const res = await request.post(
    `/rs/attachments/upload/datatransfer/${areaId}/attachments`,
    { headers, multipart: { file: { name, ...FILE } } }
  );
  expect(res.ok()).toBe(true);
}

/** The counter of the data transfer entry in the user's menu (0 without a badge). */
async function menuCounter(page: Page): Promise<number> {
  const res = await page.request.get("/rs/menu", {
    headers: { "X-PF-Frontend": "next" },
  });
  type Item = { id?: string; badge?: { counter?: number }; subMenu?: Item[] };
  const find = (items: Item[] | undefined): Item | undefined =>
    items
      ?.map((item) => (item.id === "datatransfer" ? item : find(item.subMenu)))
      .find(Boolean);
  const { mainMenu } = (await res.json()) as {
    mainMenu: { menuItems: Item[] };
  };
  return find(mainMenu.menuItems)?.badge?.counter ?? 0;
}

function fileRow(page: Page, name: string) {
  return page.getByRole("row").filter({ hasText: name });
}

function newBadge(page: Page, t: UserFormat["t"], name: string) {
  return fileRow(page, name).getByText(t("attachment.new._"), { exact: true });
}

/** Opens the area from the list by a click: a navigation inside the app, which keeps the cached queries. */
async function openFromList(
  page: Page,
  areaId: number,
  areaName: string
): Promise<void> {
  const marked = page.waitForResponse(
    (res) =>
      res.url().includes(`/rs/datatransferfiles/markRead/${areaId}`) && res.ok()
  );
  await page.getByRole("row").filter({ hasText: areaName }).click();
  await expect(page.getByRole("heading", { name: areaName })).toBeVisible();
  await marked;
}

test.describe("data transfer read state", { tag: "@parallel" }, () => {
  test("counts and marks the uploads of others until the observer opens the area", async ({
    page,
    seedRequest,
  }) => {
    test.skip(!hasRole("normalo-user"), "no normalo account on this instance");
    await login(page, "normalo-user");
    const observerId = await userIdOf(page.request);
    const areaName = `${MARKER} datatransfer unread ${uniqueSuffix()}`;
    const areaId = await insert(seedRequest, "datatransfer", {
      areaName,
      admins: [{ id: await userIdOf(seedRequest) }],
      observers: [{ id: observerId }],
      accessUsers: [{ id: observerId }],
      expiryDays: 7,
      maxUploadSizeKB: 100 * 1024,
    });
    const first = `pf-e2e-unread-${uniqueSuffix()}.txt`;
    const second = `pf-e2e-unread-${uniqueSuffix()}.txt`;
    try {
      const { t } = await userFormat(page);
      const before = await menuCounter(page);
      await upload(seedRequest, areaId, first);
      expect(await menuCounter(page)).toBe(before + 1);

      // The list counts the new uploads of the area.
      await goto(page, "/datatransfer");
      const areaRow = page.getByRole("row").filter({ hasText: areaName });
      await expect(
        areaRow.getByLabel(t("plugins.datatransfer.unread._"), { exact: true })
      ).toHaveText("1");

      // Opened: the file is new, the area is read.
      await openFromList(page, areaId, areaName);
      await expect(newBadge(page, t, first)).toBeVisible();
      expect(await menuCounter(page)).toBe(before);

      // Back to the list, another upload, and in again within the stale time of the cached queries: only the
      // second file is new now, the first one was seen.
      await page.getByRole("link", { name: t("back"), exact: true }).click();
      await expect(areaRow).toBeVisible();
      await upload(seedRequest, areaId, second);
      await openFromList(page, areaId, areaName);
      await expect(newBadge(page, t, second)).toBeVisible();
      await expect(fileRow(page, first)).toBeVisible();
      await expect(newBadge(page, t, first)).toHaveCount(0);
      expect(await menuCounter(page)).toBe(before);
    } finally {
      await purgeTestAttachments(page, "datatransfer", areaId);
      await deleteEntity(seedRequest, "datatransfer", areaId).catch(
        () => undefined
      );
    }
  });
});
