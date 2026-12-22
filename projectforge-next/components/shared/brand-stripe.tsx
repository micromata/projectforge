/**
 * The Micromata brand stripe: eight equal segments, each brand colour light then dark.
 */
export function BrandStripe() {
  return (
    <div
      className="h-[3.5px] w-full shrink-0"
      style={{
        background:
          "linear-gradient(90deg, var(--brand-teal) 0 12.5%, var(--brand-teal-dark) 12.5% 25%, var(--brand-pink) 25% 37.5%, var(--brand-pink-dark) 37.5% 50%, var(--brand-yellow) 50% 62.5%, var(--brand-yellow-dark) 62.5% 75%, var(--brand-green) 75% 87.5%, var(--brand-green-dark) 87.5% 100%)",
      }}
    />
  );
}
