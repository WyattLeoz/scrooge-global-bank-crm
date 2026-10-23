import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { BarChart, Bar, XAxis, YAxis, Tooltip, ResponsiveContainer } from 'recharts';
import { API_MODE } from '@/api/http';
import { outreach } from '@/api/outreach';
import type { StatsGroup } from '@/api/outreachTypes';
import { formatRate, label } from '@/lib/outreachLabels';
import { TextField } from '@/components/ui/Field';
import { Notice, EmptyState } from '@/components/ui/misc';
import { Metrics, QueryView, Section } from './shared';
function Breakdown({ title, rows }: { title: string; rows: StatsGroup[] }) {
  return (
    <Section title={title}>
      <div className="outreach-table">
        <table>
          <caption className="sr-only">{title}</caption>
          <thead>
            <tr>
              <th>Group</th>
              <th>Contacted</th>
              <th>Converted</th>
              <th>Rate</th>
            </tr>
          </thead>
          <tbody>
            {rows.map((r) => (
              <tr key={r.key}>
                <td data-label="Group">{label(r.key)}</td>
                <td data-label="Contacted" className="font-mono tnum">
                  {r.contacted}
                </td>
                <td data-label="Converted" className="font-mono tnum">
                  {r.converted}
                </td>
                <td data-label="Rate" className="font-mono tnum">
                  {formatRate(r.conversionRate)}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
        {!rows.length && <EmptyState title="No results yet" message="Results appear when outreach is recorded in this period." />}
      </div>
    </Section>
  );
}
export function StatsPanel({ campaignId }: { campaignId: string }) {
  const [from, setFrom] = useState(''),
    [to, setTo] = useState('');
  const query = useQuery({
    queryKey: ['outreach', 'campaign', campaignId, 'stats', from, to],
    queryFn: () =>
      outreach.stats(campaignId, { from: from ? `${from}T00:00:00+08:00` : undefined, to: to ? `${to}T23:59:59+08:00` : undefined }),
    enabled: !from || !to || from <= to,
  });
  return (
    <div className="space-y-5">
      {API_MODE === 'mock' && (
        <p className="text-xs text-ink-legal">
          Sample statistics are shown in mock mode. Date ranges are evaluated by the connected service.
        </p>
      )}
      <div className="grid max-w-xl gap-3 sm:grid-cols-2">
        <TextField label="From (SGT)" type="date" value={from} onChange={(e) => setFrom(e.target.value)} />
        <TextField
          label="To (SGT)"
          type="date"
          value={to}
          min={from}
          error={from && to && from > to ? 'End must be on or after start' : undefined}
          onChange={(e) => setTo(e.target.value)}
        />
      </div>
      <QueryView query={query}>
        {(s) => (
          <>
            <Section title={s.scope === 'OWN_ATTEMPTS' ? 'My results' : 'All-agent results'}>
              <p className="text-lg font-semibold">{s.headline.text ?? 'Not enough data for a tier comparison yet'}</p>
              <p className="text-xs text-ink-secondary">
                High-tier conversion {formatRate(s.headline.highRate)}, low-tier {formatRate(s.headline.lowRate)}
              </p>
            </Section>
            <Metrics
              values={{
                Targeted: s.targeted,
                'Eligible now': s.eligibleNow,
                Contacted: s.contacted,
                Reached: s.reached,
                Conversions: s.conversions,
                'Contact rate': formatRate(s.contactRate),
                'Conversion rate': formatRate(s.conversionRate),
                'Avg attempts / conversion': s.avgAttemptsPerConversion?.toFixed(1),
              }}
            />
            <div className="grid gap-4 xl:grid-cols-2">
              <Section title="Contact funnel">
                <div
                  role="img"
                  className="h-64"
                  aria-label={`Contact funnel: ${Object.entries(s.funnel)
                    .map(([name, value]) => `${name} ${value}`)
                    .join(', ')}`}
                >
                  <ResponsiveContainer width="100%" height="100%">
                    <BarChart layout="vertical" data={Object.entries(s.funnel).map(([name, value]) => ({ name, value }))}>
                      <XAxis
                        tick={{ fontSize: 11, fill: 'var(--color-ink-secondary)' }}
                        axisLine={false}
                        tickLine={false}
                        type="number"
                        allowDecimals={false}
                      />
                      <YAxis
                        tick={{ fontSize: 11, fill: 'var(--color-ink-secondary)' }}
                        axisLine={false}
                        tickLine={false}
                        type="category"
                        dataKey="name"
                        width={85}
                      />
                      <Tooltip />
                      <Bar dataKey="value" fill="var(--color-brand)" isAnimationActive={false} />
                    </BarChart>
                  </ResponsiveContainer>
                </div>
              </Section>
              <Section title="Tier conversion rates">
                <div
                  role="img"
                  className="h-64"
                  aria-label={`Conversion by tier: ${s.byTier.map((r) => `${label(r.key)} ${formatRate(r.conversionRate)}`).join(', ')}`}
                >
                  <ResponsiveContainer width="100%" height="100%">
                    <BarChart
                      data={s.byTier.map((r) => ({ name: label(r.key), rate: r.conversionRate == null ? null : r.conversionRate * 100 }))}
                    >
                      <XAxis tick={{ fontSize: 11, fill: 'var(--color-ink-secondary)' }} axisLine={false} tickLine={false} dataKey="name" />
                      <YAxis tick={{ fontSize: 11, fill: 'var(--color-ink-secondary)' }} axisLine={false} tickLine={false} unit="%" />
                      <Tooltip />
                      <Bar dataKey="rate" fill="var(--color-emerald-500)" isAnimationActive={false} />
                    </BarChart>
                  </ResponsiveContainer>
                </div>
              </Section>
            </div>
            <Breakdown title="Conversion by priority tier" rows={s.byTier} />
            <div className="grid gap-4 lg:grid-cols-2">
              <Breakdown title="By channel" rows={s.byChannel} />
              <Breakdown title="By age band" rows={s.byAgeBand} />
              {s.scope === 'ALL_AGENTS' && <Breakdown title="By agent" rows={s.byAgent} />}
              <Section title="Limits and overrides">
                {Object.entries({ ...s.limits, ...s.ruleOverrides }).map(([k, v]) => (
                  <p key={k} className="flex justify-between gap-3">
                    <span>{label(k)}</span>
                    <span className="font-mono">{v}</span>
                  </p>
                ))}
              </Section>
            </div>
            <Section title="Compliance">
              <Notice tone={s.compliance.outboundAfterClosure === 0 ? 'emerald' : 'rose'}>
                {s.compliance.outboundAfterClosure === 0 ? '0 — compliant' : `${s.compliance.outboundAfterClosure} — Investigate`} outbound
                contacts after closure
              </Notice>
              <p>
                Blocked closed contacts: <span className="font-mono">{s.compliance.blockedClosedContacts}</span>
              </p>
            </Section>
          </>
        )}
      </QueryView>
    </div>
  );
}
