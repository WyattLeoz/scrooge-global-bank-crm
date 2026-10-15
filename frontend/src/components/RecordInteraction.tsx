import { useEffect, useMemo, useRef, useState } from 'react';
import { X, AlertTriangle } from 'lucide-react';
import type { Channel, Outcome } from '../lifecycleTypes';
import { useStore, useToast } from '../api/lifecycle';
import { Button } from './ui/LifecycleButton';
import { StateBadge } from './ui/StateBadge';
import clsx from 'clsx';

const AGENT_ID = 'agent-7';

const CHANNELS: Channel[] = ['Phone', 'Email', 'SMS', 'Branch'];
const OUTCOMES: Outcome[] = ['Connected', 'No Answer', 'Callback Requested', 'Not Interested', 'Interested', 'Converted', 'Do Not Contact'];

export function RecordInteraction({ clientId, campaignId, onClose }: { clientId: string; campaignId?: string; onClose: () => void }) {
  const { getClient, campaigns, interactions, recordInteraction, getOutreachBlock } = useStore();
  const toast = useToast();
  const client = getClient(clientId);

  const activeCampaign = campaigns.find((c) => c.id === campaignId) ?? campaigns.find((c) => c.id === 'camp-fd-12mo');
  const purposeOptions = ['Check-in', 'Reactivation', ...(activeCampaign ? [activeCampaign.name] : [])];

  const [channel, setChannel] = useState<Channel>('Phone');
  const [purpose, setPurpose] = useState<string>(activeCampaign ? activeCampaign.name : 'Check-in');
  const [durationMin, setDurationMin] = useState('');
  const [durationSec, setDurationSec] = useState('');
  const [outcome, setOutcome] = useState<Outcome | null>(null);
  const [callbackAt, setCallbackAt] = useState('');
  const [notes, setNotes] = useState('');
  const [confirmDnc, setConfirmDnc] = useState(false);
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState('');
  const dialogRef = useRef<HTMLDivElement>(null);
  const closeRef = useRef<HTMLButtonElement>(null);
  useEffect(() => {
    const previous = document.activeElement as HTMLElement | null;
    closeRef.current?.focus();
    const onKey = (event: KeyboardEvent) => {
      if (event.key === 'Escape') onClose();
      if (event.key === 'Tab' && dialogRef.current) {
        const focusable = Array.from(
          dialogRef.current.querySelectorAll<HTMLElement>(
            'button:not([disabled]), input:not([disabled]), select:not([disabled]), textarea:not([disabled])',
          ),
        );
        const first = focusable[0],
          last = focusable[focusable.length - 1];
        if (event.shiftKey && document.activeElement === first) {
          event.preventDefault();
          last?.focus();
        } else if (!event.shiftKey && document.activeElement === last) {
          event.preventDefault();
          first?.focus();
        }
      }
    };
    document.addEventListener('keydown', onKey);
    return () => {
      document.removeEventListener('keydown', onKey);
      previous?.focus();
    };
  }, [onClose]);

  const isCampaignPurpose = activeCampaign && purpose === activeCampaign.name;
  const attemptsSoFar = useMemo(
    () => (activeCampaign ? interactions.filter((i) => i.clientId === clientId && i.campaignId === activeCampaign.id).length : 0),
    [interactions, clientId, activeCampaign],
  );
  const attemptNumber = attemptsSoFar + 1;
  const block = getOutreachBlock(clientId, isCampaignPurpose ? activeCampaign?.id : undefined);

  if (!client) return null;

  const handleSave = () => {
    if (!outcome) {
      setError('Choose an outcome.');
      return;
    }
    if (outcome === 'Do Not Contact' && !confirmDnc) {
      setError('Confirm Do Not Contact.');
      return;
    }
    if (outcome === 'Callback Requested' && !callbackAt) {
      setError('Choose a callback time.');
      return;
    }

    setSaving(true);
    const totalSec = (parseInt(durationMin || '0', 10) || 0) * 60 + (parseInt(durationSec || '0', 10) || 0);

    try {
      const result = recordInteraction({
        clientId,
        agentId: AGENT_ID,
        campaignId: isCampaignPurpose ? activeCampaign?.id : undefined,
        channel,
        purpose,
        durationSec: totalSec > 0 ? totalSec : undefined,
        outcome,
        notes: notes || undefined,
        callbackAt: outcome === 'Callback Requested' && callbackAt ? new Date(callbackAt).toISOString() : undefined,
      });
      toast.show(result.summary);
      onClose();
    } catch (cause) {
      setError(cause instanceof Error ? cause.message : 'Could not save interaction');
    } finally {
      setSaving(false);
    }
  };

  return (
    <div className="fixed inset-0 z-40 flex justify-end">
      <button type="button" aria-label="Close interaction dialog" className="absolute inset-0 bg-slate-900/20" onClick={onClose} />
      <div
        ref={dialogRef}
        role="dialog"
        aria-modal="true"
        aria-labelledby="record-title"
        className="relative w-[420px] max-w-full h-full bg-white border-l border-slate-200 flex flex-col"
      >
        <div className="px-5 py-4 border-b border-slate-200">
          <div className="flex items-start justify-between">
            <div>
              <h2 id="record-title" className="text-sm font-semibold text-ink">
                Record interaction · {client.name}
              </h2>
              <div className="text-xs font-mono tnum text-slate-400 mt-0.5">{client.id}</div>
            </div>
            <button ref={closeRef} type="button" onClick={onClose} aria-label="Close" className="text-slate-400 hover:text-ink">
              <X size={18} />
            </button>
          </div>
          <div className="mt-3 flex flex-wrap items-center gap-2">
            <StateBadge state={client.state} />
            <span className="text-xs text-slate-500">Failed contacts: {client.failedContactCount}</span>
            {isCampaignPurpose && !block && (
              <span className="text-xs text-slate-500">
                Attempt {attemptNumber} of {activeCampaign?.attemptCap}
              </span>
            )}
          </div>
        </div>

        <div className="flex-1 overflow-y-auto px-5 py-4 space-y-5">
          <fieldset>
            <legend className="text-[11px] font-semibold text-slate-600 uppercase tracking-wider mb-2">Channel</legend>
            <div className="grid grid-cols-4 gap-2">
              {CHANNELS.map((c) => (
                <button
                  key={c}
                  type="button"
                  aria-pressed={channel === c}
                  onClick={() => setChannel(c)}
                  className={clsx(
                    'h-8 rounded-lg text-xs font-medium border transition-colors',
                    channel === c ? 'bg-brand text-white border-transparent' : 'bg-white text-slate-600 border-slate-200 hover:bg-slate-50',
                  )}
                >
                  {c}
                </button>
              ))}
            </div>
          </fieldset>

          <div>
            <label htmlFor="interaction-purpose" className="text-[11px] font-semibold text-slate-600 uppercase tracking-wider mb-2 block">
              Purpose
            </label>
            <select
              id="interaction-purpose"
              value={purpose}
              onChange={(e) => setPurpose(e.target.value)}
              className="w-full h-9 rounded-lg border border-slate-200 px-3 text-sm text-ink focus:outline-none focus:ring-1 focus:ring-slate-900"
            >
              {purposeOptions.map((p) => (
                <option key={p} value={p}>
                  {p}
                </option>
              ))}
            </select>
          </div>

          <div>
            <label
              htmlFor="interaction-duration-minutes"
              className="text-[11px] font-semibold text-slate-600 uppercase tracking-wider mb-2 block"
            >
              Duration <span className="normal-case text-slate-400 font-normal">(for reporting only)</span>
            </label>
            <div className="flex items-center gap-2">
              <input
                id="interaction-duration-minutes"
                type="number"
                aria-label="Duration minutes"
                min={0}
                placeholder="mm"
                value={durationMin}
                onChange={(e) => setDurationMin(e.target.value)}
                className="w-20 h-9 rounded-lg border border-slate-200 px-3 text-sm font-mono tnum focus:outline-none focus:ring-1 focus:ring-slate-900"
              />
              <span className="text-slate-400">:</span>
              <input
                type="number"
                min={0}
                max={59}
                aria-label="Duration seconds"
                placeholder="ss"
                value={durationSec}
                onChange={(e) => setDurationSec(e.target.value)}
                className="w-20 h-9 rounded-lg border border-slate-200 px-3 text-sm font-mono tnum focus:outline-none focus:ring-1 focus:ring-slate-900"
              />
            </div>
          </div>

          <fieldset>
            <legend className="text-[11px] font-semibold text-slate-600 uppercase tracking-wider mb-2">Outcome</legend>
            <div className="grid grid-cols-2 gap-2">
              {OUTCOMES.map((o) => (
                <button
                  key={o}
                  type="button"
                  aria-pressed={outcome === o}
                  onClick={() => {
                    setOutcome(o);
                    if (o !== 'Do Not Contact') setConfirmDnc(false);
                  }}
                  className={clsx(
                    'h-9 rounded-lg text-xs font-medium border px-2 transition-colors text-center',
                    outcome === o ? 'bg-brand text-white border-transparent' : 'bg-white text-slate-600 border-slate-200 hover:bg-slate-50',
                  )}
                >
                  {o}
                </button>
              ))}
            </div>
          </fieldset>

          {outcome === 'Callback Requested' && (
            <div>
              <label
                htmlFor="interaction-callback-time"
                className="text-[11px] font-semibold text-slate-600 uppercase tracking-wider mb-2 block"
              >
                Callback time
              </label>
              <input
                id="interaction-callback-time"
                type="datetime-local"
                aria-label="Callback time"
                value={callbackAt}
                onChange={(e) => setCallbackAt(e.target.value)}
                className="w-full h-9 rounded-lg border border-slate-200 px-3 text-sm font-mono tnum focus:outline-none focus:ring-1 focus:ring-slate-900"
              />
            </div>
          )}

          {outcome === 'Do Not Contact' && (
            <div className="rounded-lg border border-[#FECDD3] bg-[#FFF1F2] p-3.5">
              <div className="flex gap-2 text-[#E11D48]">
                <AlertTriangle size={16} className="shrink-0 mt-0.5" />
                <p className="text-xs leading-relaxed">
                  This closes the outreach profile and suppresses further outreach in this demo session. Refresh restores the fictional
                  fixtures.
                </p>
              </div>
              <label className="mt-2.5 flex items-center gap-2 text-xs text-[#E11D48]">
                <input type="checkbox" checked={confirmDnc} onChange={(e) => setConfirmDnc(e.target.checked)} />
                Confirm
              </label>
            </div>
          )}

          <div>
            <label htmlFor="interaction-notes" className="text-[11px] font-semibold text-slate-600 uppercase tracking-wider mb-2 block">
              Notes
            </label>
            <textarea
              id="interaction-notes"
              value={notes}
              onChange={(e) => setNotes(e.target.value)}
              rows={3}
              className="w-full rounded-lg border border-slate-200 px-3 py-2 text-sm focus:outline-none focus:ring-1 focus:ring-slate-900"
            />
          </div>
        </div>

        {(error || block) && (
          <p role="alert" className="px-5 py-2 text-xs text-[#E11D48]">
            {error || block}
          </p>
        )}
        <div className="px-5 py-4 border-t border-slate-200 flex justify-end gap-2">
          <Button variant="secondary" onClick={onClose}>
            Cancel
          </Button>
          <Button onClick={handleSave} disabled={!outcome || saving || Boolean(block) || (outcome === 'Do Not Contact' && !confirmDnc)}>
            Save
          </Button>
        </div>
      </div>
    </div>
  );
}
