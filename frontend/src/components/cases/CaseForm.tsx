import { useEffect, useState, type FormEvent } from 'react';
import { Button } from '../ui/Button';
import { SelectField, TextField } from '../ui/Field';
import { CATEGORY_LABEL, REQUEST_CATEGORIES, type NewCase, type RequestCategory } from '../../api/clientRequests';
import { ApiError } from '../../api/http';
import { clientManagement } from '../../api/clientManagement';
import type { Client } from '../../api/types';
import { useDebounced } from '../../lib/useDebounced';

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
      <ClientPicker
        clientName={value.clientName}
        clientRef={value.clientRef}
        onChange={(clientName, clientRef) => setValue({ ...value, clientName, clientRef })}
        error={fieldError('clientName') ?? fieldError('clientRef')}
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
          className="w-full rounded-md border border-line bg-white px-3 py-2 text-base text-ink focus:outline-none focus:ring-1 focus:ring-slate-900 sm:text-[13px]"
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

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

/**
 * Picks the client from the agent's own list in Client Management, so the case is linked to their
 * record and the case page can show their accounts, transactions and earlier cases. Typing a name is
 * kept for someone not on the list yet, with a warning that the case will not be linked.
 */
function ClientPicker({
  clientName,
  clientRef,
  onChange,
  error,
}: {
  clientName: string;
  clientRef: string;
  onChange: (clientName: string, clientRef: string) => void;
  error?: string;
}) {
  const linked = UUID.test(clientRef.trim());
  const [picking, setPicking] = useState(!clientRef);
  const [typing, setTyping] = useState(!!clientRef && !linked);
  const [search, setSearch] = useState('');
  const query = useDebounced(search.trim(), 250);
  const [results, setResults] = useState<Client[]>([]);
  const [loading, setLoading] = useState(false);
  const [loadError, setLoadError] = useState<string | null>(null);

  useEffect(() => {
    if (!picking || typing) return;
    let cancelled = false;
    setLoading(true);
    setLoadError(null);
    clientManagement
      .list({ search: query || undefined, page: 0, size: 8 })
      .then((page) => !cancelled && setResults(page.items))
      .catch(() => !cancelled && setLoadError('Your client list could not be loaded.'))
      .finally(() => !cancelled && setLoading(false));
    return () => {
      cancelled = true;
    };
  }, [picking, typing, query]);

  if (typing) {
    return (
      <div className="space-y-3">
        <TextField label="Client name" value={clientName} onChange={(e) => onChange(e.target.value, clientRef)} required />
        <TextField
          label="Reference"
          hint="Any reference you use for this person, such as a phone number."
          value={clientRef}
          onChange={(e) => onChange(clientName, e.target.value)}
          required
        />
        <p className="text-[11px] text-amber-700">
          Not linked to a client record, so the case page cannot show their accounts or transactions.
        </p>
        <button
          type="button"
          className="text-xs text-ink underline"
          onClick={() => {
            setTyping(false);
            setPicking(true);
            onChange('', '');
          }}
        >
          Pick from my clients instead
        </button>
        {error && <p className="text-[11px] font-medium text-rose-600">{error}</p>}
      </div>
    );
  }

  if (!picking && clientRef) {
    return (
      <div>
        <span className="mb-1.5 block text-xs font-medium text-ink-secondary">Client</span>
        <div className="flex items-center justify-between gap-2 rounded-md border border-line px-3 py-2">
          <div className="min-w-0">
            <div className="truncate text-sm text-ink">{clientName}</div>
            <div className="truncate font-mono text-[11px] text-slate-400">{clientRef}</div>
          </div>
          <Button type="button" size="sm" variant="ghost" onClick={() => setPicking(true)}>
            Change
          </Button>
        </div>
        {error && <p className="mt-1 text-[11px] font-medium text-rose-600">{error}</p>}
      </div>
    );
  }

  return (
    <div>
      <label htmlFor="case-client-search" className="mb-1.5 block text-xs font-medium text-ink-secondary">
        Client
      </label>
      <input
        id="case-client-search"
        value={search}
        onChange={(e) => setSearch(e.target.value)}
        placeholder="Search your clients by name or email"
        className="h-9 w-full rounded-md border border-line bg-white px-3 text-base text-ink focus:outline-none focus:ring-1 focus:ring-slate-900 sm:text-[13px]"
      />
      <ul className="mt-1 max-h-56 divide-y divide-line overflow-y-auto rounded-md border border-line" aria-label="Your clients">
        {loading && results.length === 0 && <li className="px-3 py-2 text-xs text-slate-500">Loading your clients…</li>}
        {loadError && <li className="px-3 py-2 text-xs text-rose-600">{loadError}</li>}
        {!loading && !loadError && results.length === 0 && (
          <li className="px-3 py-2 text-xs text-slate-500">No clients match{query ? ` "${query}"` : ''}.</li>
        )}
        {results.map((client) => (
          <li key={client.clientId}>
            <button
              type="button"
              className="w-full px-3 py-2 text-left hover:bg-slate-50 transition-colors"
              onClick={() => {
                onChange(`${client.firstName} ${client.lastName}`.trim(), client.clientId);
                setPicking(false);
              }}
            >
              <div className="text-sm text-ink">
                {client.firstName} {client.lastName}
              </div>
              <div className="text-[11px] text-slate-500">{client.email}</div>
            </button>
          </li>
        ))}
      </ul>
      <button
        type="button"
        className="mt-2 text-xs text-slate-600 underline"
        onClick={() => {
          setTyping(true);
          onChange('', '');
        }}
      >
        Not in your client list? Enter the details by hand
      </button>
      {error && <p className="mt-1 text-[11px] font-medium text-rose-600">{error}</p>}
    </div>
  );
}
