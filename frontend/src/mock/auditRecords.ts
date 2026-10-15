import type { ClientAuditRecord } from '@/api/types';

const LABELS: Record<string, string> = {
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
};

const joined = (values: string[]) => values.map((v) => v.replace(/\\/g, '\\\\').replace(/\|/g, '\\|')).join('|');

export function clientRecord(
  operation: 'CREATE' | 'READ' | 'DELETE',
  clientId: string,
  agentId: string,
  dateTime: string,
): ClientAuditRecord {
  return { operation, attributeName: clientId, beforeValue: '', afterValue: '', agentId, clientId, dateTime, reason: null };
}

export function updateRecord(
  changes: Array<{ attribute: string; before: string; after: string }>,
  clientId: string,
  agentId: string,
  dateTime: string,
  reason: string | null = null,
): ClientAuditRecord {
  return {
    operation: 'UPDATE',
    attributeName: changes.map((c) => LABELS[c.attribute] ?? c.attribute).join('|'),
    beforeValue: joined(changes.map((c) => c.before)),
    afterValue: joined(changes.map((c) => c.after)),
    agentId,
    clientId,
    dateTime,
    reason,
  };
}
