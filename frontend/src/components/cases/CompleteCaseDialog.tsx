import { useEffect, useState } from 'react';
import { Button } from '../ui/Button';
import { Dialog } from '../ui/Dialog';
import { TextField } from '../ui/Field';
import type { CheckedDocument, ProfileChanges } from '../../api/clientRequests';
import { useCasesApi } from '../../api/useCasesApi';

type Values = Required<ProfileChanges>;
const FIELDS: { key: keyof Values; label: string; type?: string }[] = [
  { key: 'firstName', label: 'First name' },
  { key: 'lastName', label: 'Last name' },
  { key: 'email', label: 'Email', type: 'email' },
  { key: 'phoneNumber', label: 'Phone number', type: 'tel' },
  { key: 'address', label: 'Address' },
  { key: 'postalCode', label: 'Postal code' },
];
const EMPTY: Values = { firstName: '', lastName: '', email: '', phoneNumber: '', address: '', postalCode: '' };

/** The address a client's email asks for, split into the street part and the six-digit postal code the profile keeps apart. */
export function splitRequestedAddress(requested: string): { address: string; postalCode: string } {
  const postalCode = /\b\d{6}\b/.exec(requested)?.[0] ?? '';
  const address = requested
    .replace(postalCode, '')
    .replace(/[\s,]*singapore[\s,]*$/i, '')
    .replace(/[\s,]+$/, '')
    .trim();
  return { address, postalCode };
}

/** The fields whose confirmed value differs from what the profile holds now. */
export function changedFields(current: Values, confirmed: Values): ProfileChanges {
  const changes: ProfileChanges = {};
  for (const { key } of FIELDS) {
    // Client Management takes a phone number as + and digits only, so spaces typed for readability go.
    const next = key === 'phoneNumber' ? confirmed[key].replace(/\s+/g, '') : confirmed[key].trim();
    if (next && next !== current[key].trim()) changes[key] = next;
  }
  return changes;
}

/**
 * Shown when completing an approved personal-details case. It starts from the client's current profile with what their
 * email asked for filled in, so the agent confirms or corrects it; only the fields that differ are written to the profile.
 */
export function CompleteCaseDialog({
  open,
  caseNumber,
  busy,
  error,
  onClose,
  onComplete,
}: {
  open: boolean;
  caseNumber: string;
  busy: boolean;
  /** Why the last attempt failed, so it is read where the agent is looking and the dialog stays open to retry. */
  error?: string | null;
  onClose: () => void;
  onComplete: (changes: ProfileChanges | undefined) => void;
}) {
  const api = useCasesApi();
  const [loading, setLoading] = useState(false);
  const [profileKnown, setProfileKnown] = useState(false);
  const [message, setMessage] = useState<string | null>(null);
  const [current, setCurrent] = useState<Values>(EMPTY);
  const [values, setValues] = useState<Values>(EMPTY);

  useEffect(() => {
    if (!open) return;
    let cancelled = false;
    setLoading(true);
    setMessage(null);
    Promise.all([api.clientContext(caseNumber), api.documentChecks(caseNumber).catch(() => ({ documents: [] as CheckedDocument[] }))])
      .then(([context, checks]) => {
        if (cancelled) return;
        const client = context.client;
        if (context.status !== 'AVAILABLE' || !client) {
          setProfileKnown(false);
          setMessage(context.message ?? "The client's profile could not be read, so completing will not update it.");
          return;
        }
        const now: Values = {
          firstName: client.firstName ?? '',
          lastName: client.lastName ?? '',
          email: client.email ?? '',
          phoneNumber: client.phoneNumber ?? '',
          address: client.address ?? '',
          postalCode: client.postalCode ?? '',
        };
        const read = checks.documents.map((d) => d.read).find((r) => r && (r.requestedAddress || r.requestedName));
        const next = { ...now };
        if (read?.requestedAddress) Object.assign(next, splitRequestedAddress(read.requestedAddress));
        if (read?.requestedName) {
          const words = read.requestedName.trim().split(/\s+/);
          next.lastName = words.length > 1 ? words[words.length - 1] : next.lastName;
          next.firstName = words.length > 1 ? words.slice(0, -1).join(' ') : words[0];
        }
        setProfileKnown(true);
        setCurrent(now);
        setValues(next);
      })
      .catch(() => {
        if (cancelled) return;
        setProfileKnown(false);
        setMessage("The client's profile could not be read, so completing will not update it.");
      })
      .finally(() => !cancelled && setLoading(false));
    return () => {
      cancelled = true;
    };
  }, [open, api, caseNumber]);

  const changes = profileKnown ? changedFields(current, values) : {};
  const hasChanges = Object.keys(changes).length > 0;

  return (
    <Dialog
      open={open}
      onClose={onClose}
      title="Complete this request"
      description="Confirm the new details. Completing writes them to the client's profile in Client Management, so you do not need to edit the client yourself."
      scrollable
      footer={
        <>
          <Button variant="ghost" onClick={onClose}>
            Cancel
          </Button>
          <Button variant="primary" disabled={busy || loading} onClick={() => onComplete(hasChanges ? changes : undefined)}>
            {busy ? 'Completing…' : hasChanges ? 'Complete and update profile' : 'Complete without profile changes'}
          </Button>
        </>
      }
    >
      {error && (
        <p role="alert" className="mb-3 rounded-md border border-rose-200 bg-rose-50 px-3 py-2 text-xs font-medium text-rose-700">
          {error}
        </p>
      )}
      {loading ? (
        <p className="text-sm text-slate-400">Loading the client's profile…</p>
      ) : !profileKnown ? (
        <p className="text-xs text-amber-700">{message}</p>
      ) : (
        <div className="space-y-3">
          <div className="grid gap-3 sm:grid-cols-2">
            {FIELDS.map(({ key, label, type }) => (
              <TextField
                key={key}
                label={label}
                type={type}
                value={values[key]}
                onChange={(e) => setValues({ ...values, [key]: e.target.value })}
                hint={changes[key] ? `Now: ${current[key] || '—'}` : undefined}
              />
            ))}
          </div>
          <p className="text-[11px] text-slate-500">
            Filled in from the client's email and documents where they asked for a change. Check the name split and the address. Only fields
            you changed are written; the client's approval is reviewed again when their profile changes.
          </p>
        </div>
      )}
    </Dialog>
  );
}
