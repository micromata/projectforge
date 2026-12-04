"use client";

import { useTranslations } from "next-intl";
import { Checkbox } from "@/components/ui/checkbox";
import { FieldHint } from "@/components/shared/form/field-hint";
import type { LanesAndPlanesConfig } from "../lanes-and-planes-config";

/** The rules of the Lanes & Planes parameter: which employees are sent (staff number, Kost1, creditor account). */
export function LanesAndPlanesRules({
  config,
  update,
  onBlur,
  idPrefix,
}: {
  config: LanesAndPlanesConfig;
  update: (patch: Partial<LanesAndPlanesConfig>) => void;
  onBlur: () => void;
  /** Prefix of the ids of the checkboxes, for their labels. */
  idPrefix: string;
}) {
  const t = useTranslations("lanesAndPlanes.config");
  return (
    <div className="grid gap-2">
      {(
        [
          [
            "requireStaffNumber",
            t("requireStaffNumber._"),
            t("requireStaffNumber.tooltip"),
          ],
          ["requireKost1", t("requireKost1._"), t("requireKost1.tooltip")],
          [
            "requireCreditorAccount",
            t("requireCreditorAccount._"),
            t("requireCreditorAccount.tooltip"),
          ],
        ] as const
      ).map(([key, settingLabel, settingHint]) => (
        <div key={key} className="flex items-center gap-2">
          <Checkbox
            id={`${idPrefix}-${key}`}
            checked={config[key]}
            onCheckedChange={(checked) => {
              update({ [key]: checked === true });
              onBlur();
            }}
          />
          <label htmlFor={`${idPrefix}-${key}`} className="text-sm">
            {settingLabel}
          </label>
          <FieldHint hint={settingHint} label={settingLabel} />
        </div>
      ))}
    </div>
  );
}
