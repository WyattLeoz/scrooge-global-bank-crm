import { test } from 'node:test';
import assert from 'node:assert/strict';
import { ApiError } from '../src/api/http.ts';
import { outreachError } from '../src/lib/outreachErrors.ts';

test('facts unavailability explains refresh while retaining conservative uncertain-write retries', () => {
  const error = new ApiError({ status: 503, code: 'client-facts-unavailable', retryAfterSeconds: 5 });
  assert.equal(outreachError(error), 'Client data is unavailable or out of date. Retry after it refreshes.');
  // An earlier request may have committed before its response was lost. Keep the shared policy.
  assert.equal(error.isUncertain, true);
  assert.equal(outreachError(new ApiError({ status: 503 })), 'Not confirmed: retry with the same request.');
});
