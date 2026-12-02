"use client";

import Link from "next/link";
import { useSearchParams } from "next/navigation";
import { useTranslations } from "next-intl";
import { useQuery } from "@tanstack/react-query";
import { PageShell } from "@/components/shared/page-shell";
import { EntityEditHeader } from "@/components/shared/edit/entity-edit-header";
import { Button } from "@/components/ui/button";
import {
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from "@/components/ui/table";
import { useFormatContext } from "@/hooks/use-format";
import { formatCurrency, formatDate, formatYearMonth } from "@/lib/format";
import { leafKeyOf } from "@/lib/leaf-key";
import { AUFTRAG_METADATA } from "@/lib/metadata/auftrag.generated";
import { AUFTRAGS_POSITION_METADATA } from "@/lib/metadata/auftrags-position.generated";
import { fetchOrderSnapshot, type OrderSnapshotView } from "@/lib/rs/order";
import { OrderSnapshotBanner } from "./order-snapshot-banner";

type EnumField = { enumValues?: readonly { value: string; i18nKey: string }[] };

/**
 * One order as it was on a past day (`/order/snapshot?date=…&id=…`), opened from a row of the order book while its
 * Stichtag filter is set. Read only and marked as such all over: a coloured band names the day, there is no save,
 * delete or clone, and the way to the order as it is now is a link of its own. It shows what the order book snapshot
 * holds and nothing else (see `OrderSnapshotView`): no description, contacts, attachments or comments.
 */
export function OrderSnapshotPage() {
  const t = useTranslations();
  const format = useFormatContext();
  const params = useSearchParams();
  const date = params.get("date") ?? "";
  const idParam = params.get("id") ?? "";
  const id = /^[1-9]\d*$/.test(idParam) ? Number(idParam) : null;
  const label = (key: string) => t(leafKeyOf(key, t.has));
  const enumLabel = (field: EnumField, value?: string | null) => {
    if (!value) return "";
    const entry = field.enumValues?.find((it) => it.value === value);
    return entry ? t(entry.i18nKey) : value;
  };

  const query = useQuery({
    queryKey: ["order", "snapshot", date, id],
    queryFn: ({ signal }) => fetchOrderSnapshot(date, id!, signal),
    enabled: !!date && id != null,
  });
  const order: OrderSnapshotView | undefined = query.data;
  const currency = (value: number | null | undefined) =>
    formatCurrency(value ?? 0, format);

  return (
    <PageShell>
      {/* The head of an edit page, with the way back to the order book (which keeps its Stichtag filter): the view
          is opened from a row of that list, so it is where one returns to. */}
      <EntityEditHeader
        category={t("menu.fibu._")}
        listRoute="/order"
        listLabel={t("fibu.auftrag.title.list")}
        title={
          order ? `${order.nummer ?? ""} ${order.titel ?? ""}`.trim() : idParam
        }
        trailing={
          id != null && (
            <Button asChild variant="outline" size="sm">
              <Link href={`/order/${id}`}>
                {t("fibu.auftrag.snapshotOpenCurrent")}
              </Link>
            </Button>
          )
        }
      />
      {/* Room between the head's bottom line and the band. */}
      <div className="h-3" />
      {order && (
        <OrderSnapshotBanner
          title={t("fibu.auftrag.snapshotViewBanner", {
            arg0: formatDate(order.snapshotDate, format),
          })}
          snapshotDate={order.snapshotDate}
          requestedDate={order.requestedDate}
          hint={t("fibu.auftrag.snapshotViewHint")}
        />
      )}
      {query.isError && (
        <p className="mx-4 text-sm text-destructive">
          {query.error instanceof Error
            ? query.error.message
            : String(query.error)}
        </p>
      )}
      {order && (
        // A tinted background, so the page can't be taken for the edit form of the order.
        <div className="mx-4 mb-4 flex flex-col gap-4 rounded-md bg-warning/5 p-4">
          <dl className="grid grid-cols-1 gap-x-6 gap-y-2 text-sm sm:grid-cols-2 lg:grid-cols-4">
            <Field
              label={label(AUFTRAG_METADATA.fields.nummer.i18nKey)}
              value={order.nummer}
            />
            <Field
              label={label(AUFTRAG_METADATA.fields.status.i18nKey)}
              value={enumLabel(AUFTRAG_METADATA.fields.status, order.status)}
            />
            <Field label={label("fibu.kunde")} value={order.customer} />
            <Field label={label("fibu.projekt")} value={order.project} />
            <Field
              label={label(AUFTRAG_METADATA.fields.angebotsDatum.i18nKey)}
              value={formatDate(order.angebotsDatum, format)}
            />
            <Field
              label={label("fibu.periodOfPerformance")}
              value={`${formatDate(order.periodOfPerformanceBegin, format)} – ${formatDate(order.periodOfPerformanceEnd, format)}`}
            />
            <Field
              label={label(AUFTRAG_METADATA.fields.forecastType.i18nKey)}
              value={enumLabel(
                AUFTRAG_METADATA.fields.forecastType,
                order.forecastType
              )}
            />
            <Field
              label={label(
                AUFTRAG_METADATA.fields.probabilityOfOccurrence.i18nKey
              )}
              value={order.probabilityOfOccurrence}
            />
            <Field
              label={label("fibu.common.netto")}
              value={currency(order.netSum)}
            />
            <Field
              label={label("fibu.auftrag.status.beauftragt")}
              value={currency(order.commissionedNetSum)}
            />
            <Field
              label={label("fibu.fakturiert")}
              value={currency(order.invoicedSum)}
            />
            <Field
              label={label("fibu.notYetInvoiced")}
              value={currency(order.notYetInvoicedSum)}
            />
          </dl>

          <section>
            <h2 className="mb-1 text-sm font-semibold">
              {label("fibu.auftrag.positions")}
            </h2>
            <Table>
              <TableHeader>
                <TableRow>
                  <TableHead>{label("label.position.short")}</TableHead>
                  <TableHead>
                    {label(AUFTRAGS_POSITION_METADATA.fields.titel.i18nKey)}
                  </TableHead>
                  <TableHead>
                    {label(AUFTRAGS_POSITION_METADATA.fields.status.i18nKey)}
                  </TableHead>
                  <TableHead>
                    {label(
                      AUFTRAGS_POSITION_METADATA.fields.paymentType.i18nKey
                    )}
                  </TableHead>
                  <TableHead className="text-right">
                    {label("fibu.common.netto")}
                  </TableHead>
                  <TableHead className="text-right">
                    {label("fibu.fakturiert")}
                  </TableHead>
                  <TableHead className="text-right">
                    {label("fibu.notYetInvoiced")}
                  </TableHead>
                  <TableHead>{label("fibu.periodOfPerformance")}</TableHead>
                  <TableHead>
                    {label("fibu.auftrag.snapshotForecast")}
                  </TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {order.positions.map((pos) => (
                  <TableRow key={pos.number ?? pos.titel ?? ""}>
                    <TableCell>{pos.number}</TableCell>
                    <TableCell>{pos.titel}</TableCell>
                    <TableCell>
                      {enumLabel(
                        AUFTRAGS_POSITION_METADATA.fields.status,
                        pos.status
                      )}
                    </TableCell>
                    <TableCell>
                      {enumLabel(
                        AUFTRAGS_POSITION_METADATA.fields.paymentType,
                        pos.paymentType
                      )}
                    </TableCell>
                    <TableCell className="text-right tabular-nums">
                      {currency(pos.netSum)}
                    </TableCell>
                    <TableCell className="text-right tabular-nums">
                      {currency(pos.invoicedSum)}
                    </TableCell>
                    <TableCell className="text-right tabular-nums">
                      {currency(pos.notYetInvoicedSum)}
                    </TableCell>
                    <TableCell>
                      {pos.periodOfPerformanceBegin ||
                      pos.periodOfPerformanceEnd
                        ? `${formatDate(pos.periodOfPerformanceBegin, format)} – ${formatDate(pos.periodOfPerformanceEnd, format)}`
                        : ""}
                    </TableCell>
                    <TableCell className="text-xs tabular-nums">
                      {pos.forecast.map((month) => (
                        <div key={month.month}>
                          {formatYearMonth(month.month, format)}:{" "}
                          {currency(month.toBeInvoicedSum)}
                        </div>
                      ))}
                    </TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </section>

          {order.paymentSchedules.length > 0 && (
            <section>
              <h2 className="mb-1 text-sm font-semibold">
                {label("fibu.auftrag.paymentschedule")}
              </h2>
              <Table>
                <TableHeader>
                  <TableRow>
                    <TableHead>#</TableHead>
                    <TableHead>{label("label.position.short")}</TableHead>
                    <TableHead>{label("date")}</TableHead>
                    <TableHead className="text-right">
                      {label("fibu.common.netto")}
                    </TableHead>
                    <TableHead>{label("comment")}</TableHead>
                    <TableHead>
                      {label("fibu.auftrag.vollstaendigFakturiert")}
                    </TableHead>
                  </TableRow>
                </TableHeader>
                <TableBody>
                  {order.paymentSchedules.map((schedule) => (
                    <TableRow key={schedule.number}>
                      <TableCell>{schedule.number}</TableCell>
                      <TableCell>{schedule.positionNumber}</TableCell>
                      <TableCell>
                        {formatDate(schedule.scheduleDate, format)}
                      </TableCell>
                      <TableCell className="text-right tabular-nums">
                        {currency(schedule.amount)}
                      </TableCell>
                      <TableCell>{schedule.comment}</TableCell>
                      <TableCell>
                        {schedule.vollstaendigFakturiert ? "✓" : ""}
                      </TableCell>
                    </TableRow>
                  ))}
                </TableBody>
              </Table>
            </section>
          )}
        </div>
      )}
    </PageShell>
  );
}

function Field({
  label,
  value,
}: {
  label: string;
  value: string | number | null | undefined;
}) {
  return (
    <div className="flex flex-col">
      <dt className="text-[11px] text-muted-foreground">{label}</dt>
      <dd>{value ?? ""}</dd>
    </div>
  );
}
