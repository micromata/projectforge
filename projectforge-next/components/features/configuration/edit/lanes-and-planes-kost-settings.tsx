"use client";

import { useTranslations } from "next-intl";
import { Input } from "@/components/ui/input";
import {
  splitCostObjectNames,
  type LanesAndPlanesConfig,
} from "../lanes-and-planes-config";
import { KostNumbersPicker } from "./kost-numbers-picker";
import { LanesAndPlanesRows } from "./lanes-and-planes-rows";
import { ListOrTextSetting } from "./list-or-text-setting";

/**
 * The cost settings of the Lanes & Planes parameter: the general Kost1 and Kost2, the patterns of the bookable
 * Kost2 and the names already existing in Lanes & Planes, each as list or text.
 */
export function LanesAndPlanesKostSettings({
  config,
  update,
  hasError,
  onBlur,
}: {
  config: LanesAndPlanesConfig;
  update: (patch: Partial<LanesAndPlanesConfig>) => void;
  /** The backend reported an error about the setting of this label. */
  hasError: (settingLabel: string) => boolean;
  onBlur: () => void;
}) {
  const t = useTranslations("lanesAndPlanes.config");
  return (
    <>
      <ListOrTextSetting
        label={t("generalKost1._")}
        hint={t("generalKost1.tooltip")}
        invalid={hasError(t("generalKost1._"))}
        entries={config.generalKost1}
        placeholder="1.900.01.00"
        onChange={(generalKost1) => update({ generalKost1 })}
        onBlur={onBlur}
        list={
          <KostNumbersPicker
            kind="cost1"
            value={config.generalKost1}
            ariaLabel={t("generalKost1._")}
            onChange={(generalKost1) => {
              update({ generalKost1 });
              onBlur();
            }}
          />
        }
      />
      <ListOrTextSetting
        label={t("generalKost2._")}
        hint={t("generalKost2.tooltip")}
        invalid={hasError(t("generalKost2._"))}
        entries={config.generalKost2}
        placeholder="5.900.10.01"
        onChange={(generalKost2) => update({ generalKost2 })}
        onBlur={onBlur}
        list={
          <KostNumbersPicker
            kind="cost2"
            value={config.generalKost2}
            ariaLabel={t("generalKost2._")}
            onChange={(generalKost2) => {
              update({ generalKost2 });
              onBlur();
            }}
          />
        }
      />
      <ListOrTextSetting
        label={t("kost2Patterns._")}
        hint={t("kost2Patterns.tooltip")}
        invalid={hasError(t("kost2Patterns._"))}
        entries={config.kost2Patterns}
        placeholder="5.*.02"
        onChange={(kost2Patterns) => update({ kost2Patterns })}
        onBlur={onBlur}
        list={
          <LanesAndPlanesRows<string>
            rows={config.kost2Patterns}
            empty=""
            onChange={(kost2Patterns) => update({ kost2Patterns })}
            ariaLabel={t("kost2Patterns._")}
            renderInput={(value, set, ariaLabel) => (
              <Input
                value={value}
                placeholder="5.*.02"
                aria-label={ariaLabel}
                onChange={(e) => set(e.target.value)}
                onBlur={onBlur}
              />
            )}
          />
        }
      />
      <ListOrTextSetting
        label={t("existingCostObjects._")}
        hint={t("existingCostObjects.tooltip")}
        invalid={hasError(t("existingCostObjects._"))}
        entries={config.existingCostObjects}
        placeholder="50123401 Project - Travel costs"
        split={splitCostObjectNames}
        textHint={t("existingCostObjects.textHint")}
        onChange={(existingCostObjects) => update({ existingCostObjects })}
        onBlur={onBlur}
        list={
          <LanesAndPlanesRows<string>
            rows={config.existingCostObjects}
            empty=""
            onChange={(existingCostObjects) => update({ existingCostObjects })}
            ariaLabel={t("existingCostObjects._")}
            renderInput={(value, set, ariaLabel) => (
              <Input
                value={value}
                placeholder="50123401 Project - Travel costs"
                aria-label={ariaLabel}
                onChange={(e) => set(e.target.value)}
                onBlur={onBlur}
              />
            )}
          />
        }
      />
    </>
  );
}
