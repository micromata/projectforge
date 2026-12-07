"use client";

import { useTranslations } from "next-intl";
import { ConflictNotice } from "@/components/shared/absence-chart/conflict-notice";
import { Alert, AlertDescription } from "@/components/ui/alert";
import { usePeriodClamp } from "@/components/shared/form/use-period-clamp";
import { useVacationStats } from "./use-vacation-stats";

/**
 * Above the form: the warning of a day without any replacement on duty (`vacation.conflict.info`), and the hint of a
 * half day on a day that isn't a full working day (the server ignores that flag), as they follow the form. Also keeps
 * the period a period (see usePeriodClamp), being rendered exactly once per form.
 */
export function VacationConflictNotice() {
  const t = useTranslations();
  usePeriodClamp();
  const stats = useVacationStats();
  const halfDayHints = [
    stats?.halfDayBeginIgnored === true && t("vacation.halfDayIgnoredBegin"),
    stats?.halfDayEndIgnored === true && t("vacation.halfDayIgnoredEnd"),
  ].filter((hint): hint is string => !!hint);
  return (
    <>
      <ConflictNotice
        conflict={stats?.conflict}
        message={t("vacation.conflict.info")}
      />
      {halfDayHints.length > 0 && (
        <Alert
          className="mx-6 mt-4 w-auto"
          data-testid="vacation-half-day-hint"
        >
          <AlertDescription>
            {halfDayHints.map((hint) => (
              <p key={hint}>{hint}</p>
            ))}
          </AlertDescription>
        </Alert>
      )}
    </>
  );
}
