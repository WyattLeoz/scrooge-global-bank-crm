import type { ClientAuditRecord, ClientProfile } from '@/api/types';

type AuditedField = keyof ClientProfile | 'nric';

/** Client Management's labels, in its order. `nric` is audited as the mask, never the full value. */
const LABELS: Record<AuditedField, string> = {
  firstName: 'First Name',
  lastName: 'Last Name',
  dateOfBirth: 'Date of Birth',
  gender: 'Gender',
  email: 'Email Address',
  phoneNumber: 'Phone Number',
  address: 'Address',
  city: 'City',
  state: 'State',
  country: 'Country',
  postalCode: 'Postal Code',
  nric: 'NRIC/FIN',
};

const joined = (values: string[]) => values.map((v) => v.replace(/\\/g, '\\\\').replace(/\|/g, '\\|')).join('|');

/**
 * Appendix 2: a create, read or delete names the Client ID as its one attribute. A create has it after, a delete before,
 * and a read, which changes nothing, on both sides. Client Management keeps the create's and delete's field values
 * encrypted but shows only this.
 */
export function clientIdRecord(
  operation: 'CREATE' | 'READ' | 'DELETE',
  clientId: string,
  agentId: string,
  dateTime: string,
): ClientAuditRecord {
  return {
    operation,
    attributeName: 'Client ID',
    beforeValue: operation === 'CREATE' ? '' : clientId,
    afterValue: operation === 'DELETE' ? '' : clientId,
    agentId,
    clientId,
    dateTime,
    reason: null,
  };
}

export function updateRecord(
  changes: Array<{ attribute: string; before: string; after: string }>,
  clientId: string,
  agentId: string,
  dateTime: string,
  reason: string | null = null,
  operation: 'UPDATE' | 'VERIFY' = 'UPDATE',
): ClientAuditRecord {
  return {
    operation,
    attributeName: changes.map((c) => LABELS[c.attribute as AuditedField] ?? c.attribute).join('|'),
    beforeValue: joined(changes.map((c) => c.before)),
    afterValue: joined(changes.map((c) => c.after)),
    agentId,
    clientId,
    dateTime,
    reason,
  };
}
