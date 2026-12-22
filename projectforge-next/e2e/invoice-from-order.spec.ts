import { test, expect, goto, loginWithOwnSession } from "./fixtures/auth";
import { hasRole } from "./fixtures/credentials";
import { typeNumber } from "./fixtures/form";
import { label, userFormat } from "./fixtures/format";
import { formatCurrency } from "../lib/format";
import { insert, markAsDeleted, MARKER, uniqueSuffix } from "./fixtures/seed";
import type { APIRequestContext } from "@playwright/test";

/**
 * "Create invoice" of the order book (`/invoice/new?order=…[&orderPosition=…]`, built by
 * `OutgoingInvoiceEntityRest.newBaseDTO`): from the whole order and from one position, and refused for a user
 * without the invoice right.
 *
 * Nothing is saved: the invoice stays an unsaved preset (a saved one would spend an invoice number). The order is
 * marked as deleted afterwards, as orders can't be removed physically.
 */

test.describe.configure({ timeout: 120_000 });

interface SeededOrder {
  id: number;
  title: string;
  positionIds: number[];
}

/** A commissioned order of two positions, the first with a customer order number of its own. */
async function createOrder(request: APIRequestContext): Promise<SeededOrder> {
  const title = `${MARKER} invoice from order ${uniqueSuffix()}`;
  const id = await insert(request, "order", {
    titel: title,
    status: "BEAUFTRAGT",
    kundeText: `${MARKER} customer`,
    customerOrderNumber: "E2E-PO-1",
    periodOfPerformanceBegin: "2099-01-01",
    periodOfPerformanceEnd: "2099-12-31",
    positionen: [
      {
        number: 1,
        status: "BEAUFTRAGT",
        titel: `${title} development`,
        nettoSumme: 1000,
        // The same as the order's, so both positions go into one invoice.
        customerOrderNumber: "E2E-PO-1",
      },
      {
        number: 2,
        status: "BEAUFTRAGT",
        titel: `${title} operations`,
        nettoSumme: 500,
      },
    ],
  });
  const res = await request.get(`/rs/order/${id}`, {
    headers: { "X-PF-Frontend": "next" },
  });
  expect(res.ok()).toBe(true);
  const order = (await res.json()) as { positionen?: { id: number }[] };
  return { id, title, positionIds: (order.positionen ?? []).map((p) => p.id) };
}

interface InvoicePreset {
  betreff?: string;
  customerOrderNumber?: string;
  positionen?: {
    number?: number;
    text?: string;
    einzelNetto?: number;
    auftragsPosition?: { id?: number };
  }[];
}

