import type { Page } from "@playwright/test";
import { test, expect, goto } from "./fixtures/auth";

/** The app's navigation state, as its navigationStateScript tells it after a navigation. */
async function tellCanGoBack(page: Page, canGoBack: boolean) {
  await page.evaluate((value) => {
    const state = { canGoBack: value };
    (window as unknown as { __pfAppNavigation: unknown }).__pfAppNavigation =
      state;
    window.dispatchEvent(
      new CustomEvent("pf-app-navigation", { detail: state })
    );
  }, canGoBack);
}

/**
 * The back button of the top bar in the app (AppBackButton): only in the app and only if the app tells that its
 * WebView can go back. Reads only.
 */
test.describe("app back button", { tag: "@parallel" }, () => {
  test("in the app: shown when the app can go back, goes back", async ({
    loggedInPage: page,
  }) => {
    await page.addInitScript(() => {
      Object.defineProperty(navigator, "userAgent", {
        get: () => "Mozilla/5.0 ProjectForgeApp/1.6.0 (browser2FA)",
      });
    });
    await goto(page, "/book");
    await goto(page, "/address");
    const back = page.getByTestId("app-back");
    await expect(page.getByTestId("chat-link")).toBeVisible();
    await expect(back).toHaveCount(0);

    await tellCanGoBack(page, true);
    await expect(back).toBeVisible();
    await back.click();
    await expect(page).toHaveURL(/\/next\/book\/?$/);

    await tellCanGoBack(page, false);
    await expect(back).toHaveCount(0);
  });

  test("in a browser: never shown", async ({ loggedInPage: page }) => {
    await goto(page, "/book");
    await expect(page.getByTestId("chat-link")).toBeVisible();
    await tellCanGoBack(page, true);
    await expect(page.getByTestId("app-back")).toHaveCount(0);
  });
});
