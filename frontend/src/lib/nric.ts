import type { VerificationFailureReason } from '@/api/types';

const FORMAT = /^[ST]\d{7}[A-Z]$/;
const WEIGHTS = [2, 7, 6, 5, 4, 3, 2];
const CHECK_LETTERS = 'JZIHGFEDCBA';

export function normalizeNric(value: string): string {
  return value.trim().toUpperCase();
}

export function isNricFormat(value: string): boolean {
  return FORMAT.test(normalizeNric(value));
}

export function maskNric(value: string): string {
  const nric = normalizeNric(value);
  return `${nric[0]}****${nric.slice(5)}`;
}

/** Mirrors the client-management `Nric.mismatchWith` rule: checksum first, then the birth-year prefix. */
export function nricMismatch(value: string, dateOfBirth: string): VerificationFailureReason | null {
  const nric = normalizeNric(value);
  const sum = WEIGHTS.reduce((acc, w, i) => acc + w * Number(nric[i + 1]), nric[0] === 'T' ? 4 : 0);
  if (CHECK_LETTERS[sum % 11] !== nric[8]) return 'NRIC_CHECKSUM_INVALID';

  const year = Number(dateOfBirth.slice(0, 4));
  if ((nric[0] === 'T') !== year >= 2000) return 'NRIC_BIRTH_YEAR_MISMATCH';
  const prefix = Number(nric.slice(1, 3));
  const yearMatches = year >= 1968 ? prefix === year % 100 : Number(nric[1]) <= 1;
  return yearMatches ? null : 'NRIC_BIRTH_YEAR_MISMATCH';
}