test.describe("invoice from order", { tag: "@lane-order" }, () => {
  test("the whole order and one position each give a preset invoice", async ({
    loggedInPage: page,
  }) => {
    const format = await userFormat(page);
    const order = await createOrder(page.request);
    try {
      await goto(page, `/order/${order.id}`);
      // The link opens the invoice in a new tab, the order stays in this one.
      const [wholeTab] = await Promise.all([
        page.context().waitForEvent("page"),
        page
          .getByRole("link", {
            name: format.t("fibu.auftrag.createInvoice._"),
            exact: true,
          })
          .first()
          .click(),
      ]);
      await expect(wholeTab).toHaveURL(
        new RegExp(`/invoice/new\\?order=${order.id}$`)
      );
      await expect(
        wholeTab.getByLabel(label(format, "fibu.rechnung.betreff"), {
          exact: true,
        })
      ).toHaveValue(order.title);
      await wholeTab.close();
      await expect(page).toHaveURL(new RegExp(`/order/${order.id}$`));

      // The preset the page was filled with, as the backend builds it.
      const whole = (await (
        await page.request.get(
          `/rs/outgoingInvoice/newEntry?order=${order.id}&template=none`,
          { headers: { "X-PF-Frontend": "next" } }
        )
      ).json()) as InvoicePreset;
      expect(whole.betreff).toBe(order.title);
      expect(whole.customerOrderNumber).toBe("E2E-PO-1");
      expect(whole.positionen?.map((p) => p.einzelNetto)).toEqual([1000, 500]);
      expect(whole.positionen?.map((p) => p.auftragsPosition?.id)).toEqual(
        order.positionIds
      );

      // The link of the second position, inside its folded row.
      await page.getByText(`${order.title} operations`).first().click();
      const [positionTab] = await Promise.all([
        page.context().waitForEvent("page"),
        page
          .getByRole("link", {
            name: format.t("fibu.auftrag.createInvoice._"),
            exact: true,
          })
          .last()
          .click(),
      ]);
      await expect(positionTab).toHaveURL(
        new RegExp(
          `/invoice/new\\?order=${order.id}&orderPosition=${order.positionIds[1]}$`
        )
      );
      await expect(
        positionTab.getByLabel(label(format, "fibu.rechnung.betreff"), {
          exact: true,
        })
      ).toHaveValue(order.title);
      await positionTab.close();
      const single = (await (
        await page.request.get(
          `/rs/outgoingInvoice/newEntry?order=${order.id}&orderPosition=${order.positionIds[1]}`,
          { headers: { "X-PF-Frontend": "next" } }
        )
      ).json()) as InvoicePreset;
      expect(single.positionen?.map((p) => p.text)).toEqual([
        `${order.title} operations`,
      ]);
      expect(single.positionen?.[0].einzelNetto).toBe(500);
    } finally {
      await markAsDeleted(page.request, "order", order.id);
    }
  });

  test("an amount changed in one position stays with that position", async ({
    loggedInPage: page,
  }) => {
    const format = await userFormat(page);
    const currency = (value: number) => formatCurrency(value, format.context);
    const order = await createOrder(page.request);
    try {
      // Numbered by the backend: the form tells the unsaved positions apart by their number, and with all
      // of them at 0 every position showed the sums of the last one.
      const preset = (await (
        await page.request.get(
          `/rs/outgoingInvoice/newEntry?order=${order.id}&template=none`,
          { headers: { "X-PF-Frontend": "next" } }
        )
      ).json()) as InvoicePreset;
      expect(preset.positionen?.map((p) => p.number)).toEqual([1, 2]);

      await goto(page, `/invoice/new?order=${order.id}`);
      const rows = page.locator('[data-slot="collapsible"]');
      const development = rows
        .filter({ hasText: `${order.title} development` })
        .first();
      const operations = rows
        .filter({ hasText: `${order.title} operations` })
        .first();
      const header = (row: typeof development) =>
        row.locator('[data-slot="collapsible-trigger"]').first();
      await expect(header(development)).toContainText(currency(1000), {
        timeout: 60_000,
      });
      await expect(header(operations)).toContainText(currency(500));

      await typeNumber(
        development.getByLabel(
          label(format, "fibu.rechnung.position.einzelNetto"),
          {
            exact: true,
          }
        ),
        "700"
      );
      await expect(header(development)).toContainText(currency(700));
      await expect(header(operations)).toContainText(currency(500));
    } finally {
      await markAsDeleted(page.request, "order", order.id);
    }
  });

  test("a position of another order is refused with a message", async ({
    loggedInPage: page,
  }) => {
    const order = await createOrder(page.request);
    try {
      const res = await page.request.get(
        `/rs/outgoingInvoice/newEntry?order=${order.id}&orderPosition=-1`,
        { headers: { "X-PF-Frontend": "next" } }
      );
      expect(res.status()).toBe(406);
      // The page shows the backend's message instead of an empty form.
      await goto(page, `/invoice/new?order=${order.id}&orderPosition=-1`);
      const message = (
        (await res.json()) as { validationErrors: { message: string }[] }
      ).validationErrors[0].message;
      await expect(page.getByText(message, { exact: true })).toBeVisible();
    } finally {
      await markAsDeleted(page.request, "order", order.id);
    }
  });

  test("an unusable template is told in a dialog, the form stays", async ({
    loggedInPage: page,
  }) => {
    const format = await userFormat(page);
    const order = await createOrder(page.request);
    // No invoice has this number; the order (free-text customer only) would refuse any other one too.
    const number = "2147480000";
    try {
      const check = (await (
        await page.request.get(
          `/rs/outgoingInvoice/templateCheck?order=${order.id}&template=${number}`,
          { headers: { "X-PF-Frontend": "next" } }
        )
      ).json()) as { valid: boolean; message?: string };
      expect(check.valid).toBe(false);

      await goto(page, `/invoice/new?order=${order.id}`);
      const input = page.getByLabel(format.t("fibu.rechnung.template.number"), {
        exact: true,
      });
      await input.fill(number);
      await page
        .getByRole("button", {
          name: format.t("fibu.rechnung.template.apply"),
          exact: true,
        })
        .click();
      const dialog = page.getByRole("alertdialog");
      await expect(
        dialog.getByText(check.message!, { exact: true })
      ).toBeVisible();
      await dialog
        .getByRole("button", { name: format.t("ok"), exact: true })
        .click();
      await expect(dialog).toBeHidden();
      // Neither url nor form changed.
      await expect(page).toHaveURL(
        new RegExp(`/invoice/new\\?order=${order.id}$`)
      );
      await expect(
        page.getByLabel(label(format, "fibu.rechnung.betreff"), {
          exact: true,
        })
      ).toHaveValue(order.title);
      await expect(input).toHaveValue(number);
    } finally {
      await markAsDeleted(page.request, "order", order.id);
    }
  });

  test("a user without the invoice right gets no preset", async ({
    loggedInPage: page,
    browser,
  }) => {
    test.skip(!hasRole("normalo-user"), "No normalo-user on this instance.");
    const order = await createOrder(page.request);
    const normalo = await browser.newPage({
      baseURL: test.info().project.use.baseURL,
    });
    try {
      await loginWithOwnSession(normalo, "normalo-user");
      const res = await normalo.request.get(
        `/rs/outgoingInvoice/newEntry?order=${order.id}`,
        { headers: { "X-PF-Frontend": "next" } }
      );
      expect(res.status()).toBe(403);
    } finally {
      await normalo.close();
      await markAsDeleted(page.request, "order", order.id);
    }
  });
});
