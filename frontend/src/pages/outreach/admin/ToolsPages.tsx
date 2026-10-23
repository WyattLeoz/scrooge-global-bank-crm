import { useState } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { outreach } from '@/api/outreach';
import { ApiError } from '@/api/http';
import type { Closure, JobRunResult } from '@/api/outreachTypes';
import { useIdempotencyKey } from '@/lib/useIdempotencyKey';
import { label } from '@/lib/outreachLabels';
import { formatDateTime } from '@/lib/format';
import { Frame, OutreachError, Section } from '@/components/outreach/shared';
import { Button } from '@/components/ui/Button';
import { TextField, SelectField } from '@/components/ui/Field';
import { CopyId, Notice } from '@/components/ui/misc';
import { Dialog } from '@/components/ui/Dialog';
const uuid = '[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}';
export function ClosuresPage() {
  const [client, setClient] = useState(''),
    [reason, setReason] = useState<'DECEASED' | 'ACCOUNT_CLOSED'>('DECEASED'),
    [reopenClient, setReopenClient] = useState(''),
    [closureId, setClosureId] = useState(''),
    [consent, setConsent] = useState(''),
    [result, setResult] = useState<Closure | null>(null),
    [error, setError] = useState<unknown>(),
    [pending, setPending] = useState(false),
    [uncertain, setUncertain] = useState<'close' | 'reopen' | null>(null);
  const key = useIdempotencyKey(),
    cache = useQueryClient();
  async function submit(action: 'close' | 'reopen') {
    if (pending) return;
    setPending(true);
    setError(undefined);
    try {
      setResult(
        action === 'close'
          ? await outreach.close(client, reason, key.current({ client, reason }))
          : await outreach.reopen(reopenClient, closureId, consent),
      );
      key.settle();
      setUncertain(null);
      await cache.invalidateQueries({ queryKey: ['outreach'] });
    } catch (e) {
      setError(e);
      key.settle(e);
      if (e instanceof ApiError && e.isUncertain) setUncertain(action);
    } finally {
      setPending(false);
    }
  }
  return (
    <Frame
      title="Outreach closures"
      description="Close or reopen outreach by identifier. No client directory is available to administrators."
    >
      <div className="grid gap-5 lg:grid-cols-2">
        <Section title="Close a client">
          <form
            className="space-y-4"
            onSubmit={(e) => {
              e.preventDefault();
              void submit('close');
            }}
          >
            <fieldset disabled={pending || !!uncertain} className="space-y-4">
              <TextField
                label="Client ID to close"
                required
                pattern={uuid}
                mono
                value={client}
                onChange={(e) => setClient(e.target.value)}
              />
              <SelectField
                label="Closure reason"
                value={reason}
                options={[
                  { value: 'DECEASED', label: 'Deceased' },
                  { value: 'ACCOUNT_CLOSED', label: 'Account closed' },
                ]}
                onChange={(e) => setReason(e.target.value as typeof reason)}
              />
            </fieldset>
            <Button type="submit" variant="danger" loading={pending} disabled={uncertain === 'reopen'}>
              {uncertain === 'close' ? 'Retry same closure' : 'Close outreach'}
            </Button>
          </form>
        </Section>
        <Section title="Reopen a closure">
          <form
            className="space-y-4"
            onSubmit={(e) => {
              e.preventDefault();
              void submit('reopen');
            }}
          >
            <fieldset disabled={pending || !!uncertain} className="space-y-4">
              <TextField
                label="Client ID to reopen"
                required
                pattern={uuid}
                mono
                value={reopenClient}
                onChange={(e) => setReopenClient(e.target.value)}
              />
              <TextField label="Closure ID" required pattern={uuid} mono value={closureId} onChange={(e) => setClosureId(e.target.value)} />
              <TextField
                label="Reason for reopening"
                required
                minLength={1}
                maxLength={500}
                value={consent}
                onChange={(e) => setConsent(e.target.value)}
              />
              <Notice tone="amber">
                Reopening a Do-Not-Contact closure requires a reference to the client's documented consent in the reason.
              </Notice>
            </fieldset>
            <Button type="submit" loading={pending} disabled={uncertain === 'close'}>
              Reopen closure
            </Button>
          </form>
        </Section>
      </div>
      {error != null && <OutreachError error={error} />}{' '}
      {result && (
        <Section title="Closure result">
          <p>
            Client <CopyId id={result.clientId} />
          </p>
          <p>
            Closure <CopyId id={result.closureId} />
          </p>
          <p>
            {label(result.reason)} · {formatDateTime(result.closedAt)}
          </p>
          {result.reopenedAt && <Notice tone="emerald">Reopened {formatDateTime(result.reopenedAt)}</Notice>}
        </Section>
      )}
    </Frame>
  );
}
export function DemoControlsPage() {
  const [confirm, setConfirm] = useState(false),
    [pending, setPending] = useState(false),
    [error, setError] = useState<unknown>(),
    [counts, setCounts] = useState<Record<string, number> | null>(null),
    [job, setJob] = useState<JobRunResult | null>(null);
  const cache = useQueryClient();
  async function run(reset: boolean) {
    if (pending) return;
    setPending(true);
    setError(undefined);
    try {
      if (reset) setCounts(await outreach.resetDemo());
      else setJob(await outreach.runNightly());
      setConfirm(false);
      await cache.invalidateQueries({ queryKey: ['outreach'] });
    } catch (e) {
      setError(e);
    } finally {
      setPending(false);
    }
  }
  return (
    <Frame title="Demo controls" description="Available only when the service runs in demo mode.">
      <Section title="Demo operations">
        <div className="flex flex-wrap gap-3">
          <Button variant="danger" disabled={pending} onClick={() => setConfirm(true)}>
            Reset demo data
          </Button>
          <Button loading={pending} onClick={() => void run(false)}>
            Run nightly evaluation now
          </Button>
        </div>
        {error instanceof ApiError && error.status === 404 ? (
          <Notice tone="amber">Demo controls are only available when the service runs in demo mode.</Notice>
        ) : error != null ? (
          <OutreachError error={error} />
        ) : null}
        {counts && (
          <dl>
            {Object.entries(counts).map(([k, v]) => (
              <div key={k} className="flex gap-4">
                <dt>{k}</dt>
                <dd className="font-mono">{v}</dd>
              </div>
            ))}
          </dl>
        )}
        {job && (
          <Notice tone={job.status === 'FAILED' ? 'rose' : 'emerald'}>
            {job.status} · Processed {job.processed} · Took {job.took ?? '—'}
          </Notice>
        )}
      </Section>
      <Dialog
        open={confirm}
        title="Reset demo data?"
        description="Deletes all outreach data, including attempts logged today, and reloads the demo seed."
        onClose={() => {
          if (!pending) setConfirm(false);
        }}
        footer={
          <>
            <Button disabled={pending} onClick={() => setConfirm(false)}>
              Cancel
            </Button>
            <Button variant="danger" loading={pending} onClick={() => void run(true)}>
              Confirm reset
            </Button>
          </>
        }
      />
    </Frame>
  );
}
