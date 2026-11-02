import { useEffect, useState } from 'react';
import { RefreshCw, Settings2 } from 'lucide-react';
import { Button } from '../ui/Button';
import { Dialog } from '../ui/Dialog';
import { Notice } from '../ui/misc';
import { TextField } from '../ui/Field';
import { ApiError } from '../../api/http';
import type { FetchResult, MailboxPreferences } from '../../api/clientRequests';
import { useMailboxApi } from '../../api/useCasesApi';

export function message(error: unknown) {
  if (error instanceof ApiError) return error.detail ?? error.title;
  return error instanceof Error ? error.message : 'Something went wrong';
}

export function fetchSummary(result: FetchResult) {
  // Intake runs in the background: Fetch only queues new emails, and they appear as cases moments later.
  if (result.queued !== undefined) {
    const queued = result.queued;
    const parts = [queued ? `${queued} new ${queued === 1 ? 'email is' : 'emails are'} being sorted into cases` : 'No new client emails'];
    if (result.alreadyImported) parts.push(`${result.alreadyImported} already imported`);
    if (result.alreadyQueued) parts.push(`${result.alreadyQueued} already being sorted or skipped`);
    if (result.failed) parts.push(`${result.failed} could not be queued`);
    return `${parts.join(' · ')} (${result.scanned} emails checked)`;
  }
  const parts = [`${result.createdCases.length} new ${result.createdCases.length === 1 ? 'case' : 'cases'}`];
  if (result.updatedCases.length)
    parts.push(`${result.updatedCases.length} client ${result.updatedCases.length === 1 ? 'reply' : 'replies'} added`);
  if (result.alreadyImported) parts.push(`${result.alreadyImported} already imported`);
  if (result.skippedNotClient) parts.push(`${result.skippedNotClient} not from your clients`);
  if (result.skippedCalendar)
    parts.push(`${result.skippedCalendar} calendar ${result.skippedCalendar === 1 ? 'invitation' : 'invitations'} skipped`);
  if (result.failed) parts.push(`${result.failed} could not be read`);
  return `${parts.join(' · ')} (${result.scanned} emails checked)`;
}

/**
 * "Fetch from Gmail" and "Fetch settings", shown while Gmail is connected. The page owns the result and
 * error banners so they sit under the header, not inside this pair of buttons.
 */
export function GmailFetchActions({
  onResult,
  onError,
  onFetched,
}: {
  onResult: (result: FetchResult) => void;
  onError: (message: string | null) => void;
  onFetched: () => void;
}) {
  const api = useMailboxApi();
  const [busy, setBusy] = useState(false);
  const [preferencesOpen, setPreferencesOpen] = useState(false);
  const [sorting, setSorting] = useState(0);

  // Queued emails become cases a few seconds after Fetch answers, so the list is read again once they are likely done.
  useEffect(() => {
    if (!sorting) return;
    const timer = window.setTimeout(onFetched, 8000);
    return () => window.clearTimeout(timer);
  }, [sorting, onFetched]);

  async function fetchNow() {
    setBusy(true);
    onError(null);
    try {
      const result = await api.fetch();
      onResult(result);
      onFetched();
      if (result.queued) setSorting((n) => n + 1);
    } catch (e) {
      onError(message(e));
    } finally {
      setBusy(false);
    }
  }

  return (
    <>
      <Button variant="secondary" onClick={fetchNow} loading={busy} disabled={busy}>
        <RefreshCw size={14} /> Fetch from Gmail
      </Button>
      <Button variant="ghost" onClick={() => setPreferencesOpen(true)} disabled={busy}>
        <Settings2 size={14} /> Fetch settings
      </Button>
      <PreferencesDialog open={preferencesOpen} onClose={() => setPreferencesOpen(false)} />
    </>
  );
}

function PreferencesDialog({ open, onClose }: { open: boolean; onClose: () => void }) {
  const api = useMailboxApi();
  const [value, setValue] = useState<MailboxPreferences | null>(null);
  const [error, setError] = useState<unknown>(null);
  const [saving, setSaving] = useState(false);

  useEffect(() => {
    if (!open) return;
    setError(null);
    api.preferences().then(setValue).catch(setError);
  }, [api, open]);

  const fieldError = (field: string) => (error instanceof ApiError ? error.fieldErrors.find((e) => e.field === field)?.message : undefined);

  async function save() {
    if (!value) return;
    setSaving(true);
    setError(null);
    try {
      setValue(
        await api.savePreferences({
          lookbackDays: value.lookbackDays,
          label: value.label?.trim() || null,
          skipPromotionsAndSocial: value.skipPromotionsAndSocial,
          attachmentsOnly: value.attachmentsOnly,
          keywords: value.keywords?.trim() || null,
        }),
      );
      onClose();
    } catch (e) {
      setError(e);
    } finally {
      setSaving(false);
    }
  }

  return (
    <Dialog
      open={open}
      onClose={onClose}
      title="Fetch settings"
      description="These narrow which emails are read. Only emails from your registered clients ever become cases. Nothing is changed in your Gmail."
      footer={
        <>
          <Button variant="ghost" onClick={onClose}>
            Cancel
          </Button>
          <Button variant="primary" onClick={save} loading={saving} disabled={!value || saving}>
            Save
          </Button>
        </>
      }
    >
      {!value ? (
        <p className="text-sm text-slate-400">{error ? message(error) : 'Loading…'}</p>
      ) : (
        <div className="space-y-4">
          <TextField
            label="Look back (days)"
            type="number"
            min={1}
            max={90}
            value={value.lookbackDays}
            onChange={(e) => setValue({ ...value, lookbackDays: Number(e.target.value) })}
            error={fieldError('lookbackDays')}
          />
          <TextField
            label="Only this Gmail label (optional)"
            hint="Leave empty to read your inbox. For example, label client emails CRM in Gmail and enter CRM here."
            value={value.label ?? ''}
            onChange={(e) => setValue({ ...value, label: e.target.value })}
            error={fieldError('label')}
          />
          <TextField
            label="Keywords (optional)"
            hint="Comma-separated. An email must contain at least one, e.g. address, dispute, statement."
            value={value.keywords ?? ''}
            onChange={(e) => setValue({ ...value, keywords: e.target.value })}
            error={fieldError('keywords')}
          />
          <label className="flex items-center gap-2 text-sm text-ink">
            <input
              type="checkbox"
              checked={value.skipPromotionsAndSocial}
              onChange={(e) => setValue({ ...value, skipPromotionsAndSocial: e.target.checked })}
            />
            Skip the Promotions and Social tabs
          </label>
          <label className="flex items-center gap-2 text-sm text-ink">
            <input
              type="checkbox"
              checked={value.attachmentsOnly}
              onChange={(e) => setValue({ ...value, attachmentsOnly: e.target.checked })}
            />
            Only emails with attachments
          </label>
          {value.query && (
            <div>
              <div className="text-xs font-medium text-slate-500">Gmail search used (saved settings)</div>
              <code className="mt-1 block break-all rounded-md bg-slate-50 px-3 py-2 text-[12px] text-slate-700">{value.query}</code>
            </div>
          )}
          {error && !fieldError('lookbackDays') && !fieldError('label') && !fieldError('keywords') ? (
            <Notice tone="rose">{message(error)}</Notice>
          ) : null}
        </div>
      )}
    </Dialog>
  );
}
