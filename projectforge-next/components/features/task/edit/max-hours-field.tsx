"use client";

import { useTranslations } from "next-intl";
import { NumberField } from "@/components/shared/form/number-field";
import { useEntityData } from "@/components/shared/form/form-context";
import { useFieldLabels } from "@/components/shared/form/use-field-labels";
import { TASK_METADATA } from "@/lib/metadata/task.generated";
import { cn } from "@/lib/utils";
import type { TaskDetail } from "../types";

/**
 * The max hours box, plain: its warning is a row of its own ([MaxHoursWarning]), since under the narrow
 * four-digit box it would wrap into a tall column and push the "has priority" checkbox beside it down.
 */
export function MaxHoursField({ className }: { className?: string }) {
  const label = useFieldLabels(TASK_METADATA);
  return (
    <NumberField
      name="maxHours"
      label={label("maxHours")}
      maxDigits={4}
      className={className}
    />
  );
}

/**
 * Wicket's warning (`TaskEditForm`) beneath the max hours cell, only where it applies: an existing task
 * with order positions assigned to it or below it, whose ordered person days then win over the max hours
 * unless "max hours has priority" is set (`TaskTree.getPersonDays`). The flag is the server's
 * (`Task.maxHoursIgnoredDueToOrders`), read from the task the form was filled from.
 *
 * Placed in the third column, the one of the max hours cell, and pulled up against the grid's row gap,
 * so it reads as that cell's note.
 */
export function MaxHoursWarning({ className }: { className?: string }) {
  const t = useTranslations();
  const task = useEntityData<TaskDetail>();
  if (task?.maxHoursIgnoredDueToOrders !== true) return null;
  return (
    <p
      data-tone="warning"
      className={cn("-mt-2 text-xs text-warning md:col-start-3", className)}
    >
      {t("task.edit.maxHoursIngoredDueToAssignedOrders")}
    </p>
  );
}
