"use client";

import { useTranslations } from "next-intl";
import {
  FieldShell,
  useFieldIds,
  type FieldMetaState,
} from "@/components/shared/form/field-shell";
import { useEntityEditForm } from "@/components/shared/form/form-context";
import { useFieldErrors } from "@/components/shared/form/use-field-errors";
import { SocialProfilesEditor } from "./social-profiles-editor";
import type { SocialProfile } from "./social-profiles";

/**
 * The social media profiles (LinkedIn, XING, Instagram …) of the form's entity, the value `socialProfiles`: of an
 * address and of a business card. See SocialProfilesEditor.
 */
export function SocialProfilesField({ className }: { className?: string }) {
  const t = useTranslations();
  const form = useEntityEditForm();
  const fieldErrors = useFieldErrors();
  const ids = useFieldIds();
  const label = t("address.socialProfiles");

  return (
    <form.Field name={"socialProfiles" as never}>
      {/* eslint-disable-next-line @typescript-eslint/no-explicit-any */}
      {(field: any) => {
        const meta = field.state.meta as FieldMetaState;
        const invalid = meta.isTouched && !meta.isValid;
        return (
          <FieldShell
            name="socialProfiles"
            label={label}
            // The field has a section of its own (address form, business card), whose heading names it.
            hideLabel
            invalid={invalid}
            errors={fieldErrors(meta, label)}
            className={className}
            ids={ids}
          >
            <SocialProfilesEditor
              id={ids.controlId}
              labelId={ids.labelId}
              value={(field.state.value as SocialProfile[] | null) ?? []}
              onChange={(profiles) => field.handleChange(profiles)}
              onBlur={() => field.handleBlur()}
            />
          </FieldShell>
        );
      }}
    </form.Field>
  );
}
