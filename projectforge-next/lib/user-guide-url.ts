const WEBSITE = "https://projectforge.org";

/** The website's docs in the user's language: the German ones live below `/de` (see `site/_config.yml`). */
function docsUrl(locale: string, doc: string, anchor?: string): string {
  const prefix = locale === "de" ? "/de" : "";
  return `${WEBSITE}${prefix}/docs/${doc}/${anchor ? `#${anchor}` : ""}`;
}

/**
 * The user guide on the website in the user's language, optionally at a chapter (its anchor, the same in both
 * languages); every language other than German gets the English guide.
 */
export function userGuideUrl(locale: string, anchor?: string): string {
  return docsUrl(locale, "userguide", anchor);
}

/** The quick start on the website (set-up of users, groups and the first project), in the user's language. */
export function quickStartUrl(locale: string, anchor?: string): string {
  return docsUrl(locale, "quickstart", anchor);
}
