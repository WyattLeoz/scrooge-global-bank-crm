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

/** A read changes nothing, so Client Management keeps no field values for it. */
export function readRecord(clientId: string, agentId: string, dateTime: string): ClientAuditRecord {
  return { operation: 'READ', attributeName: '', beforeValue: '', afterValue: '', agentId, clientId, dateTime, reason: null };
}

/** A create carries every profile field with empty before values; a delete the same with empty after values. */
export function profileRecord(
  operation: 'CREATE' | 'DELETE',
  client: ClientProfile & { clientId: string; nricMasked: string | null },
  agentId: string,
  dateTime: string,
): ClientAuditRecord {
  const fields = Object.keys(LABELS) as Array<keyof typeof LABELS>;
  const values = joined(fields.map((f) => (f === 'nric' ? (client.nricMasked ?? '') : client[f])));
  const empty = fields.map(() => '').join('|');
  return {
    operation,
    attributeName: fields.map((f) => LABELS[f]).join('|'),
    beforeValue: operation === 'CREATE' ? empty : values,
    afterValue: operation === 'CREATE' ? values : empty,
    agentId,
    clientId: client.clientId,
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
