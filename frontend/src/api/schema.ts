// Readable aliases over the generated contract schemas. The generated file is a type-only
// dependency regenerated from services/client-management/openapi/client-management-v1.json; never
// hand-write or edit it. Handwritten wrappers and UI code depend on these names.
//
// The published contract omits `required` on most response schemas, so response fields are surfaced
// as the fully-populated shape the service actually returns. Genuinely optional fields (for example
// a nullable source-updated timestamp or an omitted correlation id) stay optional.

import type { components } from './generated/client-management';

export type Schemas = components['schemas'];

export type ClientResponse = Omit<Required<Schemas['ClientResponse']>, 'verifiedProfileVersion'> & {
  verifiedProfileVersion?: number | null;
};
export type CreateClientRequest = Schemas['CreateClientRequest'];
export type UpdateClientRequest = Schemas['UpdateClientRequest'];
export type SubmitVerificationReviewRequest = Schemas['SubmitVerificationReviewRequest'];
export type VerificationReviewResponse = Required<Schemas['VerificationReviewResponse']>;
export interface VerificationReviewPageResponse {
  items: VerificationReviewResponse[];
  page: PageMetadata;
}

export type PageMetadata = Required<Schemas['PageMetadata']>;
export interface ClientPageResponse {
  items: ClientResponse[];
  page: PageMetadata;
}

export type ClientActivityResponse = Omit<Required<Schemas['ClientActivityResponse']>, 'correlationId'> & { correlationId?: string };
export interface ClientActivityPageResponse {
  items: ClientActivityResponse[];
  page: PageMetadata;
}

export type ClientNoteResponse = Schemas['ClientNoteResponse'];
export type ClientNoteKind = NonNullable<ClientNoteResponse['kind']>;
export interface ClientNoteListResponse {
  items: ClientNoteResponse[];
}
export type AddClientNoteRequest = Schemas['AddClientNoteRequest'];
export type UpdateClientNoteRequest = Schemas['UpdateClientNoteRequest'];
export type NoteReminderResponse = Schemas['NoteReminderResponse'];
export type ReminderStateResponse = Schemas['ReminderStateResponse'];
export interface ReminderListResponse {
  notes: NoteReminderResponse[];
  states: ReminderStateResponse[];
}
export type SetReminderStateRequest = Schemas['SetReminderStateRequest'];

export type AccountResponse = Required<Schemas['AccountResponse']>;
export type CreateAccountRequest = Schemas['CreateAccountRequest'];
export interface AccountPageResponse {
  items: AccountResponse[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

export type TransactionResponse = Required<Schemas['TransactionResponse']>;
export type TransactionPageMetadata = Required<Schemas['TransactionPageMetadata']>;
export interface TransactionPageResponse {
  items: TransactionResponse[];
  page: TransactionPageMetadata;
}

export type AcquireReservationRequest = Schemas['AcquireReservationRequest'];
export type ReleaseReservationRequest = Schemas['ReleaseReservationRequest'];
export type ReservationResponse = Required<Schemas['ReservationResponse']>;
export type ClientEligibilityCheckRequest = Schemas['ClientEligibilityCheckRequest'];
export type ClientEligibilityCheckResponse = Required<Schemas['ClientEligibilityCheckResponse']>;
export type ClientAccessDecisionRequest = Schemas['ClientAccessDecisionRequest'];
export type ClientAccessDecisionResponse = Required<Schemas['ClientAccessDecisionResponse']>;
export type ImportCursorResetRequest = Schemas['ImportCursorResetRequest'];
export type Problem = Schemas['Problem'];

export type TransactionType = TransactionResponse['type'];
export type TransactionStatus = TransactionResponse['status'];
export type ClientLifecycle = ClientResponse['lifecycle'];
export type VerificationStatus = ClientResponse['verificationStatus'];
export type ClientAccessAction = ClientAccessDecisionRequest['action'];
