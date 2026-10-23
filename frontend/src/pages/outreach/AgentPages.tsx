import { useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { outreach } from '@/api/outreach';
import type { ActionKind, MembershipStatus, PriorityTier } from '@/api/outreachTypes';
import { Frame, Metrics, Pager, QueryView, Section, Status } from '@/components/outreach/shared';
import { QueueTable } from '@/components/outreach/QueueTable';
import { LogAttemptDialog, queueTarget, type LogTarget } from '@/components/outreach/LogAttemptDialog';
import { StatsPanel } from '@/components/outreach/StatsPanel';
import { SelectField } from '@/components/ui/Field';
import { Tabs } from '@/components/ui/Tabs';
import { EmptyState } from '@/components/ui/misc';
import { formatDate } from '@/lib/format';
import { label, membershipStatuses, options } from '@/lib/outreachLabels';
export function TodayPage() {
  const [kind, setKind] = useState<ActionKind | ''>(''),
    [target, setTarget] = useState<LogTarget | null>(null);
  const summary = useQuery({ queryKey: ['outreach', 'summary'], queryFn: outreach.summary });
  const queue = useQuery({ queryKey: ['outreach', 'queue', kind], queryFn: () => outreach.today({ kind: kind || undefined, limit: 50 }) });
  return (
    <Frame title="Today" description="Your next conversations, in priority order.">
      <QueryView query={summary}>
        {(s) => (
          <>
            <Metrics
              values={{
                'Eligible clients': s.totals.eligibleClients,
                'Callbacks due today': s.totals.callbacksDueToday,
                'Contacted this week': s.totals.contactedThisWeek,
                'Converted this week': s.totals.convertedThisWeek,
              }}
            />
            <div className="grid gap-3 md:grid-cols-3">
              {s.campaigns.map((c) => (
                <Section key={c.campaignId} title={label(c.kind)}>
                  <Link to={`/app/outreach/campaigns/${c.campaignId}`} className="font-semibold hover:underline">
                    {c.name}
                  </Link>
                  <p className="text-xs text-ink-secondary">Ends {formatDate(c.endDate)}</p>
                  <p className="font-mono text-xs">
                    {c.myCounts.eligible} eligible · {c.myCounts.highTier} high · {c.myCounts.converted} converted
                  </p>
                </Section>
              ))}
            </div>
          </>
        )}
      </QueryView>
      <div className="flex flex-wrap items-end justify-between gap-4">
        <div>
          <h2 className="text-sm font-semibold">Your queue</h2>
          <p className="mt-1 text-xs text-ink-secondary">Callbacks and outreach ranked by the service.</p>
        </div>
        <SelectField
          className="w-full sm:w-56"
          label="Queue kind"
          value={kind}
          options={[{ value: '', label: 'All' }, ...options(['CALLBACK', 'CAMPAIGN_CALL', 'REACTIVATION', 'CHECK_IN'])]}
          onChange={(e) => setKind(e.target.value as ActionKind | '')}
        />
      </div>
      <QueryView query={queue}>{(q) => <QueueTable items={q.items} onLog={(r) => setTarget(queueTarget(r))} />}</QueryView>
      {target && <LogAttemptDialog target={target} onClose={() => setTarget(null)} />}
    </Frame>
  );
}
export function CampaignsPage() {
  const [ended, setEnded] = useState(false);
  const query = useQuery({ queryKey: ['outreach', 'campaign', 'list', ended], queryFn: () => outreach.campaigns(ended) });
  return (
    <Frame title="Campaigns" description="Explore campaigns and your progress.">
      <label className="flex gap-2 text-sm">
        <input type="checkbox" checked={ended} onChange={(e) => setEnded(e.target.checked)} />
        Show ended
      </label>
      <QueryView query={query}>
        {(rows) => (
          <div className="outreach-table">
            <table>
              <caption className="sr-only">Outreach campaigns</caption>
              <thead>
                <tr>
                  {['Campaign', 'Status', 'Dates', 'Cap', 'My counts'].map((h) => (
                    <th scope="col" key={h}>
                      {h}
                    </th>
                  ))}
                </tr>
              </thead>
              <tbody>
                {rows.map((c) => (
                  <tr key={c.campaignId}>
                    <td data-label="Campaign">
                      <Link className="font-semibold hover:underline" to={`/app/outreach/campaigns/${c.campaignId}`}>
                        {c.name}
                      </Link>
                      <p className="text-xs">
                        {label(c.kind)} · {label(c.product)}
                      </p>
                    </td>
                    <td data-label="Status">
                      <Status value={c.status} />
                    </td>
                    <td data-label="Dates" className="font-mono text-xs">
                      {formatDate(c.startDate)} – {formatDate(c.endDate)}
                    </td>
                    <td data-label="Cap">{c.attemptCap}</td>
                    <td data-label="My counts">
                      <p>
                        {c.myCounts.eligible} eligible · {c.myCounts.highTier} high · {c.myCounts.converted} converted
                      </p>
                      <p className="text-xs text-ink-secondary">
                        {c.myCounts.limited} limited · {c.myCounts.callbacksDueToday} callbacks today · {c.myCounts.contactedThisWeek}{' '}
                        contacted this week
                      </p>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
            {!rows.length && <EmptyState title="No campaigns available" message="Include ended campaigns or check back later." />}
          </div>
        )}
      </QueryView>
    </Frame>
  );
}
export function CampaignDashboardPage() {
  const { campaignId = '' } = useParams();
  const [status, setStatus] = useState<MembershipStatus>('ELIGIBLE'),
    [tier, setTier] = useState<PriorityTier | ''>(''),
    [page, setPage] = useState(0),
    [tab, setTab] = useState('queue'),
    [target, setTarget] = useState<LogTarget | null>(null);
  const detail = useQuery({ queryKey: ['outreach', 'campaign', campaignId, 'detail'], queryFn: () => outreach.campaign(campaignId) });
  const queue = useQuery({
    queryKey: ['outreach', 'campaign', campaignId, 'queue', status, tier, page],
    queryFn: () => outreach.campaignQueue(campaignId, { status, tier: tier || undefined, page, size: 20 }),
    enabled: tab === 'queue',
  });
  return (
    <Frame title={detail.data?.campaign.name ?? 'Campaign'}>
      <QueryView query={detail}>
        {(d) => (
          <Section title="Who qualifies">
            <Status value={d.campaign.status} />
            <p>{d.campaign.description}</p>
            <p className="font-mono text-xs">
              {formatDate(d.campaign.startDate)} – {formatDate(d.campaign.endDate)} · Cap {d.campaign.attemptCap}
            </p>
            <ul>
              {d.criteria.map((c) => (
                <li key={c}>{c}</li>
              ))}
            </ul>
            {d.productFit.map((p) => (
              <p key={p}>Ranks higher if: {p}</p>
            ))}
          </Section>
        )}
      </QueryView>
      <Tabs
        label="Campaign workspace"
        value={tab}
        onChange={setTab}
        options={[
          { value: 'queue', label: 'Ranked list' },
          { value: 'stats', label: 'My results' },
        ]}
      />
      <div role="tabpanel" id={`panel-${tab}`} aria-labelledby={`tab-${tab}`} className="space-y-5">
        {tab === 'stats' ? (
          <StatsPanel campaignId={campaignId} />
        ) : (
          <>
            <div className="grid gap-3 sm:grid-cols-2">
              <SelectField
                label="Membership status"
                value={status}
                options={options(membershipStatuses)}
                onChange={(e) => {
                  setStatus(e.target.value as MembershipStatus);
                  setPage(0);
                }}
              />
              <SelectField
                label="Priority tier"
                value={tier}
                options={[{ value: '', label: 'Any tier' }, ...options(['HIGH', 'MEDIUM', 'LOW'])]}
                onChange={(e) => {
                  setTier(e.target.value as PriorityTier | '');
                  setPage(0);
                }}
              />
            </div>
            <QueryView query={queue}>
              {(q) => (
                <>
                  <QueueTable items={q.items} onLog={(r) => setTarget(queueTarget(r))} />
                  <Pager page={q.page} onPage={setPage} />
                </>
              )}
            </QueryView>
          </>
        )}
      </div>
      {target && <LogAttemptDialog target={target} onClose={() => setTarget(null)} />}
    </Frame>
  );
}
