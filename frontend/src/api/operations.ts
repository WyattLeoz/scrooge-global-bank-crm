// Canonical coverage manifest for the public Client Management operations.
//
// The service publishes public `/api/v1` operations for staff workflows over clients, accounts and
// read-only transactions. Its `/internal/v1` operations are service-to-service machine calls and are
// never reachable from the browser application, so they are deliberately not represented here. This
// manifest is the single source of truth the coverage tests assert against.

export type HttpMethod = 'GET' | 'POST' | 'PUT' | 'DELETE';

export interface OperationSpec {
  operationId: string;
  method: HttpMethod;
  /** Path relative to the `/api` base, e.g. `/v1/clients` — never includes `/api`. */
  path: string;
  /** The named wrapper in `src/api/*` that issues this operation. */
  wrapper: string;
}

export const OPERATIONS: readonly OperationSpec[] = [
  {
    operationId: 'listClients',
    method: 'GET',
    path: '/v1/clients',
    wrapper: 'clientManagement.list',
  },
  {
    operationId: 'createClient',
    method: 'POST',
    path: '/v1/clients',
    wrapper: 'clientManagement.create',
  },
  {
    operationId: 'getClient',
    method: 'GET',
    path: '/v1/clients/{clientId}',
    wrapper: 'clientManagement.get',
  },
  {
    operationId: 'updateClient',
    method: 'PUT',
    path: '/v1/clients/{clientId}',
    wrapper: 'clientManagement.update',
  },
  {
    operationId: 'deleteClient',
    method: 'DELETE',
    path: '/v1/clients/{clientId}',
    wrapper: 'clientManagement.remove',
  },
  {
    operationId: 'getClientActivity',
    method: 'GET',
    path: '/v1/clients/{clientId}/activity',
    wrapper: 'clientManagement.activity',
  },
  {
    operationId: 'submitVerificationReview',
    method: 'POST',
    path: '/v1/clients/{clientId}/verification-reviews',
    wrapper: 'clientManagement.submitReview',
  },
  {
    operationId: 'listVerificationReviews',
    method: 'GET',
    path: '/v1/clients/{clientId}/verification-reviews',
    wrapper: 'clientManagement.reviews',
  },
  {
    operationId: 'listClientAccounts',
    method: 'GET',
    path: '/v1/clients/{clientId}/accounts',
    wrapper: 'accountManagement.listForClient',
  },
  {
    operationId: 'openAccount',
    method: 'POST',
    path: '/v1/accounts',
    wrapper: 'accountManagement.open',
  },
  {
    operationId: 'getAccount',
    method: 'GET',
    path: '/v1/accounts/{accountId}',
    wrapper: 'accountManagement.get',
  },
  {
    operationId: 'deleteAccount',
    method: 'DELETE',
    path: '/v1/accounts/{accountId}',
    wrapper: 'accountManagement.remove',
  },
  {
    operationId: 'listClientTransactions',
    method: 'GET',
    path: '/v1/clients/{clientId}/transactions',
    wrapper: 'transactionManagement.listForClient',
  },
  {
    operationId: 'listAccountTransactions',
    method: 'GET',
    path: '/v1/accounts/{accountId}/transactions',
    wrapper: 'transactionManagement.listForAccount',
  },
  {
    operationId: 'getTransaction',
    method: 'GET',
    path: '/v1/transactions/{transactionId}',
    wrapper: 'transactionManagement.get',
  },
];

export const OPERATION_COUNT = 15;

export const OPERATION_IDS: readonly string[] = OPERATIONS.map((o) => o.operationId);

export function operationById(operationId: string): OperationSpec {
  const found = OPERATIONS.find((o) => o.operationId === operationId);
  if (!found) throw new Error(`Unknown Client Management operation: ${operationId}`);
  return found;
}

/** The surface-relative path with `{param}` placeholders replaced by their caller-supplied values. */
export function operationPath(spec: OperationSpec, params: Record<string, string> = {}): string {
  return spec.path.replace(/\{(\w+)\}/g, (_match, name: string) => {
    const value = params[name];
    if (value === undefined) throw new Error(`Missing path parameter "${name}" for ${spec.operationId}`);
    return encodeURIComponent(value);
  });
}
