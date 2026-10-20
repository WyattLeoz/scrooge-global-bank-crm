import { request } from './http';
import { operationPath, operationById } from './operations';
import type {
  ClientPageResponse,
  ClientResponse,
  ClientActivityPageResponse,
  CreateClientRequest,
  SubmitVerificationReviewRequest,
  VerificationReviewResponse,
  VerificationReviewPageResponse,
  UpdateClientRequest,
} from './schema';

export interface ClientListQuery {
  search?: string;
  lifecycle?: 'INACTIVE' | 'ACTIVE';
  verificationStatus?: 'UNVERIFIED' | 'APPROVED';
  page: number;
  size: number;
}

function clientPath(
  operationId: 'getClient' | 'updateClient' | 'deleteClient' | 'getClientActivity' | 'submitVerificationReview' | 'listVerificationReviews',
  clientId: string,
) {
  return operationPath(operationById(operationId), { clientId });
}

/** Readable wrappers for the public Client operations. One wrapper per canonical operation. */
export const clientManagement = {
  list: (query: ClientListQuery) => request<ClientPageResponse>(operationById('listClients').path, { query: { ...query } }),

  get: (clientId: string) => request<ClientResponse>(clientPath('getClient', clientId)),

  create: (body: CreateClientRequest) =>
    request<ClientResponse>(operationById('createClient').path, { method: 'POST', body, userInitiated: true }),

  update: (clientId: string, body: Omit<UpdateClientRequest, 'recordVersion'>, recordVersion: number) =>
    request<ClientResponse>(clientPath('updateClient', clientId), {
      method: 'PUT',
      body: { ...body, recordVersion } satisfies UpdateClientRequest,
      userInitiated: true,
    }),

  remove: (clientId: string) => request<void>(clientPath('deleteClient', clientId), { method: 'DELETE', userInitiated: true }),

  activity: (clientId: string, page: number, size: number) =>
    request<ClientActivityPageResponse>(clientPath('getClientActivity', clientId), { query: { page, size } }),

  reviews: (clientId: string, page: number, size: number) =>
    request<VerificationReviewPageResponse>(clientPath('listVerificationReviews', clientId), { query: { page, size } }),

  submitReview: (clientId: string, body: SubmitVerificationReviewRequest, idempotencyKey: string) =>
    request<VerificationReviewResponse>(clientPath('submitVerificationReview', clientId), {
      method: 'POST',
      body,
      idempotencyKey,
      userInitiated: true,
    }),
};
