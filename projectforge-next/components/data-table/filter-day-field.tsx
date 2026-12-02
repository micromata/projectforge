"use client";

import { DateInput } from "@/components/shared/date-input";
import type { MagicFilterEntryValue } from "@/lib/rs/types";
import type { FilterInputProps } from "./filter-field-inputs";

/**
 * A DAY filter (org.projectforge.ui.filter.UIFilterElement with FilterType.DAY): one single day, `yyyy-MM-dd` in
 * `value.value` — for a question asked of a day rather than of a period, such as the Stichtag of the order book.
 * No second bound and no period stepper: a period means nothing there.
 */
export function DayField({
  value,
  onChange,
  label,
  onSubmit,
}: FilterInputProps) {
  const toValue = (iso: string | null): MagicFilterEntryValue | undefined =>
    iso ? { value: iso } : undefined;
  return (
    <div className="space-y-1">
      <p className="text-xs font-medium">{label}</p>
      <DateInput
        // Not focused on open: focusing a [DateInput] opens its calendar over the popover's buttons (see RangeField).
        autoFocus={false}
        aria-label={label}
        value={value?.value}
        onChange={(iso) => onChange(toValue(iso))}
        onSubmit={(iso) => onSubmit?.(toValue(iso))}
      />
    </div>
  );
}
