import type { Page } from "@playwright/test";
import { test, expect, goto } from "./fixtures/auth";
import { userFormat } from "./fixtures/format";
import { isPluginActive } from "./fixtures/plugins";

/**
 * The chart dashboard (components/shared/dashboard/), on the liquidity forecast: a tile's width is changed
 * in edit mode via the tile menu and by dragging its resize handle, survives a reload (stored per user
 * through `/rs/uiSettings/dashboard/{id}`), and "Reset layout" brings the defaults back. Position, heights
 * and hiding share the very plumbing.
 *
 * `@parallel`: the only state touched is this dashboard's layout, which nothing else asserts on, and the
 * test resets it at the end.
 */
test.describe("chart dashboard", { tag: "@parallel" }, () => {
  test.beforeEach(async ({ loggedInPage: page }) => {
    test.skip(
      !(await isPluginActive(page.request, "liquidplanning")),
      "the liquidity planning plugin is not active on this instance"
    );
  });

  test("stores a tile's width and resets the layout", async ({
    loggedInPage: page,
  }) => {
    const format = await userFormat(page);
    const openForecast = async () => {
      await goto(page, "/liquidity");
      await page
        .getByRole("button", {
          name: format.t("plugins.liquidityplanning.forecast._"),
          exact: true,
        })
        .click();
    };
    const balance = page.locator("[data-slot=card]").filter({
      hasText: format.t("plugins.liquidityplanning.forecast.balance"),
    });
    /** The balance tile's share of the dashboard grid's width. */
    const balanceShare = async () => {
      const tile = await balance.boundingBox();
      const grid = await page.locator(".react-grid-layout").boundingBox();
      return tile!.width / grid!.width;
    };
    const saved = () =>
      page.waitForResponse(
        (response) =>
          response.request().method() === "POST" &&
          response.url().includes("/rs/uiSettings/dashboard/liquidity.forecast")
      );
    const arrange = () =>
      page
        .getByRole("button", { name: format.t("dashboard.arrange._") })
        .click();

    await openForecast();
    await expect(balance).toBeVisible();
    // Starts from the defaults: full width.
    await resetIfArranged(page, format.t);
    expect(await balanceShare()).toBeGreaterThan(0.9);

    await arrange();
    await balance
      .getByRole("button", { name: format.t("dashboard.tileMenu") })
      .click();
    const stored = saved();
    await page
      .getByRole("menuitemradio", { name: format.t("dashboard.width.half") })
      .click();
    await stored;
    expect(await balanceShare()).toBeLessThan(0.6);
    await page
      .getByRole("button", { name: format.t("dashboard.done") })
      .click();

    await page.reload();
    await openForecast();
    await expect(balance).toBeVisible();
    expect(await balanceShare()).toBeLessThan(0.6);

    // Dragging the right edge back to the right widens the tile to the full grid again.
    await arrange();
    const handle = page
      .locator(".react-grid-item", { has: balance })
      .locator(".react-resizable-handle-e");
    await handle.scrollIntoViewIfNeeded();
    const from = (await handle.boundingBox())!;
    const grid = (await page.locator(".react-grid-layout").boundingBox())!;
    const resized = saved();
    await page.mouse.move(from.x + from.width / 2, from.y + from.height / 2);
    await page.mouse.down();
    await page.mouse.move(grid.x + grid.width + 40, from.y + from.height / 2, {
      steps: 10,
    });
    await page.mouse.up();
    await resized;
    expect(await balanceShare()).toBeGreaterThan(0.9);
    // Back on the defaults: nothing left to reset.
    const resetButton = page.getByRole("button", {
      name: format.t("dashboard.reset"),
    });
    await expect(resetButton).toBeDisabled();

    // "Reset layout" brings the defaults back after an arrangement.
    await balance
      .getByRole("button", { name: format.t("dashboard.tileMenu") })
      .click();
    const halved = saved();
    await page
      .getByRole("menuitemradio", { name: format.t("dashboard.width.half") })
      .click();
    await halved;
    expect(await balanceShare()).toBeLessThan(0.6);
    const reset = saved();
    await resetButton.click();
    await reset;
    expect(await balanceShare()).toBeGreaterThan(0.9);
  });
});

/** Leaves the dashboard on its defaults, should an earlier, aborted run have left an arrangement behind. */
async function resetIfArranged(page: Page, t: (key: string) => string) {
  await page.getByRole("button", { name: t("dashboard.arrange._") }).click();
  const reset = page.getByRole("button", { name: t("dashboard.reset") });
  if (await reset.isEnabled()) {
    const stored = page.waitForResponse((response) =>
      response.url().includes("/rs/uiSettings/dashboard/")
    );
    await reset.click();
    await stored;
  }
  await page.getByRole("button", { name: t("dashboard.done") }).click();
}
