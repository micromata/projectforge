const WEBSITE = "https://projectforge.org";

/**
 * The user guide on the website in the user's language: the German docs live below `/de` (see
 * `site/_config.yml`), every other language gets the English guide.
 */
export function userGuideUrl(locale: string): string {
  return locale === "de"
    ? `${WEBSITE}/de/docs/userguide/`
    : `${WEBSITE}/docs/userguide/`;
}
