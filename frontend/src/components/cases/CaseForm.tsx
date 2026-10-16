import { useState, type FormEvent } from 'react';
import { Button } from '../ui/Button';
import { SelectField, TextField } from '../ui/Field';
import { CATEGORY_LABEL, REQUEST_CATEGORIES, type NewCase, type RequestCategory } from '../../api/clientRequests';
import { ApiError } from '../../api/http';

interface Props {
  initial?: NewCase;
  submitLabel: string;
  onSubmit: (value: NewCase) => Promise<void>;
  onCancel: () => void;
}

const EMPTY: NewCase = { category: 'PERSONAL_DETAILS_CHANGE', clientName: '', clientRef: '', details: '' };

export function CaseForm({ initial = EMPTY, submitLabel, onSubmit, onCancel }: Props) {
  const [value, setValue] = useState<NewCase>(initial);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<Error | null>(null);

  const fieldError = (field: string) => (error instanceof ApiError ? error.fieldErrors.find((e) => e.field === field)?.message : undefined);

  async function submit(event: FormEvent) {
    event.preventDefault();
    setBusy(true);
    setError(null);
    try {
      await onSubmit(value);
    } catch (e) {
      setError(e instanceof Error ? e : new Error('Something went wrong'));
    } finally {
      setBusy(false);
    }
  }

  return (
    <form onSubmit={submit} className="space-y-4">
      <SelectField
        label="Category"
        value={value.category}
        onChange={(e) => setValue({ ...value, category: e.target.value as RequestCategory })}
        options={REQUEST_CATEGORIES.map((c) => ({ value: c, label: CATEGORY_LABEL[c] }))}
        error={fieldError('category')}
      />
      <TextField
        label="Client name"
        value={value.clientName}
        onChange={(e) => setValue({ ...value, clientName: e.target.value })}
        error={fieldError('clientName')}
        required
      />
      <TextField
        label="Client ID"
        hint="Client Management ID, used to open NRIC verification for this client."
        value={value.clientRef}
        onChange={(e) => setValue({ ...value, clientRef: e.target.value })}
        error={fieldError('clientRef')}
        mono
        required
      />
      <div>
        <label htmlFor="case-details" className="mb-1.5 block text-xs font-medium text-ink-secondary">
          Details
        </label>
        <textarea
          id="case-details"
          rows={5}
          value={value.details}
          onChange={(e) => setValue({ ...value, details: e.target.value })}
          className="w-full rounded-md border border-line bg-white px-3 py-2 text-[13px] text-ink focus:outline-none focus:ring-1 focus:ring-slate-900"
          required
        />
        {fieldError('details') && <p className="mt-1 text-[11px] font-medium text-rose-600">{fieldError('details')}</p>}
      </div>
      {error && !(error instanceof ApiError && error.fieldErrors.length > 0) && (
        <p role="alert" className="text-xs font-medium text-rose-600">
          {error.message}
        </p>
      )}
      <div className="flex justify-end gap-2">
        <Button type="button" variant="ghost" onClick={onCancel}>
          Cancel
        </Button>
        <Button type="submit" variant="primary" disabled={busy}>
          {busy ? 'Saving…' : submitLabel}
        </Button>
      </div>
    </form>
  );
}
