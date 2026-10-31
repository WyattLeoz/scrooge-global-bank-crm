import { useEffect, useState } from 'react';
import { useMutation, useQuery } from '@tanstack/react-query';
import { Mail, Plug } from 'lucide-react';
import { clientManagement } from '@/api/clientManagement';
import { useMailboxApi } from '@/api/useCasesApi';
import { useCurrentUser } from '@/auth/session';
import { Button, ButtonLink } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { TextAreaField, TextField } from '@/components/ui/Field';
import { Notice } from '@/components/ui/misc';
import { CONNECTED_APPS_PATH } from '@/components/cases/connectors';
import { describeError } from '@/lib/errors';
import { draftFor, type Reminder } from '@/lib/reminders';
import { useClientNotes } from '@/pages/clients/ClientNotes';

/**
 * A drafted email for one reminder, sent from the Agent's own Gmail. The draft is a fixed starting
 * point; the Agent edits it and presses Send. Nothing is sent on its own.
 */
export function DraftEmailDialog({
  reminder,
  onClose,
  onSent,
}: {
  reminder: Reminder | null;
  onClose: () => void;
  onSent: (reminder: Reminder, to: string) => void;
}) {
  const me = useCurrentUser();
  const mailbox = useMailboxApi();
  const clientId = reminder?.clientId ?? '';
  const client = useQuery({ queryKey: ['clients', clientId], queryFn: () => clientManagement.get(clientId), enabled: Boolean(reminder) });
  const notes = useClientNotes(clientId, Boolean(reminder));
  const gmail = useQuery({ queryKey: ['mailbox', 'sending-status'], queryFn: mailbox.sendingStatus, enabled: Boolean(reminder) });
  const [subject, setSubject] = useState('');
  const [body, setBody] = useState('');

  const firstName = client.data?.firstName;
  useEffect(() => {
    if (!reminder || !firstName) return;
    const draft = draftFor(reminder, { firstName }, `${me.firstName} ${me.lastName}`);
    setSubject(draft.subject);
    setBody(draft.body);
  }, [reminder, firstName, me.firstName, me.lastName]);

  const send = useMutation({
    mutationFn: () => mailbox.sendToClient({ clientId, subject: subject.trim(), body: body.trim() }),
    onSuccess: (sent) => reminder && onSent(reminder, sent.to),
  });

  const connected = gmail.data?.state === 'CONNECTED';
  const facts = (notes.data?.items ?? []).filter((n) => n.pinned);
  const name = client.data ? `${client.data.firstName} ${client.data.lastName}` : (reminder?.clientName ?? '');

  return (
    <Dialog
      open={Boolean(reminder)}
      onClose={() => {
        send.reset();
        onClose();
      }}
      title={`Email ${name}`}
      description="A starting point. Edit it so it sounds like you, then send it from your own Gmail."
      size="wide"
      scrollable
      icon={<Mail className="size-5 text-ink-muted" aria-hidden />}
      footer={
        <>
          <Button onClick={onClose}>Cancel</Button>
          <Button
            variant="primary"
            icon={<Mail className="size-3.5" />}
            disabled={!connected || !subject.trim() || !body.trim() || !client.data}
            loading={send.isPending}
            onClick={() => send.mutate()}
          >
            Send from Gmail
          </Button>
        </>
      }
    >
      <div className="grid gap-5 md:grid-cols-[minmax(0,1fr)_14rem]">
        <div className="grid gap-3">
          {gmail.isSuccess && !connected && (
            <Notice tone="amber" icon={<Plug className="size-4" />}>
              <p className="font-semibold">Gmail is not connected</p>
              <p className="mt-0.5">Connect your Gmail to send this from your own address.</p>
              <ButtonLink to={CONNECTED_APPS_PATH} size="sm" className="mt-2">
                Open Connected apps
              </ButtonLink>
            </Notice>
          )}
          {send.isError && <Notice tone="rose">{describeError(send.error).message}</Notice>}
          <p className="text-[13px] text-ink-secondary">
            To <span className="font-medium text-ink">{client.data?.email ?? '…'}</span>
            {gmail.data?.emailAddress ? (
              <>
                {' '}
                from <span className="font-medium text-ink">{gmail.data.emailAddress}</span>
              </>
            ) : null}
          </p>
          <TextField label="Subject" value={subject} maxLength={200} onChange={(e) => setSubject(e.target.value)} />
          <TextAreaField
            label="Message"
            value={body}
            style={{ minHeight: '14rem' }}
            maxLength={20_000}
            onChange={(e) => setBody(e.target.value)}
          />
        </div>
        <aside aria-label={`Remember about ${firstName ?? 'this client'}`} className="rounded-md border border-line-subtle bg-slate-50 p-3">
          <h3 className="text-xs font-semibold text-ink">Remember about {firstName ?? 'this client'}</h3>
          {reminder?.kind === 'NOTE' && (
            <p className="mt-2 text-[13px] text-ink">
              <span className="text-ink-muted">Your note: </span>
              {reminder.title}
            </p>
          )}
          {facts.length ? (
            <ul className="mt-2 grid gap-1.5">
              {facts.map((f) => (
                <li key={f.noteId} className="text-[13px] text-ink-secondary">
                  {f.body}
                </li>
              ))}
            </ul>
          ) : (
            <p className="mt-2 text-[13px] text-ink-muted">No pinned facts yet.</p>
          )}
        </aside>
      </div>
    </Dialog>
  );
}
