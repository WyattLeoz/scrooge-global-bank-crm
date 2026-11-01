import { CATEGORY_LABEL, type RequestCategory, type SimilarCases } from '../api/clientRequests';

const PLURAL: Record<RequestCategory, string> = {
  PERSONAL_DETAILS_CHANGE: 'personal details changes',
  TRANSACTION_DISPUTE: 'transaction disputes',
  GENERAL_ENQUIRY: 'general enquiries',
};

/** "under an hour", "5 hours", "about 2 days". */
export function tookLabel(hours: number) {
  if (hours < 1) return 'under an hour';
  if (hours < 24) return `${hours} ${hours === 1 ? 'hour' : 'hours'}`;
  const days = Math.round(hours / 24);
  return `about ${days} ${days === 1 ? 'day' : 'days'}`;
}

/** "You closed 3 transaction disputes in the last year: 2 completed, 1 rejected. Completed ones took about 2 days." */
export function similarSummary(similar: SimilarCases, category: RequestCategory) {
  const closed = similar.completed + similar.rejected;
  if (closed === 0) return `You haven't closed any ${PLURAL[category]} in the last year.`;
  const what = closed === 1 ? CATEGORY_LABEL[category].toLowerCase() : PLURAL[category];
  let text = `You closed ${closed} ${what} in the last year: ${similar.completed} completed, ${similar.rejected} rejected.`;
  if (similar.typicalHours != null) text += ` Completed ones took ${tookLabel(similar.typicalHours)}.`;
  return text;
}

/** One line per checklist item on the completed cases: how often it was received, and how often it wasn't needed. */
export function checklistHints(similar: SimilarCases) {
  return similar.checklist
    .filter((item) => item.of > 0)
    .map((item) => {
      const parts = [];
      if (item.received > 0)
        parts.push(item.received === item.of ? `received on all ${item.of}` : `received on ${item.received} of ${item.of}`);
      if (item.notApplicable > 0) parts.push(`not needed on ${item.notApplicable} of ${item.of}`);
      return `${item.label}: ${parts.length ? parts.join(', ') : `never marked on ${item.of}`}`;
    });
}
