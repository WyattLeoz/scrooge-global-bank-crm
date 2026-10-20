import { useMemo, useState } from 'react';
import { useParams } from 'react-router-dom';
import { AlertTriangle, ArrowUp, ArrowDown, Phone, Mail, MessageSquare, Building2 } from 'lucide-react';
import clsx from 'clsx';
import { LifecyclePageFrame as AppShell } from '../components/layout/LifecyclePageFrame';
import { RecordInteraction } from '../components/RecordInteraction';
import { Card } from '../components/ui/LifecycleCard';
import { StateBadge } from '../components/ui/StateBadge';
import { Badge } from '../components/ui/LifecycleBadge';
import { Button } from '../components/ui/LifecycleButton';
import { useStore, formatDate, formatDateTime } from '../api/lifecycle';
import type { Channel } from '../lifecycleTypes';

const channelIcon: Record<Channel, typeof Phone> = {
  Phone,
  Email: Mail,
  SMS: MessageSquare,
  Branch: Building2,
};

type TimelineFilter = 'All' | 'State changes' | 'Interactions';

function monogram(name: string) {
  return name
    .split(' ')
    .map((n) => n[0])
    .slice(0, 2)
    .join('');
}

export function ClientPage() {
  const { clientId } = useParams<{ clientId: string }>();
  const { getClient, getClientTimeline, getScoreFor, campaigns, agents, getOutreachBlock, readOnly } = useStore();
  const [timelineFilter, setTimelineFilter] = useState<TimelineFilter>('All');
  const [recording, setRecording] = useState(false);

  const client = clientId ? getClient(clientId) : undefined;
  const activeCampaign = campaigns.find((c) => c.id === 'camp-fd-12mo');
  const block = client ? getOutreachBlock(client.id) : undefined;
  const score = client && activeCampaign ? getScoreFor(client.id, activeCampaign.id) : undefined;

  const timeline = useMemo(() => (clientId ? getClientTimeline(clientId) : []), [clientId, getClientTimeline]);
  const visibleTimeline = timeline.filter((entry) => {
    if (timelineFilter === 'All') return true;
    if (timelineFilter === 'State changes') return entry.type === 'transition';
    return entry.type === 'interaction';
  });

  if (!client) {
    return (
      <AppShell breadcrumb="Clients / Not found">
        <p className="text-sm text-slate-500">Client not found.</p>
      </AppShell>
    );
  }

  return (
    <AppShell
      breadcrumb={`Clients / ${client.name} [${client.id}]`}
      actions={
        !readOnly &&
        !block && (
          <Button size="sm" onClick={() => setRecording(true)}>
            Record interaction
          </Button>
        )
      }
    >
      {block && (
        <div className="mb-5 rounded-lg border border-[#FECDD3] bg-[#FFF1F2] px-4 py-3 flex items-center gap-2 text-[#E11D48] text-sm">
          <AlertTriangle size={16} className="shrink-0" />
          {block}
        </div>
      )}

      <Card className="p-5">
        <div className="flex flex-wrap items-start justify-between gap-4">
          <div className="flex items-center gap-3">
            <div className="w-9 h-9 rounded-lg bg-brand text-white flex items-center justify-center text-sm font-semibold">
              {monogram(client.name)}
            </div>
            <div>
              <div className="flex items-center gap-2">
                <span className="text-lg font-semibold text-ink">{client.name}</span>
                <StateBadge state={client.state} />
              </div>
              <div className="text-xs font-mono tnum text-slate-400 mt-0.5">{client.id}</div>
            </div>
          </div>
        </div>
        <div className="mt-4 grid grid-cols-2 md:grid-cols-4 gap-4 text-sm">
          <div>
            <div className="text-[11px] uppercase tracking-wider text-slate-400">Age band</div>
            <div className="text-ink mt-0.5">{client.ageBand}</div>
          </div>
          <div>
            <div className="text-[11px] uppercase tracking-wider text-slate-400">Outreach state</div>
            <div className="text-ink mt-0.5">{client.state}</div>
          </div>
          <div>
            <div className="text-[11px] uppercase tracking-wider text-slate-400">Initial deposit band</div>
            <div className="text-ink mt-0.5 font-mono tnum">{client.initialDepositBand}</div>
          </div>
          <div>
            <div className="text-[11px] uppercase tracking-wider text-slate-400">Assigned agent</div>
            <div className="text-ink mt-0.5">{agents.find((a) => a.id === client.assignedAgentId)?.name ?? 'Unassigned'}</div>
          </div>
        </div>
      </Card>

      <div className="mt-4 grid grid-cols-2 md:grid-cols-4 gap-4">
        <Card className="p-4">
          <div className="text-[11px] uppercase tracking-wider text-slate-400">Last attempt</div>
          <div className="mt-1 font-mono tnum text-sm text-ink">{client.lastAttempt ? formatDate(client.lastAttempt) : 'No attempts'}</div>
        </Card>
        <Card className="p-4">
          <div className="text-[11px] uppercase tracking-wider text-slate-400">Last successful contact</div>
          <div className="mt-1 font-mono tnum text-sm text-ink">
            {client.lastSuccessfulContact ? formatDate(client.lastSuccessfulContact) : 'Never contacted'}
          </div>
        </Card>
        <Card className="p-4">
          <div className="text-[11px] uppercase tracking-wider text-slate-400">Failed contacts</div>
          <div className="mt-1 font-mono tnum text-sm text-ink">{client.failedContactCount}</div>
        </Card>
        <Card className="p-4">
          <div className="text-[11px] uppercase tracking-wider text-slate-400">Cooldown until</div>
          <div className="mt-1 font-mono tnum text-sm text-ink">{client.cooldownUntil ? formatDate(client.cooldownUntil) : '—'}</div>
        </Card>
      </div>

      {score && (
        <Card className="mt-4 p-5">
          <div className="flex items-center justify-between">
            <div className="text-xs font-medium text-slate-600">Demo conversion score — {activeCampaign?.name}</div>
            {score.estimated && (
              <Badge tone="amber" dot={false}>
                Estimated
              </Badge>
            )}
          </div>
          <div className="mt-2 flex items-baseline gap-3">
            <span className="font-mono tnum text-3xl font-semibold text-ink">{Math.round(score.probability * 100)}%</span>
            <span className="font-mono tnum text-xs text-slate-400">Illustrative · model target {score.modelVersion}</span>
          </div>
          <div className="mt-3 flex flex-wrap gap-2">
            {score.reasons.map((r, i) => (
              <span
                key={i}
                className={clsx(
                  'inline-flex items-center gap-1 rounded-full border px-2.5 py-1 text-xs',
                  r.direction === 'up' ? 'bg-[#ECFDF5] text-[#047857] border-[#A7F3D0]' : 'bg-[#FFF1F2] text-[#E11D48] border-[#FECDD3]',
                )}
              >
                {r.direction === 'up' ? <ArrowUp size={11} /> : <ArrowDown size={11} />}
                {r.text}
              </span>
            ))}
          </div>
        </Card>
      )}

      <div className="mt-6">
        <div className="flex items-center justify-between">
          <h2 className="text-sm font-semibold text-ink">Timeline</h2>
          <div className="flex gap-2">
            {(['All', 'State changes', 'Interactions'] as TimelineFilter[]).map((f) => (
              <button
                key={f}
                type="button"
                onClick={() => setTimelineFilter(f)}
                className={clsx(
                  'h-7 px-2.5 rounded-lg text-xs font-medium border transition-colors',
                  timelineFilter === f
                    ? 'bg-brand text-white border-transparent'
                    : 'bg-white text-slate-600 border-slate-200 hover:bg-slate-50',
                )}
              >
                {f}
              </button>
            ))}
          </div>
        </div>

        <div className="mt-4 relative pl-6">
          <div className="absolute left-[7px] top-1 bottom-1 w-px bg-slate-200" />
          <div className="space-y-4">
            {visibleTimeline.map((entry, idx) => (
              <div key={idx} className="relative">
                <div className="absolute -left-[22px] top-1.5 w-2.5 h-2.5 rounded-full bg-white border-2 border-slate-300" />
                {entry.type === 'transition' ? (
                  <Card className="p-3.5">
                    <div className="flex items-center gap-2 flex-wrap">
                      <StateBadge state={entry.data.from} />
                      <span className="text-slate-400 text-xs">→</span>
                      <StateBadge state={entry.data.to} />
                      <span className="text-xs text-slate-400 font-mono tnum ml-auto">{formatDateTime(entry.timestamp)}</span>
                    </div>
                    <div className="mt-1.5 text-sm text-slate-600">{entry.data.reason}</div>
                  </Card>
                ) : (
                  <Card className="p-3.5">
                    <div className="flex items-center gap-2 flex-wrap">
                      {(() => {
                        const Icon = channelIcon[entry.data.channel];
                        return <Icon size={14} className="text-slate-400" />;
                      })()}
                      <Badge
                        tone={
                          entry.data.outcome === 'Converted' || entry.data.outcome === 'Connected' || entry.data.outcome === 'Interested'
                            ? 'emerald'
                            : entry.data.outcome === 'No Answer' || entry.data.outcome === 'Do Not Contact'
                              ? 'rose'
                              : 'slate'
                        }
                      >
                        {entry.data.outcome}
                      </Badge>
                      <span className="text-sm text-slate-600">{entry.data.purpose}</span>
                      <span className="text-xs text-slate-400 ml-auto font-mono tnum">{formatDateTime(entry.timestamp)}</span>
                    </div>
                    <div className="mt-1.5 text-xs text-slate-500">
                      Attempt {entry.data.attemptNumber}
                      {entry.data.notes ? ` — ${entry.data.notes}` : ''}
                    </div>
                  </Card>
                )}
              </div>
            ))}
            {visibleTimeline.length === 0 && <p className="text-sm text-slate-400">No entries for this filter.</p>}
          </div>
        </div>
      </div>

      {!readOnly && recording && <RecordInteraction clientId={client.id} onClose={() => setRecording(false)} />}
    </AppShell>
  );
}
