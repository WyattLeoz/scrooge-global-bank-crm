import { type ReactNode, useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { Clock, Plug } from 'lucide-react';
import { clientManagement } from '@/api/clientManagement';
import { ApiError } from '@/api/http';
import { outreach } from '@/api/outreach';
import type { Channel, Outcome, RuleCode, Violation } from '@/api/outreachTypes';
import { useMailboxApi } from '@/api/useCasesApi';
import { useCurrentUser } from '@/auth/session';
import gmailLogo from '@/assets/connectors/gmail.svg';
import { CONNECTED_APPS_PATH } from '@/components/cases/connectors';
import { Button, ButtonLink } from '@/components/ui/Button';
import { Drawer } from '@/components/ui/Drawer';
import { IconChip } from '@/components/ui/IconChip';
import { TextAreaField, TextField } from '@/components/ui/Field';
import { Notice } from '@/components/ui/misc';
import { Segmented } from '@/components/ui/Tabs';
import { useToast } from '@/components/ui/Toast';
import { describeError } from '@/lib/errors';
import { type ClientFollowUp, KIND_LABEL, whenLabel } from '@/lib/followUps';
import { formatDateTime } from '@/lib/format';
import { CHANNEL_STYLE, REASON_STYLE } from '@/lib/kindStyle';
import { sgtInput, sgtInstant } from '@/lib/outreachForm';
import { addDays, draftFor, type Reminder } from '@/lib/reminders';
import { useClientNotes } from '@/pages/clients/ClientNotes';
import { OpenCasesWarning } from './OpenCasesWarning';

type Result = 'CONNECTED' | 'NO_ANSWER' | 'CALLBACK_REQUESTED' | 'DO_NOT_CONTACT';
const channelLabel = (channel: Channel, text: string) => (
  <span className="inline-flex items-center gap-1.5">
    <IconChip icon={CHANNEL_STYLE[channel].icon} tone={CHANNEL_STYLE[channel].tone} size="sm" />
    {text}
  </span>
);
const CHANNELS: Array<{ value: Channel; label: ReactNode }> = [
  { value: 'PHONE', label: channelLabel('PHONE', 'Call') },
  { value: 'EMAIL', label: channelLabel('EMAIL', 'Email') },
  { value: 'SMS', label: channelLabel('SMS', 'SMS') },
  { value: 'BRANCH', label: channelLabel('BRANCH', 'In person') },
];
const RESULTS: Array<{ value: Result; label: string }> = [
  { value: 'CONNECTED', label: 'Reached them' },
  { value: 'NO_ANSWER', label: 'No answer' },
  { value: 'CALLBACK_REQUESTED', label: 'Call back later' },
  { value: 'DO_NOT_CONTACT', label: "Don't contact again" },
];
const MAX_NOTE = 1000;

/**
 * Following up with one client: why now, what to remember, how you reached them and how it went. Saving records the
 * contact with Engagement & Outreach (its contact history and rules, and any callback) and marks the client memory
 * reasons done; with no answer they stay for another try. Emails go from the Agent's own Gmail. Opened from a client's
 * contact history, a client with no reason on Follow-ups just has the contact recorded.
 */
export function FollowUpPanel({ followUp, today, onClose }: { followUp: ClientFollowUp | null; today: string; onClose: () => void }) {
  return (
    <Drawer
      open={Boolean(followUp)}
      onClose={onClose}
      title={followUp ? `${followUp.reasons.length ? 'Follow up with' : 'Record a contact with'} ${followUp.clientName}` : ''}
      description={
        followUp && (
          <span className="flex flex-wrap gap-x-3">
            <Link to={`/app/clients/${followUp.clientId}`} className="hover:text-ink hover:underline transition-colors">
              Open client
            </Link>
            <Link to={`/app/clients/${followUp.clientId}?tab=contacts`} className="hover:text-ink hover:underline transition-colors">
              Contact history
            </Link>
          </span>
        )
      }
    >
      {followUp && <PanelBody key={followUp.clientId} followUp={followUp} today={today} onClose={onClose} />}
    </Drawer>
  );
}

function PanelBody({ followUp, today, onClose }: { followUp: ClientFollowUp; today: string; onClose: () => void }) {
  const me = useCurrentUser();
  const mailbox = useMailboxApi();
  const queryClient = useQueryClient();
  const toast = useToast();
  const { clientId, clientName } = followUp;
  const client = useQuery({ queryKey: ['clients', clientId], queryFn: () => clientManagement.get(clientId) });
  const notes = useClientNotes(clientId);
  const [channel, setChannel] = useState<Channel>('PHONE');
  const gmail = useQuery({ queryKey: ['mailbox', 'sending-status'], queryFn: mailbox.sendingStatus, enabled: channel === 'EMAIL' });
  const [result, setResult] = useState<Result>('CONNECTED');
  const [callbackAt, setCallbackAt] = useState(() => sgtInput(new Date(Date.now() + 86_400_000).toISOString()));
  const [note, setNote] = useState('');
  const [subject, setSubject] = useState('');
  const [body, setBody] = useState('');
  const [sentTo, setSentTo] = useState<string | null>(null);
  const [violations, setViolations] = useState<Violation[]>([]);
  const [problem, setProblem] = useState<unknown>(null);
  const [pending, setPending] = useState(false);
  const [snoozing, setSnoozing] = useState(false);

  const memory = followUp.reasons.flatMap((r) => (r.reminder ? [r.reminder] : []));
  const firstName = client.data?.firstName;
  const agentName = `${me.firstName} ${me.lastName}`;
  const draftReason = memory.find((r) => r.draftable) ?? null;
  // Drafted once, when the client loads; after that the words are the Agent's.
  // biome-ignore lint/correctness/useExhaustiveDependencies: later list refreshes must not overwrite the Agent's edits
  useEffect(() => {
    if (!firstName) return;
    const draft = draftFor(draftReason ?? ({ kind: 'NOTE', title: '' } as Reminder), { firstName }, agentName);
    setSubject(draft.subject);
    setBody(draft.body);
  }, [firstName]);

  const facts = (notes.data?.items ?? []).filter((n) => n.pinned);
  const outcome: Result = channel === 'EMAIL' ? 'CONNECTED' : result;
  const connected = gmail.data?.state === 'CONNECTED';

  async function finish(summary: string) {
    await Promise.all([
      queryClient.invalidateQueries({ queryKey: ['outreach'] }),
      queryClient.invalidateQueries({ queryKey: ['reminders'] }),
    ]);
    toast(summary);
    onClose();
  }

  async function save(acknowledged: RuleCode[] = []) {
    setPending(true);
    setProblem(null);
    try {
      let to = sentTo;
      if (channel === 'EMAIL' && !to) {
        to = (await mailbox.sendToClient({ clientId, subject: subject.trim(), body: body.trim() })).to;
        setSentTo(to);
      }
      try {
        await outreach.logAttempt(
          clientId,
          {
            direction: 'OUTBOUND',
            channel,
            purpose: 'RELATIONSHIP',
            outcome: outcome as Outcome,
            occurredAt: new Date().toISOString(),
            callbackAt: outcome === 'CALLBACK_REQUESTED' ? sgtInstant(callbackAt) : null,
            notes: note.trim() || null,
            acknowledgedViolations: acknowledged,
          },
          crypto.randomUUID(),
        );
      } catch (e) {
        if (e instanceof ApiError && e.code === 'contact-rule-violation') {
          setViolations(e.violations);
          return;
        }
        // Outreach answers 404 when it may not see this client, so there is no contact history to add to; the follow-up
        // itself still counts.
        const unknown = e instanceof ApiError && e.status === 404;
        if (!unknown || outcome === 'CALLBACK_REQUESTED' || outcome === 'DO_NOT_CONTACT') throw e;
      }
      setViolations([]);
      if (outcome !== 'NO_ANSWER') {
        await Promise.all(memory.map((r) => clientManagement.setReminder(clientId, r.key, { status: 'DONE', snoozedUntil: null })));
      }
      const done =
        outcome === 'NO_ANSWER'
          ? memory.length
            ? `No answer noted. ${clientName} stays on your list.`
            : 'No answer noted. Choose Call back later next time to book another try.'
          : outcome === 'CALLBACK_REQUESTED'
            ? `Callback with ${clientName} booked for ${formatDateTime(sgtInstant(callbackAt) ?? '')}.`
            : outcome === 'DO_NOT_CONTACT'
              ? `${clientName} won't be contacted again.`
              : `Followed up with ${clientName}.`;
      await finish(to ? `Sent to ${to} from your Gmail. ${done}` : done);
    } catch (e) {
      setProblem(e);
    } finally {
      setPending(false);
    }
  }

  async function snooze(until: string) {
    setPending(true);
    try {
      await Promise.all(memory.map((r) => clientManagement.setReminder(clientId, r.key, { status: 'SNOOZED', snoozedUntil: until })));
      await finish(`Snoozed until ${until === addDays(today, 1) ? 'tomorrow' : 'next week'}.`);
    } catch (e) {
      setProblem(e);
      setPending(false);
    }
  }

  const canSave = channel === 'EMAIL' ? Boolean(sentTo) || (connected && subject.trim() && body.trim()) : Boolean(result);
  return (
    <div className="grid gap-6">
      <OpenCasesWarning cases={followUp.openCases} />
      {followUp.reasons.length > 0 && (
        <section aria-labelledby="follow-up-why">
          <h3 id="follow-up-why" className="eyebrow">
            Why now
          </h3>
          <ul className="mt-2 grid gap-2">
            {followUp.reasons.map((r) => (
              <li key={r.id} className="flex items-start gap-2.5 text-[13px]">
                <span className="mt-0.5">
                  <IconChip icon={REASON_STYLE[r.kind].icon} tone={r.column === 'OVERDUE' ? 'red' : REASON_STYLE[r.kind].tone} />
                </span>
                <span className="min-w-0">
                  <span className={`text-xs font-medium ${r.column === 'OVERDUE' ? 'text-rose-600' : 'text-ink-secondary'}`}>
                    {KIND_LABEL[r.kind]} · {whenLabel(r, today)}
                  </span>
                  <p className="text-ink">{r.title}</p>
                  <p className="text-xs text-ink-muted">{r.why}</p>
                </span>
              </li>
            ))}
          </ul>
        </section>
      )}

      <section aria-labelledby="follow-up-remember" className="rounded-lg bg-slate-50 p-3">
        <h3 id="follow-up-remember" className="text-xs font-semibold text-ink">
          Remember about {firstName ?? clientName}
        </h3>
        {facts.length ? (
          <ul className="mt-2 flex flex-wrap gap-1.5">
            {facts.map((f) => (
              <li key={f.noteId} className="rounded-full bg-white px-2.5 py-0.5 text-xs text-ink-secondary ring-1 ring-line">
                {f.body}
              </li>
            ))}
          </ul>
        ) : (
          <p className="mt-1 text-xs text-ink-muted">No pinned facts yet.</p>
        )}
      </section>

      <section aria-labelledby="follow-up-reach" className="grid gap-3">
        <h3 id="follow-up-reach" className="eyebrow">
          How you reached them
        </h3>
        <Segmented label="How you reached them" value={channel} onChange={setChannel} options={CHANNELS} />
        {(channel === 'PHONE' || channel === 'SMS') && client.data?.phoneNumber && (
          <a
            href={`${channel === 'PHONE' ? 'tel' : 'sms'}:${client.data.phoneNumber}`}
            className="inline-flex w-fit items-center gap-1.5 text-[13px] font-medium text-ink hover:underline"
          >
            <IconChip icon={CHANNEL_STYLE[channel].icon} tone={CHANNEL_STYLE[channel].tone} size="sm" />
            {client.data.phoneNumber}
          </a>
        )}
        {channel === 'BRANCH' && (
          <p className="inline-flex items-center gap-1.5 text-[13px] text-ink-secondary">
            <IconChip icon={CHANNEL_STYLE.BRANCH.icon} tone={CHANNEL_STYLE.BRANCH.tone} size="sm" /> A meeting at the branch or elsewhere.
          </p>
        )}
        {channel === 'EMAIL' && (
          <div className="grid gap-3">
            {gmail.isSuccess && !connected && !sentTo && (
              <Notice tone="amber" icon={<Plug className="size-4" />}>
                <p className="font-semibold">Gmail is not connected</p>
                <p className="mt-0.5">Connect your Gmail to send this from your own address.</p>
                <ButtonLink to={CONNECTED_APPS_PATH} size="sm" className="mt-2">
                  Open Connected apps
                </ButtonLink>
              </Notice>
            )}
            {sentTo ? (
              <Notice tone="emerald">Sent to {sentTo}. Save again to finish.</Notice>
            ) : (
              <>
                <p className="inline-flex items-center gap-1.5 text-[13px] text-ink-secondary">
                  <img src={gmailLogo} alt="" width={16} height={16} className="size-4 shrink-0" /> To{' '}
                  <span className="font-medium text-ink">{client.data?.email ?? '…'}</span>
                </p>
                <TextField label="Subject" value={subject} maxLength={200} onChange={(e) => setSubject(e.target.value)} />
                <TextAreaField
                  label="Message"
                  value={body}
                  style={{ minHeight: '11rem' }}
                  maxLength={20_000}
                  onChange={(e) => setBody(e.target.value)}
                />
              </>
            )}
          </div>
        )}
      </section>

      {channel !== 'EMAIL' && (
        <section aria-labelledby="follow-up-result" className="grid gap-3">
          <h3 id="follow-up-result" className="eyebrow">
            How it went
          </h3>
          <div role="radiogroup" aria-labelledby="follow-up-result" className="grid grid-cols-2 gap-2">
            {RESULTS.map((r) => (
              <label
                key={r.value}
                className={`flex cursor-pointer items-center gap-2 rounded-lg border px-3 py-2 text-[13px] ${
                  result === r.value
                    ? 'border-slate-900 bg-slate-50 font-medium text-ink'
                    : 'border-line text-ink-secondary hover:bg-slate-50'
                }`}
              >
                <input
                  type="radio"
                  name="follow-up-result"
                  value={r.value}
                  checked={result === r.value}
                  onChange={() => setResult(r.value)}
                  className="accent-slate-900"
                />
                {r.label}
              </label>
            ))}
          </div>
          {result === 'CALLBACK_REQUESTED' && (
            <TextField
              label="Call back on"
              type="datetime-local"
              value={callbackAt}
              onChange={(e) => setCallbackAt(e.target.value)}
              className="w-60"
            />
          )}
          {result === 'DO_NOT_CONTACT' && <p className="text-xs text-ink-muted">Outreach closes contact with this client.</p>}
        </section>
      )}

      <TextAreaField
        label="Note (optional)"
        value={note}
        maxLength={MAX_NOTE}
        onChange={(e) => setNote(e.target.value)}
        placeholder="Anything worth knowing next time"
        hint="Kept in this client's contact history."
      />

      {violations.length > 0 && (
        <Notice tone="amber">
          <p className="font-semibold">Contact rules</p>
          {violations.map((v) => (
            <p key={v.code} className="mt-1">
              {v.message}
              {v.availableFrom ? ` Available from ${formatDateTime(v.availableFrom)}.` : ''}
            </p>
          ))}
          <div className="mt-3 flex flex-wrap gap-2">
            <Button size="sm" onClick={() => setViolations([])}>
              Go back
            </Button>
            <Button size="sm" variant="warning" loading={pending} onClick={() => void save(violations.map((v) => v.code))}>
              Save anyway
            </Button>
          </div>
        </Notice>
      )}
      {problem instanceof ApiError && problem.code === 'contact-hard-block' ? (
        // A client who asked not to be contacted, or was closed by an administrator: no acknowledgment records it.
        <Notice tone="rose">
          <p className="font-semibold">This contact cannot be recorded</p>
          {problem.violations.map((v) => (
            <p key={v.code} className="mt-1">
              {v.message}.
            </p>
          ))}
        </Notice>
      ) : (
        problem != null && <Notice tone="rose">{describeError(problem).message}</Notice>
      )}

      <div className="flex flex-wrap items-center gap-2 border-t border-line pt-4">
        {memory.length > 0 &&
          (snoozing ? (
            <>
              <span className="text-xs text-ink-muted">Snooze until</span>
              <Button size="sm" variant="ghost" disabled={pending} onClick={() => void snooze(addDays(today, 1))}>
                Tomorrow
              </Button>
              <Button size="sm" variant="ghost" disabled={pending} onClick={() => void snooze(addDays(today, 7))}>
                Next week
              </Button>
            </>
          ) : (
            <Button size="sm" variant="ghost" icon={<Clock className="size-3.5" />} onClick={() => setSnoozing(true)}>
              Snooze
            </Button>
          ))}
        <span className="flex-1" />
        <Button onClick={onClose} disabled={pending}>
          Cancel
        </Button>
        <Button variant="primary" loading={pending} disabled={!canSave || violations.length > 0} onClick={() => void save()}>
          {channel === 'EMAIL' && !sentTo ? 'Send and save' : 'Save'}
        </Button>
      </div>
    </div>
  );
}
