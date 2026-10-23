import { useEffect, useLayoutEffect, useRef, useState } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { outreach } from '@/api/outreach';
import { ApiError, getAccessToken } from '@/api/http';
import type { ActionKind, Channel, LogAttemptRequest, LogAttemptResponse, QueueItem } from '@/api/outreachTypes';
import { useIdempotencyKey } from '@/lib/useIdempotencyKey';
import { label, options, outcomes } from '@/lib/outreachLabels';
import { sgtInput, sgtInstant, validateAttempt } from '@/lib/outreachForm';
import { formatDateTime } from '@/lib/format';
import { Dialog } from '@/components/ui/Dialog';
import { Button } from '@/components/ui/Button';
import { FieldShell, TextField, SelectField } from '@/components/ui/Field';
import { Notice } from '@/components/ui/misc';
import { useToast } from '@/components/ui/Toast';
import { OutreachError, QueryView } from './shared';
export interface LogTarget {
  clientId: string;
  campaignId?: string | null;
  kind?: ActionKind;
  allowedChannels?: Channel[];
}
export const queueTarget = (row: QueueItem): LogTarget => ({
  clientId: row.client.clientId,
  campaignId: row.campaign?.campaignId,
  kind: row.kind,
  allowedChannels: row.allowedChannels,
});
// Keep an uncertain logical write across closing/reopening the dialog, within this session only.
let retainedSession: string | null = null;
const uncertainAttempts = new Map<string, { body: LogAttemptRequest; key: string; error: ApiError }>();
export function LogAttemptDialog({
  target,
  onClose,
  onLogged,
}: {
  target: LogTarget;
  onClose: () => void;
  onLogged?: (result: LogAttemptResponse) => void;
}) {
  const container = useRef<HTMLDivElement>(null);
  const returnFocus = useRef<HTMLElement | null>(null);
  // Keep the original trigger through Strict Mode's effect replay; restore only on removal.
  useLayoutEffect(() => {
    if (!returnFocus.current && document.activeElement instanceof HTMLElement) {
      returnFocus.current = document.activeElement;
    }
    return () => {
      queueMicrotask(() => {
        if (!container.current?.isConnected && returnFocus.current?.isConnected) returnFocus.current.focus();
      });
    };
  }, []);
  const token = getAccessToken();
  if (token !== retainedSession) {
    uncertainAttempts.clear();
    retainedSession = token;
  }
  const retained = uncertainAttempts.get(target.clientId);
  const profile = useQuery({
    queryKey: ['outreach', 'client', target.clientId, 'profile'],
    queryFn: () => outreach.profile(target.clientId),
  });
  const cache = useQueryClient(),
    toast = useToast(),
    key = useIdempotencyKey();
  const [form, setForm] = useState<LogAttemptRequest>(
    retained?.body ?? {
      direction: 'OUTBOUND',
      channel: target.allowedChannels?.[0] ?? 'PHONE',
      purpose: target.kind === 'CAMPAIGN_CALL' ? 'CAMPAIGN' : 'RELATIONSHIP',
      outcome: 'CONNECTED',
      campaignId: target.campaignId ?? null,
    },
  );
  const callbackPrefilled = useRef(!!retained);
  useEffect(() => {
    if (callbackPrefilled.current || !profile.data) return;
    callbackPrefilled.current = true;
    if (target.kind === 'CALLBACK' && target.campaignId) {
      const campaign = profile.data.campaigns.find((c) => c.campaignId === target.campaignId);
      setForm((f) => ({ ...f, purpose: campaign?.kind === 'SALES' ? 'CAMPAIGN' : 'RELATIONSHIP' }));
    }
  }, [profile.data, target.kind, target.campaignId]);
  const [when, setWhen] = useState(() => sgtInput(retained?.body.occurredAt ?? undefined)),
    [callback, setCallback] = useState(() => (retained?.body.callbackAt ? sgtInput(retained.body.callbackAt) : '')),
    [duration, setDuration] = useState(() =>
      retained?.body.durationSec == null
        ? ''
        : `${Math.floor(retained.body.durationSec / 60)}:${String(retained.body.durationSec % 60).padStart(2, '0')}`,
    );
  const [errors, setErrors] = useState<Record<string, string>>({}),
    [error, setError] = useState<unknown>(retained?.error),
    [pending, setPending] = useState(false);
  const locked = useRef(false),
    submitted = useRef<LogAttemptRequest | null>(retained?.body ?? null);
  const soft = error instanceof ApiError && error.code === 'contact-rule-violation';
  const uncertain = error instanceof ApiError && error.isUncertain;
  const set = (patch: Partial<LogAttemptRequest>) => {
    setForm({ ...form, ...patch });
    setError(undefined);
    setErrors({});
  };
  async function submit(ack = false, retry = false) {
    if (locked.current || !profile.data) return;
    const parts = duration.split(':').map(Number);
    const body: LogAttemptRequest =
      retry && submitted.current
        ? submitted.current
        : ack && submitted.current && error instanceof ApiError
          ? { ...submitted.current, acknowledgedViolations: error.violations.map((v) => v.code) }
          : {
              ...form,
              occurredAt: sgtInstant(when),
              callbackAt: form.outcome === 'CALLBACK_REQUESTED' ? sgtInstant(callback) : null,
              durationSec: duration ? (/^\d+:\d{2}$/.test(duration) && parts[1] < 60 ? parts[0] * 60 + parts[1] : -1) : null,
            };
    const invalid = retry ? {} : validateAttempt(body, profile.data);
    setErrors(invalid);
    if (Object.keys(invalid).length) return;
    locked.current = true;
    setPending(true);
    setError(undefined);
    submitted.current = body;
    const requestKey = retry && retained ? retained.key : key.current({ clientId: target.clientId, body });
    try {
      const result = await outreach.logAttempt(target.clientId, body, requestKey);
      uncertainAttempts.delete(target.clientId);
      key.settle();
      toast(result.summary);
      for (const warning of result.effects.warnings) toast(warning, 'warning');
      onLogged?.(result);
      await cache.invalidateQueries({ queryKey: ['outreach'] });
      onClose();
    } catch (e) {
      if (e instanceof ApiError && e.isUncertain) uncertainAttempts.set(target.clientId, { body, key: requestKey, error: e });
      else uncertainAttempts.delete(target.clientId);
      key.settle(e);
      setError(e);
      if (e instanceof ApiError) setErrors(Object.fromEntries(e.fieldErrors.map((f) => [f.field, f.message])));
    } finally {
      locked.current = false;
      setPending(false);
    }
  }
  return (
    <div ref={container} className="outreach-log">
      <Dialog
        open
        title="Log attempt"
        description={profile.data?.client.displayName}
        onClose={() => {
          if (!pending) onClose();
        }}
        footer={
          <>
            <Button disabled={pending} onClick={onClose}>
              Cancel
            </Button>
            <Button
              variant="primary"
              loading={pending}
              disabled={profile.isPending || profile.isError || soft}
              onClick={() => void submit(false, uncertain)}
            >
              {uncertain ? 'Retry same request' : 'Record attempt'}
            </Button>
          </>
        }
      >
        <QueryView query={profile}>
          {(p) => (
            <div className="space-y-4">
              {error != null && !soft && <OutreachError error={error} />}
              {soft && error instanceof ApiError ? (
                <Notice tone="amber">
                  <p className="font-semibold">Acknowledge contact rules</p>
                  {error.violations.map((v) => (
                    <div key={v.code} className="mt-2">
                      <p>{v.message}</p>
                      {v.availableFrom && <p>Available from {formatDateTime(v.availableFrom)}</p>}
                    </div>
                  ))}
                  <p className="mt-2 font-mono text-xs">Ref: {error.correlationId ?? '—'}</p>
                  <div className="mt-3 flex flex-wrap gap-2">
                    <Button onClick={() => setError(undefined)}>Go back</Button>
                    <Button variant="warning" loading={pending} onClick={() => void submit(true)}>
                      Log anyway
                    </Button>
                  </div>
                </Notice>
              ) : null}
              <fieldset disabled={pending || soft || uncertain} className="grid gap-4 sm:grid-cols-2">
                <legend className="mb-3 text-sm font-semibold">Conversation details</legend>
                <SelectField
                  label="Direction"
                  value={form.direction}
                  options={options(['OUTBOUND', 'INBOUND'])}
                  onChange={(e) =>
                    set({
                      direction: e.target.value as LogAttemptRequest['direction'],
                      campaignId: null,
                      purpose: e.target.value === 'INBOUND' ? 'RELATIONSHIP' : form.purpose,
                    })
                  }
                />
                <FieldShell label="Channel" error={errors.channel}>
                  {({ id, describedBy, invalid }) => (
                    <select
                      id={id}
                      aria-describedby={describedBy}
                      aria-invalid={invalid || undefined}
                      className="outreach-input"
                      value={form.channel}
                      onChange={(e) => set({ channel: e.target.value as Channel })}
                    >
                      {p.channels.map((c) => (
                        <option
                          key={c.channel}
                          value={c.channel}
                          disabled={!c.allowed || (target.allowedChannels != null && !target.allowedChannels.includes(c.channel))}
                        >
                          {label(c.channel)}
                          {!c.allowed ? ` — ${c.reason ?? 'Unavailable'}` : ''}
                        </option>
                      ))}
                    </select>
                  )}
                </FieldShell>
                <SelectField
                  label="Purpose"
                  value={form.purpose}
                  options={options(form.direction === 'INBOUND' ? ['RELATIONSHIP', 'SERVICE'] : ['CAMPAIGN', 'RELATIONSHIP', 'SERVICE'])}
                  onChange={(e) => set({ purpose: e.target.value as LogAttemptRequest['purpose'], campaignId: null })}
                />
                {form.direction !== 'INBOUND' && form.purpose !== 'SERVICE' && (
                  <SelectField
                    label="Campaign"
                    error={errors.campaignId}
                    value={form.campaignId ?? ''}
                    options={[
                      { value: '', label: 'No campaign' },
                      ...p.campaigns
                        .filter((c) => c.kind === (form.purpose === 'CAMPAIGN' ? 'SALES' : 'LIFECYCLE'))
                        .map((c) => ({ value: c.campaignId, label: c.name })),
                    ]}
                    onChange={(e) => set({ campaignId: e.target.value || null })}
                  />
                )}
                <SelectField
                  label="Outcome"
                  error={errors.outcome}
                  value={form.outcome}
                  options={options(
                    outcomes.filter((o) => o !== 'NO_ANSWER' || (form.direction !== 'INBOUND' && form.channel !== 'BRANCH')),
                  )}
                  onChange={(e) => set({ outcome: e.target.value as LogAttemptRequest['outcome'] })}
                />
                {form.outcome === 'CALLBACK_REQUESTED' && (
                  <TextField
                    label="Callback at (SGT)"
                    type="datetime-local"
                    value={callback}
                    error={errors.callbackAt}
                    onChange={(e) => setCallback(e.target.value)}
                  />
                )}
                <TextField
                  label="When did it happen? (SGT)"
                  type="datetime-local"
                  value={when}
                  error={errors.occurredAt}
                  onChange={(e) => setWhen(e.target.value)}
                />
                <TextField
                  label="Duration (mm:ss)"
                  placeholder="0:00"
                  value={duration}
                  error={errors.durationSec}
                  onChange={(e) => setDuration(e.target.value)}
                />
                <FieldShell
                  className="sm:col-span-2"
                  label="Notes"
                  hint={`${form.notes?.length ?? 0}/2000 characters`}
                  error={errors.notes}
                >
                  {({ id, describedBy, invalid }) => (
                    <textarea
                      id={id}
                      aria-describedby={describedBy}
                      aria-invalid={invalid || undefined}
                      className="outreach-input min-h-24"
                      maxLength={2000}
                      value={form.notes ?? ''}
                      onChange={(e) => set({ notes: e.target.value })}
                    />
                  )}
                </FieldShell>
              </fieldset>
            </div>
          )}
        </QueryView>
      </Dialog>
    </div>
  );
}
