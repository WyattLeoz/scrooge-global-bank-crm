import type { ClientResponse, SubmitVerificationReviewRequest, VerificationReviewResponse } from '@/api/schema';

export interface ReviewForm {
  reviewMethod: '' | SubmitVerificationReviewRequest['reviewMethod'];
  evidenceReference: string;
  result: '' | SubmitVerificationReviewRequest['result'];
  reasonCode: '' | SubmitVerificationReviewRequest['reasonCode'];
  identityEvidenceReviewed: boolean;
  nameMatches: boolean;
  dateOfBirthMatches: boolean;
  attested: boolean;
}

export function emptyReview(): ReviewForm {
  return {
    reviewMethod: '',
    evidenceReference: '',
    result: '',
    reasonCode: '',
    identityEvidenceReviewed: false,
    nameMatches: false,
    dateOfBirthMatches: false,
    attested: false,
  };
}

/** The server enforces these rules too; this prevents accidental attestation in the form. */
export function reviewRequest(form: ReviewForm, profileVersion: number): SubmitVerificationReviewRequest | null {
  const evidenceReference = form.evidenceReference.trim();
  if (!form.reviewMethod || !form.result || !form.attested || !/^[A-Za-z0-9_.:-]{1,120}$/.test(evidenceReference)) return null;
  const allMatched = form.identityEvidenceReviewed && form.nameMatches && form.dateOfBirthMatches;
  if (form.result === 'PASSED' && !allMatched) return null;
  if (form.result === 'FAILED' && (allMatched || !form.reasonCode || form.reasonCode === 'MANUAL_REVIEW_PASSED')) return null;
  return {
    ...form,
    profileVersion,
    evidenceReference,
    reviewMethod: form.reviewMethod,
    result: form.result,
    reasonCode: form.result === 'PASSED' ? 'MANUAL_REVIEW_PASSED' : form.reasonCode || 'REVIEW_INCOMPLETE',
  };
}

export function reviewApplies(client: ClientResponse, review: VerificationReviewResponse): boolean {
  if (client.verificationStatus === 'APPROVED') {
    return review.result === 'PASSED' && client.verifiedProfileVersion != null && review.profileVersion === client.verifiedProfileVersion;
  }
  return review.profileVersion === client.recordVersion;
}

export const REVIEW_METHODS = [
  { value: 'IN_PERSON', label: 'In-person identity check' },
  { value: 'EXISTING_REVIEW_RECORD', label: 'Existing completed review record' },
];

export const FAILURE_REASONS = [
  { value: 'IDENTITY_MISMATCH', label: 'Identity details do not match' },
  { value: 'INSUFFICIENT_EVIDENCE', label: 'Insufficient evidence' },
  { value: 'REVIEW_INCOMPLETE', label: 'Review incomplete' },
];

export function reasonLabel(code: VerificationReviewResponse['reasonCode']): string {
  return code === 'MANUAL_REVIEW_PASSED'
    ? 'Manual review passed'
    : (FAILURE_REASONS.find((reason) => reason.value === code)?.label ?? code);
}

/** The recorded outcome, never inferred from the reason or the findings. */
export function resultLabel(result: VerificationReviewResponse['result']): string {
  if (result === 'FAILED') return 'Failed';
  if (result === 'PASSED') return 'Passed';
  return 'Result not recorded';
}
