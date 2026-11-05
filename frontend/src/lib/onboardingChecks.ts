import type { ClientDocumentResponse, OnboardingCheckItem } from '../api/types';

/** Accept the service's { checks, summary } envelope and older/mock arrays. */
export function documentChecks(doc: Pick<ClientDocumentResponse, 'checkResults' | 'checkResultsJson'>): OnboardingCheckItem[] {
  if (Array.isArray(doc.checkResults)) return doc.checkResults;
  if (!doc.checkResultsJson) return [];
  try {
    const parsed = JSON.parse(doc.checkResultsJson);
    if (Array.isArray(parsed)) return parsed;
    return Array.isArray(parsed?.checks) ? parsed.checks : [];
  } catch {
    return [];
  }
}
