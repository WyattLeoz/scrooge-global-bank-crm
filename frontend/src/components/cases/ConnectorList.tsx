import { useState } from 'react';
import { Mic } from 'lucide-react';
import gmailIcon from '../../assets/connectors/gmail.svg';
import calendarIcon from '../../assets/connectors/google-calendar.svg';
import { ApiError } from '../../api/http';
import type { MailboxStatus, MeetingSources } from '../../api/clientRequests';
import { useMailboxApi, useMeetingSourcesApi } from '../../api/useCasesApi';
import { formatRelative } from '../../lib/format';
import { Pill } from '../ui/Badge';
import { Button } from '../ui/Button';
import { Notice } from '../ui/misc';
import { type ConnectorId, type ConnectorPill, type ConnectorRow, FIREFLIES_KEY_HELP, connectedLine, connectorRows } from './connectors';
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
  if (id === 'fireflies') {
    return (
      <span className="flex size-10 shrink-0 items-center justify-center rounded-md bg-slate-100 text-slate-600">
        <Mic size={20} aria-hidden />
      </span>
    );
  }
  return <img src={id === 'gmail' ? gmailIcon : calendarIcon} alt="" width={40} height={40} className="size-10 shrink-0 object-contain" />;
}

/**
 * The agent's connectors: Gmail, Google Calendar and Fireflies. Status comes from the page, so every
 * connect or disconnect ends in onChanged() and the rows never show a stale state.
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
  const [keyOpen, setKeyOpen] = useState(false);
  const [key, setKey] = useState('');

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
    if (row.id === 'fireflies') {
      if (row.action === 'Connect') setKeyOpen(true);
      else void run('fireflies', () => sourcesApi.disconnectFireflies());
      return;
    }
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

  function saveKey() {
    if (!key.trim()) return;
    void run('fireflies', async () => {
      await sourcesApi.saveFireflies(key.trim());
      setKey('');
      setKeyOpen(false);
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
                {row.action && !(row.id === 'fireflies' && keyOpen) && (
                  <Button
                    size="sm"
                    variant={row.action === 'Disconnect' ? 'ghost' : 'secondary'}
                    onClick={() => act(row)}
                    loading={busy === row.id}
                    disabled={busy !== null}
                  >
                    {row.id === 'fireflies' && row.action === 'Disconnect' ? 'Remove key' : row.action}
                  </Button>
                )}
              </div>
              {row.id === 'fireflies' && keyOpen && (
                <form
                  className="mt-3 flex flex-wrap items-center gap-2 pl-14"
                  onSubmit={(e) => {
                    e.preventDefault();
                    saveKey();
                  }}
                >
                  {/* The key is typed once, sent to be verified, and never shown again. */}
                  <input
                    type="password"
                    autoComplete="off"
                    className="h-9 min-w-0 flex-1 basis-56 rounded-md border border-line px-3 text-base sm:text-sm"
                    placeholder="Fireflies API key"
                    aria-label="Fireflies API key"
                    value={key}
                    onChange={(e) => setKey(e.target.value)}
                  />
                  <Button size="sm" variant="primary" type="submit" loading={busy === 'fireflies'} disabled={busy !== null || !key.trim()}>
                    Save key
                  </Button>
                  <Button
                    size="sm"
                    variant="ghost"
                    type="button"
                    onClick={() => {
                      setKey('');
                      setKeyOpen(false);
                    }}
                  >
                    Cancel
                  </Button>
                  <p className="w-full text-xs text-ink-muted">{FIREFLIES_KEY_HELP}</p>
                </form>
              )}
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
