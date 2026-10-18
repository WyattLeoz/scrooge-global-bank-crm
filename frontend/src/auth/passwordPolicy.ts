// Mirrors the Cognito pool password policy (terraform/modules/cognito). Cognito
// still enforces it; this only tells people the rules before they submit.
export const PASSWORD_RULES = [
  { id: 'length', label: 'At least 12 characters', test: (value: string) => value.length >= 12 },
  { id: 'upper', label: 'An uppercase letter (A–Z)', test: (value: string) => /[A-Z]/.test(value) },
  { id: 'lower', label: 'A lowercase letter (a–z)', test: (value: string) => /[a-z]/.test(value) },
  { id: 'number', label: 'A number (0–9)', test: (value: string) => /[0-9]/.test(value) },
  {
    id: 'symbol',
    label: 'A symbol, such as ! @ # $ % ^ & * -',
    test: (value: string) => /[\^$*.[\]{}()?"!@#%&/\\,><':;|_~`=+-]/.test(value),
  },
  { id: 'spaces', label: 'No spaces at the start or end', test: (value: string) => value === value.trim() },
] as const;

export function passwordProblems(value: string) {
  return PASSWORD_RULES.filter((rule) => !rule.test(value));
}

export function meetsPasswordPolicy(value: string) {
  return passwordProblems(value).length === 0;
}
