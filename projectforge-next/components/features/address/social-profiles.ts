/**
 * The social media profiles of an address (or a business card), as org.projectforge.business.address.SocialProfile
 * holds them: the network and the profile as typed — an url or a handle.
 */

export const SOCIAL_PROFILE_TYPES = [
  "LINKEDIN",
  "XING",
  "INSTAGRAM",
  "FACEBOOK",
  "X",
  "MASTODON",
  "BLUESKY",
  "GITHUB",
  "YOUTUBE",
  "TIKTOK",
  "OTHER",
] as const;

export type SocialProfileType = (typeof SOCIAL_PROFILE_TYPES)[number];

export interface SocialProfile {
  type: SocialProfileType;
  value: string | null;
}

/**
 * The i18n key of a network's name, spelled out: the generator only exports keys it finds literally.
 */
export function socialProfileTypeKey(type: SocialProfileType): string {
  switch (type) {
    case "LINKEDIN":
      return "address.socialProfile.type.linkedin";
    case "XING":
      return "address.socialProfile.type.xing";
    case "INSTAGRAM":
      return "address.socialProfile.type.instagram";
    case "FACEBOOK":
      return "address.socialProfile.type.facebook";
    case "X":
      return "address.socialProfile.type.x";
    case "MASTODON":
      return "address.socialProfile.type.mastodon";
    case "BLUESKY":
      return "address.socialProfile.type.bluesky";
    case "GITHUB":
      return "address.socialProfile.type.github";
    case "YOUTUBE":
      return "address.socialProfile.type.youtube";
    case "TIKTOK":
      return "address.socialProfile.type.tiktok";
    default:
      return "address.socialProfile.type.other";
  }
}

/** A stored network unknown to this client is shown as "other". */
export function toSocialProfileType(type: unknown): SocialProfileType {
  return (SOCIAL_PROFILE_TYPES as readonly unknown[]).includes(type)
    ? (type as SocialProfileType)
    : "OTHER";
}

const MAX_VALUE_LENGTH = 500;
const HANDLE = /^[\p{L}\p{N}._-]+$/u;
const MASTODON = /^@?([\p{L}\p{N}._-]+)@([A-Za-z0-9.-]+\.[A-Za-z]{2,})$/u;
const URL = /^https?:\/\/[^\s/$.?#]\S*$/i;
const SCHEMELESS_URL =
  /^(www\.)?[A-Za-z0-9-]+(\.[A-Za-z0-9-]+)*\.[A-Za-z]{2,}\/\S*$/;

/**
 * The link to a profile, the rule of SocialProfile.hrefOf: an http(s) url as it is, an url without scheme with
 * `https://`, a handle expanded by the network. Null for anything else — the value is free text, a `javascript:`
 * url must never become a link.
 */
export function socialProfileHref(
  type: SocialProfileType,
  value: string | null | undefined
): string | null {
  const str = value?.trim();
  if (!str || str.length > MAX_VALUE_LENGTH) return null;
  if (URL.test(str)) return str;
  if (SCHEMELESS_URL.test(str)) return `https://${str}`;
  if (type === "MASTODON") {
    const match = MASTODON.exec(str);
    return match ? `https://${match[2]}/@${match[1]}` : null;
  }
  const handle = str.startsWith("@") ? str.slice(1) : str;
  if (!HANDLE.test(handle)) return null;
  switch (type) {
    case "LINKEDIN":
      return `https://www.linkedin.com/in/${handle}`;
    case "XING":
      return `https://www.xing.com/profile/${handle}`;
    case "INSTAGRAM":
      return `https://www.instagram.com/${handle}`;
    case "FACEBOOK":
      return `https://www.facebook.com/${handle}`;
    case "X":
      return `https://x.com/${handle}`;
    case "BLUESKY":
      return `https://bsky.app/profile/${handle}`;
    case "GITHUB":
      return `https://github.com/${handle}`;
    case "YOUTUBE":
      return `https://www.youtube.com/@${handle}`;
    case "TIKTOK":
      return `https://www.tiktok.com/@${handle}`;
    default:
      return null;
  }
}

/** The profiles as a form holds them: every value a string, an unknown network "other". */
export function toFormSocialProfiles(
  profiles: readonly SocialProfile[] | null | undefined
): SocialProfile[] {
  return (profiles ?? []).map((profile) => ({
    type: toSocialProfileType(profile.type),
    value: profile.value ?? "",
  }));
}

/** The profiles with a value, trimmed. */
export function filledSocialProfiles(
  profiles: readonly SocialProfile[] | null | undefined
): SocialProfile[] {
  return (profiles ?? [])
    .map((profile) => ({
      type: toSocialProfileType(profile.type),
      value: profile.value?.trim() ?? "",
    }))
    .filter((profile) => profile.value !== "");
}

/**
 * The profiles as text, one per line (`linkedin: jane-doe`), as SocialProfile.toText writes them: the form the
 * text parser and the vCard import offer and compare them in.
 */
export function socialProfilesToText(
  profiles: readonly SocialProfile[] | null | undefined
): string {
  const seen = new Set<string>();
  return filledSocialProfiles(profiles)
    .filter((profile) => {
      const key = sameProfileKey(profile);
      return !seen.has(key) && seen.add(key);
    })
    .map((profile) => `${profile.type.toLowerCase()}: ${profile.value}`)
    .join("\n");
}

/**
 * Identifies a profile regardless of its spelling, as SocialProfile.sameKey does: the network and its link (without
 * scheme, `www.` and a trailing slash), or the value if it has no link. `jane-doe` and its LinkedIn url are one.
 */
export function sameProfileKey(profile: SocialProfile): string {
  const href = socialProfileHref(profile.type, profile.value);
  const id = href
    ? href
        .toLowerCase()
        .replace(/^https?:\/\//, "")
        .replace(/^www\./, "")
        .replace(/\/+$/, "")
    : (profile.value?.trim().toLowerCase() ?? "");
  return `${profile.type}|${id}`;
}
