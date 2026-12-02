"use client";

import { useTranslations } from "next-intl";
import { HugeiconsIcon } from "@hugeicons/react";
import { PrinterIcon } from "@hugeicons/core-free-icons";
import { Button } from "@/components/ui/button";
import { Label } from "@/components/ui/label";
import { Switch } from "@/components/ui/switch";
import { AbsenceKindsSelect } from "@/components/shared/absence-kinds/absence-kinds-select";
import type { EntityRef } from "@/components/shared/entity-autocomplete";
import { EntityMultiAutocomplete } from "@/components/shared/entity-multi-autocomplete";
import { ExportButton } from "@/components/shared/export-button";
import { HintTooltip } from "@/components/shared/hint-tooltip";
import { FavoritesMenu } from "@/components/shared/favorites/favorites-menu";
import { PeriodStepper } from "@/components/shared/period-stepper";
import { useFormatContext } from "@/hooks/use-format";
import type { PeriodKind } from "@/lib/date-period";
import { formatDateRange } from "@/lib/format";
import type { AbsenceKind } from "@/lib/rs/absence-kinds";
import {
  VACATION_EXPORT_USERS_URL,
  VACATION_EXPORT_GROUPS_URL,
} from "@/lib/rs/vacation-export";
import { VacationExportCustomPeriod } from "./vacation-export-custom-period";
import type { ExportPeriod } from "./vacation-export-period";
import { VacationChartWidthSelect } from "./vacation-chart-width-select";
import type { ChartWidth } from "@/components/shared/absence-chart/absence-chart-width";
import type { useVacationExportFavorites } from "./use-vacation-export-favorites";

/**
 * What the team vacation calendar shows: the users and groups (the lookups offer only what the user may
 * pick), the period — quarter, calendar year or a free range of days, paged with the arrows, not before `min` — the width of the day
 * columns, which absences are shown (vacations, availability entries by status; in the chart and the export), the Excel export of the
 * same choice and the print of the calendar shown (`canPrint`: one is shown); "only persons with entries" hides the
 * rows without an absence in the period (only in the chart). The favorites hold named choices of
 * users and groups. Not printed itself (see VacationExportPage).
 */
export function VacationExportFilterRow({
  kinds,
  users,
  groups,
  period,
  shortened,
  min,
  dayWidth,
  absenceKinds,
  favorites,
  exporting,
  canPrint,
  onUsersChange,
  onGroupsChange,
  onPeriodChange,
  onCustomPeriodChange,
  onCustomStep,
  onDayWidthChange,
  onAbsenceKindsChange,
  onlyWithEntries,
  onOnlyWithEntriesChange,
  onExport,
}: {
  kinds: readonly PeriodKind[];
  users: EntityRef[];
  groups: EntityRef[];
  period: ExportPeriod;
  shortened: boolean;
  min: string | null;
  dayWidth: ChartWidth;
  absenceKinds: AbsenceKind[];
  favorites: ReturnType<typeof useVacationExportFavorites>;
  exporting: boolean;
  canPrint: boolean;
  onUsersChange: (value: EntityRef[]) => void;
  onGroupsChange: (value: EntityRef[]) => void;
  onPeriodChange: (kind: PeriodKind, anchor: string) => void;
  onCustomPeriodChange: (from: string, until: string) => void;
  onCustomStep: (steps: number) => void;
  onDayWidthChange: (value: ChartWidth) => void;
  onAbsenceKindsChange: (value: AbsenceKind[]) => void;
  onlyWithEntries: boolean;
  onOnlyWithEntriesChange: (value: boolean) => void;
  onExport: () => void;
}) {
  const t = useTranslations();
  const ctx = useFormatContext();
  const remove = (entry: EntityRef) => `${t("delete")}: ${entry.displayName}`;
  return (
    <div className="flex flex-wrap items-end gap-4 print:hidden">
      <div className="flex min-w-64 flex-1 flex-col gap-1.5">
        <Label htmlFor="vacation-export-users">
          {t("vacation.export.persons")}
        </Label>
        <EntityMultiAutocomplete
          id="vacation-export-users"
          url={VACATION_EXPORT_USERS_URL}
          refType="user"
          value={users}
          onChange={onUsersChange}
          removeLabel={remove}
          sorted
        />
      </div>
      <div className="flex min-w-64 flex-1 flex-col gap-1.5">
        <Label htmlFor="vacation-export-groups">{t("group.groups")}</Label>
        <EntityMultiAutocomplete
          id="vacation-export-groups"
          url={VACATION_EXPORT_GROUPS_URL}
          refType="group"
          value={groups}
          onChange={onGroupsChange}
          removeLabel={remove}
          sorted
        />
      </div>
      <div className="flex flex-col gap-1.5">
        <span className="text-sm font-medium">{t("filter.period")}</span>
        <div className="flex items-center gap-2">
          <PeriodStepper
            kinds={kinds}
            current={
              period.kind ? { kind: period.kind, anchor: period.from } : null
            }
            anchor={period.from}
            onSelect={onPeriodChange}
            onClear={() => onCustomPeriodChange(period.from, period.until)}
            // A free range pages by the days it spans, and is kept inside `min` by the page itself.
            onStep={period.kind ? undefined : onCustomStep}
            genericArrows={!period.kind}
            min={period.kind ? min : null}
            longLabel
          />
          {period.kind ? (
            <span className="whitespace-nowrap text-sm tabular-nums">
              {formatDateRange(period.from, period.until, ctx)}
            </span>
          ) : (
            <VacationExportCustomPeriod
              from={period.from}
              until={period.until}
              shortened={shortened}
              onChange={onCustomPeriodChange}
            />
          )}
        </div>
      </div>
      <VacationChartWidthSelect value={dayWidth} onChange={onDayWidthChange} />
      <AbsenceKindsSelect
        value={absenceKinds}
        onChange={onAbsenceKindsChange}
        label={t("vacation.export.absenceKinds._")}
        hint={t("vacation.export.absenceKinds.tooltip")}
      />
      <div className="flex items-center gap-2 self-end pb-2">
        <Switch
          id="vacation-export-only-with-entries"
          checked={onlyWithEntries}
          onCheckedChange={onOnlyWithEntriesChange}
        />
        <Label htmlFor="vacation-export-only-with-entries">
          {t("vacation.export.onlyWithEntries")}
        </Label>
      </div>
      <FavoritesMenu
        favorites={favorites.favorites}
        currentId={favorites.currentId}
        isModified={favorites.isModified}
        onSelect={favorites.select}
        onCreate={favorites.create}
        onRename={favorites.rename}
        onUpdate={favorites.update}
        onDelete={favorites.remove}
        label={t("favorites._")}
        showLabel
      />
      <ExportButton
        label={t("exportAsXls")}
        tooltip={t("vacation.export.excel.tooltip")}
        isPending={exporting}
        disabled={users.length === 0 && groups.length === 0}
        onClick={onExport}
      />
      <HintTooltip text={t("vacation.export.print.tooltip")}>
        {/* Wrapped while disabled, so the tooltip still shows (see ExportButton). */}
        <span tabIndex={canPrint ? undefined : 0}>
          <Button
            type="button"
            variant="ghost"
            size="sm"
            className="gap-1.5"
            disabled={!canPrint}
            onClick={() => window.print()}
          >
            <HugeiconsIcon icon={PrinterIcon} size={14} aria-hidden />
            {t("print")}
          </Button>
        </span>
      </HintTooltip>
    </div>
  );
}
