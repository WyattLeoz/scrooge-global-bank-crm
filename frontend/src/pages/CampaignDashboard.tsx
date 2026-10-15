import { useMemo } from 'react';
import { useParams } from 'react-router-dom';
import { CartesianGrid, Legend, Line, LineChart, ReferenceDot, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts';
import { LifecyclePageFrame as AppShell } from '../components/layout/LifecyclePageFrame';
import { MetricCard } from '../components/ui/MetricCard';
import { TableContainer, THead, Th, Tr, Td } from '../components/ui/LifecycleTable';
import { useStore } from '../api/lifecycle';
import type { Channel, Outcome } from '../lifecycleTypes';

const CONVERTING_OUTCOMES: Outcome[] = ['Converted'];
const SUCCESS: Outcome[] = ['Connected', 'Interested', 'Converted', 'Callback Requested', 'Not Interested'];

export function CampaignDashboard() {
  const { campaignId } = useParams<{ campaignId: string }>();
  const { campaigns, campaignStats, interactions, agents } = useStore();

  const campaign = campaigns.find((c) => c.id === campaignId);
  const stats = campaignStats.find((s) => s.campaignId === campaignId);
  const campaignInteractions = useMemo(() => interactions.filter((i) => i.campaignId === campaignId), [interactions, campaignId]);

  const attemptedClients = new Set(campaignInteractions.map((i) => i.clientId));
  const convertedClients = new Set(campaignInteractions.filter((i) => i.outcome === 'Converted').map((i) => i.clientId));
  const successfulAttempts = campaignInteractions.filter((i) => SUCCESS.includes(i.outcome)).length;
  const observedContactRate = campaignInteractions.length ? successfulAttempts / campaignInteractions.length : 0;
  const observedConversionRate = attemptedClients.size ? convertedClients.size / attemptedClients.size : 0;
  const attemptsPerConversion = convertedClients.size ? (campaignInteractions.length / convertedClients.size).toFixed(1) : '—';
  const chartData = useMemo(() => {
    if (!stats) return [];
    return stats.gains.map((g) => ({
      pctCalled: g.pctCalled,
      model: g.pctConversionsModel,
      random: g.pctCalled,
    }));
  }, [stats]);

  const top20 = stats?.gains.find((g) => g.pctCalled === 20)?.pctConversionsModel ?? 0;
  const lift = top20 > 0 ? (top20 / 20).toFixed(1) : '0';

  const byAgent = useMemo(() => {
    const map = new Map<string, { contacted: number; converted: number }>();
    for (const i of campaignInteractions) {
      const entry = map.get(i.agentId) ?? { contacted: 0, converted: 0 };
      entry.contacted += 1;
      if (CONVERTING_OUTCOMES.includes(i.outcome)) entry.converted += 1;
      map.set(i.agentId, entry);
    }
    return Array.from(map.entries()).map(([agentId, v]) => ({
      agentId,
      name: agents.find((a) => a.id === agentId)?.name ?? agentId,
      ...v,
      rate: v.contacted ? v.converted / v.contacted : 0,
    }));
  }, [campaignInteractions, agents]);

  const byChannel = useMemo(() => {
    const map = new Map<Channel, { contacted: number; converted: number }>();
    for (const i of campaignInteractions) {
      const entry = map.get(i.channel) ?? { contacted: 0, converted: 0 };
      entry.contacted += 1;
      if (CONVERTING_OUTCOMES.includes(i.outcome)) entry.converted += 1;
      map.set(i.channel, entry);
    }
    return Array.from(map.entries()).map(([channel, v]) => ({
      channel,
      ...v,
      rate: v.contacted ? v.converted / v.contacted : 0,
    }));
  }, [campaignInteractions]);

  if (!campaign) {
    return (
      <AppShell breadcrumb="Campaigns / Not found">
        <p className="text-sm text-slate-500">Campaign not found.</p>
      </AppShell>
    );
  }

  return (
    <AppShell breadcrumb={`Campaigns / ${campaign.name}`}>
      <h1 className="text-2xl font-semibold tracking-[-0.035em] text-ink">{campaign.name}</h1>

      <p className="mt-2 text-xs text-slate-500">Observed demo interactions · fictional data</p>
      <div className="mt-6 grid grid-cols-2 lg:grid-cols-4 gap-4">
        <MetricCard label="Contacted" value={String(attemptedClients.size)} />
        <MetricCard label="Contact rate" value={`${Math.round(observedContactRate * 100)}%`} />
        <MetricCard label="Conversion rate" value={`${Math.round(observedConversionRate * 100)}%`} />
        <MetricCard label="Avg attempts / conversion" value={attemptsPerConversion} />
      </div>

      {stats ? (
        <>
          <div className="mt-8 text-xs font-medium text-slate-500">Seeded offline model evaluation · illustrative demo data</div>
          <div className="mt-2 text-2xl font-semibold tracking-tight text-ink leading-snug">
            Calling the top 20% captures {top20}% of conversions ({lift}× random)
          </div>

          <div className="mt-4 h-80 bg-white border border-slate-200 rounded-lg p-4">
            <ResponsiveContainer width="100%" height="100%">
              <LineChart data={chartData} margin={{ top: 10, right: 20, left: 0, bottom: 10 }}>
                <CartesianGrid stroke="#F1F5F9" />
                <XAxis
                  dataKey="pctCalled"
                  tick={{ fontSize: 11, fill: '#94A3B8' }}
                  tickFormatter={(v) => `${v}%`}
                  axisLine={{ stroke: '#E2E8F0' }}
                  tickLine={false}
                ></XAxis>
                <YAxis
                  tick={{ fontSize: 11, fill: '#94A3B8' }}
                  tickFormatter={(v) => `${v}%`}
                  axisLine={{ stroke: '#E2E8F0' }}
                  tickLine={false}
                  width={40}
                />
                <Tooltip formatter={(v) => `${v}%`} />
                <Legend wrapperStyle={{ fontSize: 12 }} />
                <Line
                  type="monotone"
                  dataKey="model"
                  name="Ranked by score"
                  stroke="#0F172A"
                  strokeWidth={2}
                  dot={false}
                  isAnimationActive={false}
                />
                <Line
                  type="monotone"
                  dataKey="random"
                  name="Random calling"
                  stroke="#94A3B8"
                  strokeWidth={1.5}
                  strokeDasharray="4 4"
                  dot={false}
                  isAnimationActive={false}
                />
                <ReferenceDot x={20} y={top20} r={5} fill="#0F172A" stroke="white" strokeWidth={2} />
              </LineChart>
            </ResponsiveContainer>
            <div className="text-center text-[11px] text-slate-400 mt-1">% of clients called</div>
          </div>
        </>
      ) : null}
      {campaignInteractions.length === 0 && (
        <p className="mt-8 rounded-lg border border-slate-200 bg-white p-8 text-sm text-slate-500">
          No interactions recorded for this campaign yet. Observed metrics will appear as interactions are added.
        </p>
      )}
      {campaignInteractions.length > 0 && (
        <div className="mt-8 grid md:grid-cols-2 gap-6">
          <div>
            <h2 className="text-sm font-semibold text-ink mb-3">Observed attempts by agent</h2>
            <TableContainer>
              <table className="w-full border-collapse">
                <THead>
                  <tr>
                    <Th>Agent</Th>
                    <Th>Attempts</Th>
                    <Th>Converted</Th>
                    <Th>Rate</Th>
                  </tr>
                </THead>
                <tbody>
                  {byAgent.map((a) => (
                    <Tr key={a.agentId}>
                      <Td className="text-sm text-slate-700">{a.name}</Td>
                      <Td className="text-sm font-mono tnum text-slate-600">{a.contacted}</Td>
                      <Td className="text-sm font-mono tnum text-slate-600">{a.converted}</Td>
                      <Td className="text-sm font-mono tnum text-slate-600">{Math.round(a.rate * 100)}%</Td>
                    </Tr>
                  ))}
                </tbody>
              </table>
            </TableContainer>
          </div>
          <div>
            <h2 className="text-sm font-semibold text-ink mb-3">Observed attempts by channel</h2>
            <TableContainer>
              <table className="w-full border-collapse">
                <THead>
                  <tr>
                    <Th>Channel</Th>
                    <Th>Attempts</Th>
                    <Th>Converted</Th>
                    <Th>Rate</Th>
                  </tr>
                </THead>
                <tbody>
                  {byChannel.map((c) => (
                    <Tr key={c.channel}>
                      <Td className="text-sm text-slate-700">{c.channel}</Td>
                      <Td className="text-sm font-mono tnum text-slate-600">{c.contacted}</Td>
                      <Td className="text-sm font-mono tnum text-slate-600">{c.converted}</Td>
                      <Td className="text-sm font-mono tnum text-slate-600">{Math.round(c.rate * 100)}%</Td>
                    </Tr>
                  ))}
                </tbody>
              </table>
            </TableContainer>
          </div>
        </div>
      )}
    </AppShell>
  );
}
