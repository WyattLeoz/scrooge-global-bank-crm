/**
 * Singapore NRIC/FIN rules, the same as Client Management's `Nric`: normalised by removing spaces and
 * upper-casing; S, T, F, G or M, seven digits and a check letter. The check letter is the de-facto algorithm
 * (SAP note 2572734): digits weighted 2, 7, 6, 5, 4, 3, 2; add 4 for T or G and 3 for M; the remainder of
 * dividing by 11 picks the letter from the prefix's table. The leading digits are not checked against the
 * birth year, which they follow only for citizens registered at birth from 1968.
 */
const FORMAT = /^[STFGM]\d{7}[A-Z]$/;
const WEIGHTS = [2, 7, 6, 5, 4, 3, 2];
const LETTERS: Record<string, string> = {
  S: 'JZIHGFEDCBA',
  T: 'JZIHGFEDCBA',
  F: 'XWUTRQPNMLK',
  G: 'XWUTRQPNMLK',
  M: 'XWUTRQPNJLK',
};
const OFFSET: Record<string, number> = { T: 4, G: 4, M: 3 };

export function normalizeNric(value: string): string {
  return value.replace(/\s+/g, '').toUpperCase();
}

/** The check letter for a well-formed prefix and seven digits. */
export function nricCheckLetter(nric: string): string {
  const prefix = nric[0];
  const sum = WEIGHTS.reduce((acc, w, i) => acc + w * Number(nric[i + 1]), OFFSET[prefix] ?? 0);
  return LETTERS[prefix][sum % 11];
}

/** Why the value is not a valid NRIC/FIN, or null when it is. Never repeats the value. */
export function nricProblem(value: string): string | null {
  const nric = normalizeNric(value);
  if (!nric) return 'Enter the client’s NRIC or FIN.';
  if (!FORMAT.test(nric)) return 'Enter S, T, F, G or M, then seven digits and a letter.';
  if (nricCheckLetter(nric) !== nric[8]) return 'The check letter does not match. Check each character.';
  return null;
}

export function isValidNric(value: string): boolean {
  return nricProblem(value) === null;
}

/** `*****567A`: the last three digits and the check letter, as the API returns it. */
export function maskNric(value: string): string {
  return `*****${normalizeNric(value).slice(5)}`;
}
