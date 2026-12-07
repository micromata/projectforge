"use client";

import type { ReactNode } from "react";
import {
  FieldShell,
  useFieldIds,
  type FieldIds,
} from "@/components/shared/form/field-shell";

/** A labelled field of the dialog with the backend's messages for it. */
export function ApiKeyDialogField({
  name,
  label,
  hint,
  errors,
  required,
  children,
}: {
  name: string;
  label: string;
  hint?: string;
  errors: string[];
  required?: boolean;
  children: (ids: FieldIds) => ReactNode;
}) {
  const ids = useFieldIds();
  return (
    <FieldShell
      name={name}
      label={label}
      hint={hint}
      required={required}
      invalid={errors.length > 0}
      errors={errors}
      ids={ids}
    >
      {children(ids)}
    </FieldShell>
  );
}
