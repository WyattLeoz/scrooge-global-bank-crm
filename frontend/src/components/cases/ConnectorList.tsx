import { useState } from 'react';
import gmailIcon from '../../assets/connectors/gmail.svg';
import calendarIcon from '../../assets/connectors/google-calendar.svg';
import { ApiError } from '../../api/http';
import type { MailboxStatus, MeetingSources } from '../../api/clientRequests';
import { useMailboxApi, useMeetingSourcesApi } from '../../api/useCasesApi';
import { formatRelative } from '../../lib/format';
import { Pill } from '../ui/Badge';
import { Button } from '../ui/Button';
import { Notice } from '../ui/misc';
import { type ConnectorId, type ConnectorPill, type ConnectorRow, connectedLine, connectorRows } from './connectors';
import { BUILT_IN_MEETINGS_TEXT } from './meetingNotes';

const message = (e: unknown) => (e instanceof ApiError ? (e.detail ?? e.title ?? 'Something went wrong') : 'Something went wrong');

const PILL_TONE: Record<ConnectorPill, 'emerald' | 'slate' | 'amber'> = {
  CONNECTED: 'emerald',
  'NOT CONNECTED': 'slate',
  RECONNECT: 'amber',
};

const PILL_LABEL: Record<ConnectorPill, string> = {
  CONNECTED: 'Connected',
  'NOT CONNECTED': 'Not connected',
  RECONNECT: 'Reconnect needed',
};

function ConnectorIcon({ id }: { id: ConnectorId }) {
  return <img src={id === 'gmail' ? gmailIcon : calendarIcon} alt="" width={40} height={40} className="size-10 shrink-0 object-contain" />;
}

/**
 * The agent's connectors: Gmail and Google Calendar. Status comes from the page, so every connect or
 * disconnect ends in onChanged() and the rows never show a stale state.
 */
export function ConnectorList({
  mailbox,
  sources,
  onChanged,
}: {
  mailbox: MailboxStatus | null;
  sources: MeetingSources | null;
  onChanged: () => void;
}) {
  const mailboxApi = useMailboxApi();
  const sourcesApi = useMeetingSourcesApi();
  const [busy, setBusy] = useState<ConnectorId | null>(null);
  const [error, setError] = useState<string | null>(null);

  async function run(id: ConnectorId, action: () => Promise<void>) {
    setBusy(id);
    setError(null);
    try {
      await action();
    } catch (e) {
      setError(message(e));
    } finally {
      setBusy(null);
      onChanged();
    }
  }

  function act(row: ConnectorRow) {
    if (row.action === 'Disconnect') {
      void run(row.id, async () => {
        if (row.id === 'gmail') await mailboxApi.disconnect();
        else await sourcesApi.disconnectCalendar();
      });
      return;
    }
    // Google asks for consent on its own page and sends the agent back to the inbox, which passes them on to Connected apps.
    void run(row.id, async () => {
      const { authorizationUrl } = row.id === 'gmail' ? await mailboxApi.connect() : await sourcesApi.connectCalendar();
      window.location.assign(authorizationUrl);
    });
  }

  const rows = connectorRows(mailbox, sources);

  return (
    <>
      {sources?.builtIn && (
        <div className="mb-3">
          <Notice tone="sky">{BUILT_IN_MEETINGS_TEXT}</Notice>
        </div>
      )}
      <div>
        {rows.map((row) => {
          const line = connectedLine(row, formatRelative);
          return (
            <div key={row.id} className="border-b border-line-subtle py-4 last:border-0">
              <div className="flex flex-wrap items-center gap-4">
                <ConnectorIcon id={row.id} />
                <div className="min-w-0 flex-1 basis-56">
                  <div className="flex flex-wrap items-center gap-2">
                    <h3 className="text-sm font-semibold text-ink">{row.name}</h3>
                    <Pill tone={PILL_TONE[row.pill]}>{PILL_LABEL[row.pill]}</Pill>
                  </div>
                  <p className="mt-1 text-[13px] text-ink-secondary">{row.description}</p>
                  <p className="mt-1 text-xs text-ink-muted">Used by: {row.usedBy}</p>
                  {line && <p className="mt-1 text-xs text-ink-muted">{line}</p>}
                  {row.note && <p className="mt-1 text-xs text-ink-muted">{row.note}</p>}
                </div>
                {row.action && (
                  <Button
                    size="sm"
                    variant={row.action === 'Disconnect' ? 'ghost' : 'secondary'}
                    onClick={() => act(row)}
                    loading={busy === row.id}
                    disabled={busy !== null}
                  >
                    {row.action}
                  </Button>
                )}
              </div>
            </div>
          );
        })}
      </div>
      {error && (
        <div className="mt-3">
          <Notice tone="rose">{error}</Notice>
        </div>
      )}
    </>
  );
}
