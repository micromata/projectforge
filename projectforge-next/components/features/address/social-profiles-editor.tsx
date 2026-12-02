"use client";

import { useTranslations } from "next-intl";
import { HugeiconsIcon } from "@hugeicons/react";
import { Delete02Icon, PlusSignIcon } from "@hugeicons/core-free-icons";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from "@/components/ui/select";
import {
  SOCIAL_PROFILE_TYPES,
  socialProfileTypeKey,
  type SocialProfile,
  type SocialProfileType,
} from "./social-profiles";

const MAX_ENTRIES = 20;
const MAX_VALUE_LENGTH = 500;

/**
 * The social media profiles of an address or a business card: one row per profile with the network and the
 * profile (url or user name), rows added and removed. A new row is LinkedIn, the network asked for most.
 */
export function SocialProfilesEditor({
  id,
  labelId,
  value,
  onChange,
  onBlur,
  disabled,
}: {
  /** The id of the value input of the first row, for the label of the field. */
  id?: string;
  labelId?: string;
  value: readonly SocialProfile[];
  onChange: (profiles: SocialProfile[]) => void;
  onBlur?: () => void;
  disabled?: boolean;
}) {
  const t = useTranslations();
  const change = (index: number, profile: SocialProfile | null) => {
    const next = value.filter((_, i) => i !== index);
    if (profile) next.splice(index, 0, profile);
    onChange(next);
  };

  return (
    <div className="flex flex-col gap-2" data-testid="social-profiles">
      {value.map((profile, index) => (
        // The rows have no id of their own; a row removed in the middle re-renders the ones below.
        <div key={index} className="flex items-center gap-2">
          <Select
            value={profile.type}
            disabled={disabled}
            onValueChange={(type) =>
              change(index, { ...profile, type: type as SocialProfileType })
            }
          >
            <SelectTrigger
              className="w-36 shrink-0"
              aria-label={t("address.socialProfile.network")}
            >
              <SelectValue />
            </SelectTrigger>
            <SelectContent>
              {SOCIAL_PROFILE_TYPES.map((type) => (
                <SelectItem key={type} value={type}>
                  {t(socialProfileTypeKey(type))}
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
          <Input
            id={index === 0 ? id : undefined}
            aria-labelledby={index === 0 ? labelId : undefined}
            aria-label={
              index === 0 ? undefined : t("address.socialProfile.profile")
            }
            className="min-w-0 flex-1"
            value={profile.value ?? ""}
            maxLength={MAX_VALUE_LENGTH}
            placeholder={t("address.socialProfile.placeholder")}
            disabled={disabled}
            onChange={(event) =>
              change(index, { ...profile, value: event.target.value })
            }
            onBlur={onBlur}
          />
          <Button
            type="button"
            variant="ghost"
            size="icon"
            className="size-8 shrink-0"
            disabled={disabled}
            aria-label={t("address.socialProfile.remove")}
            onClick={() => change(index, null)}
          >
            <HugeiconsIcon icon={Delete02Icon} />
          </Button>
        </div>
      ))}
      {!disabled && value.length < MAX_ENTRIES && (
        <Button
          type="button"
          variant="outline"
          size="sm"
          className="self-start"
          onClick={() => onChange([...value, { type: "LINKEDIN", value: "" }])}
        >
          <HugeiconsIcon icon={PlusSignIcon} />
          {t("address.socialProfile.add")}
        </Button>
      )}
    </div>
  );
}
