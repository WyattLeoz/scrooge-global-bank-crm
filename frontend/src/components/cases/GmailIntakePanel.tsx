import { useCallback, useEffect, useState } from 'react';
import { Inbox, Mail, RefreshCw, Settings2, Unplug } from 'lucide-react';
import { Card } from '../ui/Card';
import { Button } from '../ui/Button';
import { Dialog } from '../ui/Dialog';
import { Notice } from '../ui/misc';
import { TextField } from '../ui/Field';
import { ApiError } from '../../api/http';
import type { FetchResult, MailboxPreferences, MailboxStatus } from '../../api/clientRequests';
import { formatCaseDate, useMailboxApi } from '../../api/useCasesApi';

function message(error: unknown) {
  if (error instanceof ApiError) return error.detail ?? error.title;
  return error instanceof Error ? error.message : 'Something went wrong';
}

function summary(result: FetchResult) {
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

/** Connect the agent's own Gmail, fetch client emails into cases, and set what is fetched. */
export function GmailIntakePanel({
  landing,
  onFetched,
  onDisconnected,
}: {
  landing: string | null;
  onFetched: () => void;
  onDisconnected?: () => void;
}) {
  const api = useMailboxApi();
  const [status, setStatus] = useState<MailboxStatus | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [result, setResult] = useState<FetchResult | null>(null);
  const [preferencesOpen, setPreferencesOpen] = useState(false);

  const load = useCallback(() => {
    api
      .status()
      .then(setStatus)
      .catch((e) => setError(message(e)));
  }, [api]);

  useEffect(load, [load]);

  async function run(action: () => Promise<void>) {
    setBusy(true);
    setError(null);
    try {
      await action();
    } catch (e) {
      setError(message(e));
      load();
    } finally {
      setBusy(false);
    }
  }

  const connect = () =>
    run(async () => {
      const { authorizationUrl } = await api.connect();
      window.location.assign(authorizationUrl);
    });

  const fetchNow = () =>
    run(async () => {
      const fetched = await api.fetch();
      setResult(fetched);
      onFetched();
      load();
    });

  const disconnect = () =>
    run(async () => {
      setStatus(await api.disconnect());
      setResult(null);
      onDisconnected?.();
    });

  const state = status?.state;

  return (
    <Card className="p-5">
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div className="flex items-start gap-3">
          <span className="mt-0.5 rounded-md bg-slate-100 p-2 text-slate-600">
            <Mail size={16} aria-hidden />
          </span>
          <div>
            <h2 className="text-sm font-semibold text-ink">Gmail intake</h2>
            <p className="mt-0.5 text-xs text-slate-500">
              {state === 'CONNECTED' && (
                <>
                  Connected as <span className="font-medium text-ink">{status?.emailAddress ?? 'your Gmail'}</span>
                  {status?.lastFetchedAt ? ` · last fetched ${formatCaseDate(status.lastFetchedAt)}` : ' · not fetched yet'}
                </>
              )}
              {state === 'NOT_CONNECTED' && 'Connect your Gmail to turn emails from your clients into cases.'}
              {state === 'NEEDS_REAUTH' && 'Google no longer accepts the saved permission. Reconnect to keep fetching.'}
              {state === 'NOT_CONFIGURED' && 'Gmail is not set up for this environment yet.'}
              {!status && 'Checking your Gmail connection…'}
            </p>
          </div>
        </div>
        <div className="flex flex-wrap gap-2">
          {state === 'CONNECTED' && (
            <>
              <Button variant="primary" onClick={fetchNow} loading={busy} disabled={busy}>
                <RefreshCw size={14} /> Fetch from Gmail
              </Button>
              <Button variant="secondary" onClick={() => setPreferencesOpen(true)} disabled={busy}>
                <Settings2 size={14} /> Fetch settings
              </Button>
              <Button variant="ghost" onClick={disconnect} disabled={busy}>
                <Unplug size={14} /> Disconnect
              </Button>
            </>
          )}
          {(state === 'NOT_CONNECTED' || state === 'NEEDS_REAUTH') && (
            <Button variant="primary" onClick={connect} loading={busy} disabled={busy}>
              <Inbox size={14} /> {state === 'NEEDS_REAUTH' ? 'Reconnect Gmail' : 'Connect Gmail'}
            </Button>
          )}
        </div>
      </div>

      <div className="mt-3 space-y-2 empty:hidden">
        {landing === 'connected' && state === 'CONNECTED' && !result && (
          <Notice tone="emerald">Gmail connected. Fetch to import client emails.</Notice>
        )}
        {landing === 'failed' && <Notice tone="rose">Gmail was not connected. Try again and allow reading and sending email.</Notice>}
        {error && <Notice tone="rose">{error}</Notice>}
        {result && <Notice tone={result.failed ? 'amber' : 'emerald'}>{summary(result)}</Notice>}
      </div>

      <PreferencesDialog open={preferencesOpen} onClose={() => setPreferencesOpen(false)} />
    </Card>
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
