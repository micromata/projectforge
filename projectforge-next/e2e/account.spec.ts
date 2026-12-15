import { test, expect, goto } from "./fixtures/auth";
import { userFormat } from "./fixtures/format";
import { hasEntries, waitForRows } from "./fixtures/list-table";
import { KONTO_METADATA } from "../lib/metadata/konto.generated";
import { ACCOUNT_PAGE } from "../components/features/account/account.page";
import { columnHeaderKeyOf, columnIdOf } from "../lib/page-def/define-page";
import { writeHeaders } from "./fixtures/seed";

/**
 * The account page against the live backend (see ACCOUNT_PAGE and KontoEntityRest).
 *
 * Read-only: the database is a copy of production, and `KontoDO` supports no real delete, so an
 * inserted account number would stay occupied for good. Every save below is intercepted before it
 * reaches the server; what is asserted is what the page shows of the stored accounts and what the
 * form refuses on its own.
 */
test.describe("account", { tag: "@parallel" }, () => {
  test.beforeEach(async ({ loggedInPage: page }) => {
    await page.request
      .post("/rs/account/filter/reset", {
        headers: await writeHeaders(page.request),
      })
      .catch(() => undefined);
  });

  test("shows the declared columns under the labels of KontoDO", async ({
    loggedInPage: page,
  }) => {
    const { t } = await userFormat(page);
    await goto(page, "/account");

    await expect(
      page.getByRole("heading", { name: t(ACCOUNT_PAGE.titleKey) })
    ).toBeVisible();
    for (const column of ACCOUNT_PAGE.columns) {
      const key = columnHeaderKeyOf(column, KONTO_METADATA);
      await expect(
        page.getByRole("columnheader", { name: t(key) }),
        `column ${columnIdOf(column)}`
      ).toHaveCount(1);
    }
  });

  test("sorts by the account number by default, as Wicket's list does", async ({
    loggedInPage: page,
  }) => {
    test.skip(
      !(await hasEntries(page.request, "account")),
      "no account in this database"
    );
    await goto(page, "/account");
    const rows = await waitForRows(page);

    await expect
      .poll(
        async () => {
          const shown = (await rows.locator("td:first-child").allInnerTexts())
            .map((text) => Number(text.trim()))
            .filter((n) => !Number.isNaN(n));
          return (
            shown.length > 0 &&
            shown.every((n, i) => i === 0 || shown[i - 1] <= n)
          );
        },
        { message: "the number column must sort ascending" }
      )
      .toBe(true);
  });

  test("offers the seller's bank accounts as a select, not as free text", async ({
    loggedInPage: page,
  }) => {
    const { t } = await userFormat(page);
    const configured = (await (
      await page.request.get("/rs/account/sellerBankAccounts", {
        headers: { "X-PF-Frontend": "next" },
      })
    ).json()) as unknown[];
    await goto(page, "/account/new");

    const label = t("fibu.konto.sellerBankAccountName");
    // Where the installation configured bank accounts, the field is a choice among them (Wicket's
    // dropdown); only without any is it the text box keeping a stored value editable.
    if (configured.length > 0) {
      await expect(page.getByRole("combobox", { name: label })).toBeVisible();
      await expect(page.getByRole("textbox", { name: label })).toHaveCount(0);
    } else {
      await expect(page.getByRole("textbox", { name: label })).toBeVisible();
    }
  });

  test("posts the supplier number and the payment terms with the account", async ({
    loggedInPage: page,
  }) => {
    const { t } = await userFormat(page);
    // Intercepted, not saved: see above.
    let posted: Record<string, unknown> | undefined;
    await page.route("**/rs/account/{insert,update}*", (route) => {
      posted = route.request().postDataJSON() as Record<string, unknown>;
      return route.abort();
    });

    await goto(page, "/account/new");
    await page
      .getByLabel(t("fibu.konto.nummer"), { exact: true })
      .fill("99999");
    await page
      .getByLabel(t("fibu.konto.bezeichnung"), { exact: true })
      .fill("e2e payment terms");
    await page
      .getByLabel(t("fibu.konto.supplierNumber._"), { exact: true })
      .fill("L-4711");
    await page
      .getByLabel(t("fibu.konto.paymentTermDays"), { exact: true })
      .fill("30");
    await page
      .getByLabel(t("fibu.konto.discountPercent"), { exact: true })
      .fill("2");
    await page
      .getByLabel(t("fibu.konto.discountTermDays"), { exact: true })
      .fill("10");
    await page.getByRole("button", { name: t("create") }).click();

    await expect.poll(() => posted).toBeDefined();
    // The form posts the account as `data` (PostData).
    expect(posted?.data).toMatchObject({
      supplierNumber: "L-4711",
      paymentTermDays: 30,
      discountPercent: 2,
      discountTermDays: 10,
    });
  });

  test("refuses to save an account without number and name", async ({
    loggedInPage: page,
  }) => {
    const { t } = await userFormat(page);
    let saveAttempted = false;
    await page.route("**/rs/account/{insert,update}*", (route) => {
      saveAttempted = true;
      return route.abort();
    });

    await goto(page, "/account/new");
    await page.getByRole("button", { name: t("create") }).click();

    for (const key of ["fibu.konto.nummer", "fibu.konto.bezeichnung"]) {
      await expect(
        page.getByText(t("validation.error.fieldRequired", { arg0: t(key) }))
      ).toHaveCount(1);
    }
    expect(
      saveAttempted,
      "an incomplete account must not reach the server"
    ).toBe(false);
  });
});
