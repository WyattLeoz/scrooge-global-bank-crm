import { ApiError } from '@/api/http';

/** Safe, user-facing explanation for a failed request. Never echoes raw server internals. */
export function describeError(error: unknown): { title: string; message: string; correlationId?: string } {
  if (!(error instanceof ApiError)) {
    return { title: 'Something went wrong', message: error instanceof Error ? error.message : 'Try again.' };
  }
  const correlationId = error.correlationId;
  const detail = error.detail;
  switch (error.status) {
    case 0:
      return {
        title: error.code === 'request-aborted' ? 'Request cancelled' : 'Service unreachable',
        message: detail ?? 'Check your connection and retry.',
        correlationId,
      };
    case 400:
      return {
        // Only claim highlighting when the service named the fields; otherwise the detail must carry it.
        title: error.code === 'validation-error' && error.fieldErrors.length > 0 ? 'Check the highlighted fields' : 'Request not accepted',
        message: detail ?? 'Some details were not accepted. Review and try again.',
        correlationId,
      };
    case 401:
      return { title: 'Session ended', message: detail ?? 'Sign in again to continue.', correlationId };
    case 403:
      return {
        title: error.code === 'session-not-authorized' ? 'Session not authorized' : 'Not permitted',
        message: detail ?? 'Your role or account state does not allow this action.',
        correlationId,
      };
    case 404:
      return {
        title: 'Record unavailable',
        message: detail ?? 'This record is unavailable or you do not have access to it.',
        correlationId,
      };
    case 409:
      return {
        title: conflictTitles[error.code ?? ''] ?? 'Action conflicts with current state',
        message: detail ?? 'Reload and try again.',
        correlationId,
      };
    case 429:
      return { title: 'Too many requests', message: detail ?? 'Slow down and retry shortly.', correlationId };
    case 503:
      return {
        title: error.code === 'VERIFICATION_SERVICE_UNAVAILABLE' ? 'Email verification unavailable' : 'Dependent service unavailable',
        message:
          detail ?? 'A required service did not respond. We could not confirm the outcome; your input is preserved so you can retry.',
        correlationId,
      };
    default:
      return {
        title: 'Unexpected failure',
        message: 'The request failed unexpectedly. Retry, or contact support with the reference below.',
        correlationId,
      };
  }
}

const conflictTitles: Record<string, string> = {
  'stale-version': 'Profile changed since you loaded it',
  'resource-conflict': 'Conflicting record',
  'ineligible-transfer-target': 'That Agent cannot receive clients',
  'dependent-transactions': 'Account has transaction references',
  'idempotency-conflict': 'Request key already used',
  'client-lifecycle-conflict': 'Client state changed',
  'duplicate-contact': 'Email or phone already in use',
  'reservation-conflict': 'Reservation already held',
  'evidence-required': 'Approved evidence is required',
  'evidence-stale': 'Evidence is out of date',
  USER_STATUS_CONFLICT: 'User state changed',
  USER_NOT_PENDING: 'Invitation no longer pending',
  EMAIL_UNAVAILABLE: 'Email unavailable',
  RESET_CODE_INVALID: 'Reset code invalid',
  ONBOARDING_INCOMPLETE: 'Onboarding incomplete',
  CLIENT_ASSIGNMENTS_REMAIN: 'Client assignments remain',
};

export function fieldErrorMap(error: unknown): Record<string, string> {
  if (!(error instanceof ApiError)) return {};
  return Object.fromEntries(error.fieldErrors.map((e) => [e.field, e.message]));
}

export function isCode(error: unknown, code: string) {
  return error instanceof ApiError && error.code === code;
}
