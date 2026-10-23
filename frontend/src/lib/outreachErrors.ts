import { ApiError } from '../api/http';
export function outreachError(error: unknown) {
  if (!(error instanceof ApiError)) return 'Not confirmed. Check your connection and retry.';
  if (error.status === 403) return 'This area is not available to your role';
  if (error.status === 404) return error.code === 'client-not-found' ? 'Client not found' : 'Not found';
  if (error.status === 429)
    return `Try again ${error.retryAfterSeconds == null ? 'shortly' : `in ${error.retryAfterSeconds}s`}. You have logged a lot in the last minute.`;
  if (error.code === 'dependency-unavailable')
    return `Could not confirm access. Nothing was saved. Retry${error.retryAfterSeconds == null ? '' : ` in ${error.retryAfterSeconds}s`}.`;
  if (error.code === 'client-facts-unavailable') return 'Client data is unavailable or out of date. Retry after it refreshes.';
  if (error.isUncertain) return 'Not confirmed: retry with the same request.';
  if (error.code === 'stale-version') return 'Someone else changed this campaign. Reload before saving.';
  return error.detail ?? error.title;
}
