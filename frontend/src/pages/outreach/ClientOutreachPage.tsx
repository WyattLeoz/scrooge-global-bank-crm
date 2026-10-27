import { useState } from 'react';
import { TransactionPanel } from '@/pages/transactions/TransactionPanel';
import { Link, useParams } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { outreach } from '@/api/outreach';
import { clientManagement } from '@/api/clientManagement';
import type { AttemptQuery, LogAttemptResponse, TimelineType } from '@/api/outreachTypes';
import { Frame, OutreachError, Pager, PriorityCell, QueryView, Section, Status } from '@/components/outreach/shared';
import { LogAttemptDialog, type LogTarget } from '@/components/outreach/LogAttemptDialog';
import { Button } from '@/components/ui/Button';
import { Notice, CopyId, EmptyState } from '@/components/ui/misc';
import { SelectField, TextField } from '@/components/ui/Field';
import { label, options, channels, outcomes, formatDuration } from '@/lib/outreachLabels';
import { formatDateTime } from '@/lib/format';
export function ClientOutreachPage() {
  const { clientId = '' } = useParams(),
    cache = useQueryClient();
  const [target, setTarget] = useState<LogTarget | null>(null),
    [result, setResult] = useState<LogAttemptResponse | null>(null),
    [filters, setFilters] = useState<AttemptQuery>({ page: 0, size: 20 }),
    [timelinePage, setTimelinePage] = useState(0),
    [type, setType] = useState<TimelineType | ''>('');
  const profile = useQuery({ queryKey: ['outreach', 'client', clientId, 'profile'], queryFn: () => outreach.profile(clientId) });
  const contacts = useQuery({
    queryKey: ['clients', clientId, 'outreach-contact'],
    queryFn: () => clientManagement.get(clientId),
    retry: false,
  });
  const history = useQuery({
    queryKey: ['outreach', 'client', clientId, 'attempts', filters],
    queryFn: () => outreach.attempts(clientId, filters),
  });
  const timeline = useQuery({
    queryKey: ['outreach', 'client', clientId, 'timeline', type, timelinePage],
    queryFn: () => outreach.timeline(clientId, { types: type ? [type] : undefined, page: timelinePage, size: 20 }),
  });
  const cancel = useMutation({ mutationFn: outreach.cancelCallback, onSuccess: () => cache.invalidateQueries({ queryKey: ['outreach'] }) });
  const filter = (patch: Partial<AttemptQuery>) => setFilters({ ...filters, ...patch, page: 0 });
  return (
    <Frame
      title={profile.isSuccess ? profile.data.client.displayName : 'Client outreach'}
      actions={
        <Button
          variant="primary"
          disabled={!profile.isSuccess || profile.data.engagement.state === 'CLOSED'}
          title={profile.data?.engagement.state === 'CLOSED' ? 'Closed to outreach' : undefined}
          onClick={() => setTarget({ clientId })}
        >
          Log attempt
        </Button>
      }
    >
      <QueryView query={profile}>
        {(p) => (
          <>
            <div className="flex flex-wrap items-center gap-3">
              <CopyId id={clientId} />
              <span className="flex flex-wrap items-center gap-2 text-xs text-ink-secondary">
                Engagement <Status value={p.engagement.state} />
              </span>
              <span className="font-mono text-xs">Since {formatDateTime(p.engagement.stateSince)}</span>
              <span className="flex items-center gap-2 text-xs text-ink-secondary">
                Verification <Status value={p.client.verificationStatus} />
              </span>
              <span className="flex items-center gap-2 text-xs text-ink-secondary">
                Client lifecycle <Status value={p.client.clientLifecycle} />
              </span>
            </div>
            {result?.effects.stateChange && (
              <Notice tone="emerald">
                {label(result.effects.stateChange.from)} → {label(result.effects.stateChange.to)}: {result.effects.stateChange.reasonText}
              </Notice>
            )}
            {result?.effects.warnings.map((w) => (
              <Notice key={w} tone="amber">
                {w}
              </Notice>
            ))}
            <div className="grid items-start gap-5 lg:grid-cols-3">
              <div className="space-y-5 lg:col-span-2">
                <Section title="Engagement">
                  <dl className="space-y-2">
                    {[
                      ['Last activity', p.engagement.lastActivityAt],
                      ['Last successful contact', p.engagement.lastSuccessfulContactAt],
                      ['Last attempt', p.engagement.lastAttemptAt],
                    ].map(([name, time]) => (
                      <div className="flex flex-wrap justify-between gap-2" key={name}>
                        <dt>{name}</dt>
                        <dd className="font-mono text-xs">{formatDateTime(time)}</dd>
                      </div>
                    ))}
                  </dl>
                  {p.engagement.state === 'DORMANT' && (
                    <p>
                      Failed calls: {p.engagement.failedAttemptsSinceDormant} of {p.engagement.unreachableAfter}
                    </p>
                  )}
                  {p.engagement.cooldownUntil && Date.parse(p.engagement.cooldownUntil) > Date.now() && (
                    <Notice tone="amber">Cooling off until {formatDateTime(p.engagement.cooldownUntil)}</Notice>
                  )}
                  {p.engagement.closure && (
                    <Notice tone="rose">
                      Closed: {label(p.engagement.closure.reason)} on {formatDateTime(p.engagement.closure.closedAt)}{' '}
                      <CopyId id={p.engagement.closure.closureId} />
                    </Notice>
                  )}
                </Section>
                {p.nextBestAction && (
                  <Section title="Next best action">
                    <p>{p.nextBestAction.why}</p>
                    <Button onClick={() => setTarget({ clientId, ...p.nextBestAction })}>Log attempt</Button>
                  </Section>
                )}
                <Section title="Campaign memberships">
                  {p.campaigns.map((c) => (
                    <div key={c.campaignId} className="space-y-2 border-b border-line-subtle pb-4">
                      <div className="flex flex-wrap justify-between gap-2">
                        <Link className="font-semibold hover:underline" to={`/app/outreach/campaigns/${c.campaignId}`}>
                          {c.name}
                        </Link>
                        <span className="flex items-center gap-2 text-xs text-ink-secondary">
                          Membership <Status value={c.status} />
                        </span>
                      </div>
                      <p className="text-xs text-ink-secondary">
                        {label(c.kind)} · {c.statusReason}
                      </p>
                      {c.availableFrom && <p className="font-mono text-xs">Available from {formatDateTime(c.availableFrom)}</p>}
                      <p className="font-mono text-xs">
                        Attempts {c.attemptsUsed}/{c.attemptCap}
                      </p>
                      <PriorityCell priority={c.priority} />
                    </div>
                  ))}
                </Section>
              </div>
              <aside className="space-y-5">
                <Section title="Contact details">
                  {contacts.data ? (
                    <>
                      <p>{contacts.data.phoneNumber}</p>
                      <p className="break-all">{contacts.data.email}</p>
                      <p>
                        {[contacts.data.address, contacts.data.city, contacts.data.state, contacts.data.postalCode, contacts.data.country]
                          .filter(Boolean)
                          .join(', ')}
                      </p>
                    </>
                  ) : (
                    <p className="text-sm text-ink-secondary">
                      {contacts.isPending ? 'Loading contact details…' : 'Contact details unavailable'}
                    </p>
                  )}
                  <p className="text-xs text-ink-muted">Profile data as of {formatDateTime(p.client.snapshotSyncedAt)}</p>
                </Section>
                <Section title="Channels">
                  {p.channels.map((c) => (
                    <p key={c.channel}>
                      {c.allowed ? '✓' : '✕'} {label(c.channel)}
                      {c.reason && <span className="block text-xs text-ink-secondary">{c.reason}</span>}
                    </p>
                  ))}
                </Section>
                <Section title="Limits">
                  <p>
                    {p.limits.outboundInWindow} of {p.limits.rollingLimit} outbound contacts in {p.limits.rollingWindowDays} days
                  </p>
                  <p>Contacted today: {p.limits.contactedToday ? 'yes' : 'no'}</p>
                  {p.limits.nextAllowedAt && <p className="font-mono text-xs">Next allowed {formatDateTime(p.limits.nextAllowedAt)}</p>}
                </Section>
                {p.openCallback && (
                  <Section title="Open callback">
                    <p className={p.openCallback.overdue ? 'text-rose-600' : ''}>
                      {p.openCallback.overdue ? 'Overdue · ' : ''}
                      {formatDateTime(p.openCallback.dueAt)}
                    </p>
                    <p>{p.openCallback.campaignName}</p>
                    <Button loading={cancel.isPending} onClick={() => cancel.mutate(p.openCallback!.callbackId)}>
                      Cancel callback
                    </Button>
                    {cancel.error && <OutreachError error={cancel.error} />}
                  </Section>
                )}
              </aside>
            </div>
            <Section title="Transactions">
              <p className="mb-4 text-sm text-ink-secondary">
                Banking history from Client Management. Engagement is based on contact history.
              </p>
              <TransactionPanel key={clientId} scope={{ kind: 'client', id: clientId }} />
            </Section>
            <Section title="Attempt history">
              <div className="grid gap-3 sm:grid-cols-3">
                <SelectField
                  label="Campaign filter"
                  value={filters.campaignId ?? ''}
                  options={[{ value: '', label: 'All campaigns' }, ...p.campaigns.map((c) => ({ value: c.campaignId, label: c.name }))]}
                  onChange={(e) => filter({ campaignId: e.target.value || undefined })}
                />
                <SelectField
                  label="Outcome filter"
                  value={filters.outcome ?? ''}
                  options={[{ value: '', label: 'All outcomes' }, ...options(outcomes)]}
                  onChange={(e) => filter({ outcome: (e.target.value || undefined) as AttemptQuery['outcome'] })}
                />
                <SelectField
                  label="Channel filter"
                  value={filters.channel ?? ''}
                  options={[{ value: '', label: 'All channels' }, ...options(channels)]}
                  onChange={(e) => filter({ channel: (e.target.value || undefined) as AttemptQuery['channel'] })}
                />
                <TextField
                  label="History from (SGT)"
                  type="date"
                  onChange={(e) => filter({ from: e.target.value ? `${e.target.value}T00:00:00+08:00` : undefined })}
                />
                <TextField
                  label="History to (SGT)"
                  type="date"
                  onChange={(e) => filter({ to: e.target.value ? `${e.target.value}T23:59:59+08:00` : undefined })}
                />
              </div>
              <QueryView query={history}>
                {(h) => (
                  <>
                    <div className="space-y-3">
                      {h.items.map((a) => (
                        <article key={a.attemptId} className="space-y-2 rounded-lg border border-line p-4">
                          <div className="flex flex-wrap justify-between gap-2">
                            <span className="font-mono text-xs">{formatDateTime(a.occurredAt)}</span>
                            <Status value={a.outcome} />
                          </div>
                          <p>
                            {label(a.direction)} · {label(a.channel)} · {label(a.purpose)} · {a.campaign?.name ?? '—'} · #
                            {a.attemptNumberInCampaign ?? '—'}
                          </p>
                          <p className="font-mono text-xs">
                            Duration {formatDuration(a.durationSec)} · Priority at contact{' '}
                            {a.priorityAtContact ? `${a.priorityAtContact.score} · ${label(a.priorityAtContact.tier)}` : '—'}
                          </p>
                          {a.backdated && <Notice tone="amber">Backdated</Notice>}
                          {a.notes && (
                            <details>
                              <summary className="cursor-pointer truncate">Notes: {a.notes.slice(0, 70)}</summary>
                              <p className="whitespace-pre-wrap break-words">{a.notes}</p>
                            </details>
                          )}
                          {a.ruleOverrides.map((r) => (
                            <Notice key={r} tone="amber">
                              {label(r)}
                            </Notice>
                          ))}
                        </article>
                      ))}
                      {!h.items.length && (
                        <EmptyState title="No attempts in this range" message="Change the filters to see other attempts." />
                      )}
                    </div>
                    <Pager page={h.page} onPage={(page) => setFilters({ ...filters, page })} />
                  </>
                )}
              </QueryView>
            </Section>
            <Section title="Timeline">
              <SelectField
                label="Timeline type"
                value={type}
                options={[{ value: '', label: 'All events' }, ...options(['ATTEMPT', 'TRANSITION', 'CALLBACK', 'CLOSURE'])]}
                onChange={(e) => {
                  setType(e.target.value as TimelineType | '');
                  setTimelinePage(0);
                }}
              />
              <QueryView query={timeline}>
                {(t) => (
                  <>
                    <ol className="space-y-5 border-l border-line pl-4">
                      {t.items.map((e) => (
                        <li key={`${e.type}-${e.refId}`}>
                          <p className="font-mono text-xs text-ink-secondary">{formatDateTime(e.at)}</p>
                          <p className="font-semibold">{e.title}</p>
                          <p className="text-sm text-ink-secondary">{e.detail}</p>
                        </li>
                      ))}
                    </ol>
                    {!t.items.length && (
                      <EmptyState title="No timeline events" message="Events will appear here as outreach activity is recorded." />
                    )}
                    <Pager page={t.page} onPage={setTimelinePage} />
                  </>
                )}
              </QueryView>
            </Section>
          </>
        )}
      </QueryView>
      {target && <LogAttemptDialog target={target} onClose={() => setTarget(null)} onLogged={setResult} />}
    </Frame>
  );
}
