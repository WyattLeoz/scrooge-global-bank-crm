/**
 * Postal code formats by country, keyed by the lower-case country name. Client Management keeps the same map in
 * `RegionPolicy.POSTAL_CODE_FORMATS`; the deployment enables one country (Singapore today), and the backend's check
 * is the one that counts.
 */
const POSTAL_CODE_FORMATS: Record<string, { pattern: RegExp; description: string }> = {
  singapore: { pattern: /^\d{6}$/, description: 'six digits' },
  malaysia: { pattern: /^\d{5}$/, description: 'five digits' },
  indonesia: { pattern: /^\d{5}$/, description: 'five digits' },
  thailand: { pattern: /^\d{5}$/, description: 'five digits' },
  vietnam: { pattern: /^\d{6}$/, description: 'six digits' },
  philippines: { pattern: /^\d{4}$/, description: 'four digits' },
  australia: { pattern: /^\d{4}$/, description: 'four digits' },
};

/** Why a postal code doesn't fit its country's format, or null when it does or the country has no known format. */
export function postalCodeProblem(country: string, postalCode: string): string | null {
  const format = POSTAL_CODE_FORMATS[country.trim().toLowerCase()];
  if (!format || format.pattern.test(postalCode.trim())) return null;
  return `${country.trim()} postal codes are ${format.description}.`;
}
