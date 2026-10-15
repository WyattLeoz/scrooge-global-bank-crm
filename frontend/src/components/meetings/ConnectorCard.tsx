import { useState } from 'react';
import { Check } from 'lucide-react';
import type { ConnectorId } from '@/api/types';
import { PROVIDERS } from '@/components/meetings/providers';
import { Pill } from '@/components/ui/Badge';
import { Button } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';

export interface ConnectorInfo {
  id: ConnectorId;
  name: string;
  icon: string;
  description: string;
  /** What the consent dialog lists; these are also what the copilot is allowed to read from this source. */
  permissions: string[];
}

export const CONNECTORS: ConnectorInfo[] = [
  {
    id: 'gmail',
    name: PROVIDERS.gmail.name,
    icon: PROVIDERS.gmail.icon,
    description: 'Relevant email conversations and client commitments.',
    permissions: ['Read email threads with your clients', 'See message subjects and dates'],
  },
  {
    id: 'calendar',
    name: PROVIDERS.calendar.name,
    icon: PROVIDERS.calendar.icon,
    description: 'Meeting schedule and event context.',
    permissions: ['View events on your calendars', 'See event attendees and agendas'],
  },
  {
    id: 'zoom',
    name: PROVIDERS.zoom.name,
    icon: PROVIDERS.zoom.icon,
    description: 'Meeting notes and transcripts.',
    permissions: ['View your meeting recordings and transcripts', 'See meeting participants'],
  },
  {
    id: 'drive',
    name: PROVIDERS.drive.name,
    icon: PROVIDERS.drive.icon,
    description: 'External documents and exported briefs.',
    permissions: ['View files you choose to share with Scrooge CRM', 'Save exported briefs as Google Docs'],
  },
];

function syncedAgo(iso: string): string {
  const minutes = Math.max(1, Math.round((Date.now() - new Date(iso).getTime()) / 60_000));
  return minutes < 60 ? `${minutes} min ago` : `${Math.round(minutes / 60)} h ago`;
}

interface ConnectorCardProps {
  info: ConnectorInfo;
  connected: boolean;
  account: string | null;
  lastSyncedAt: string | null;
  /** True when the service only reports configuration: no connect flow exists, so none is offered. */
  managed: boolean;
  needsReconnect?: boolean;
  onConnect: () => Promise<unknown>;
  onDisconnect: () => Promise<unknown>;
}

export function ConnectorCard({
  info,
  connected,
  account,
  lastSyncedAt,
  managed,
  needsReconnect,
  onConnect,
  onDisconnect,
}: ConnectorCardProps) {
  const [dialog, setDialog] = useState<'connect' | 'disconnect' | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const close = () => {
    if (busy) return;
    setDialog(null);
    setError(null);
  };
  const run = async (action: () => Promise<unknown>) => {
    setBusy(true);
    setError(null);
    try {
      await action();
      setDialog(null);
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Something went wrong. Try again.');
    } finally {
      setBusy(false);
    }
  };

  const pill = managed ? (
    <Pill tone={connected ? 'emerald' : 'slate'}>{connected ? 'Enabled' : 'Not configured'}</Pill>
  ) : (
    <Pill tone={connected ? 'emerald' : 'slate'}>{connected ? 'Connected' : needsReconnect ? 'Reconnect needed' : 'Not connected'}</Pill>
  );

  return (
    <div className="flex flex-wrap items-center gap-4 border-b border-line-subtle px-5 py-5 last:border-0">
      <img src={info.icon} alt="" width={40} height={40} className="size-10 shrink-0 object-contain" />
      <div className="min-w-0 flex-1 basis-56">
        <div className="flex flex-wrap items-center gap-2">
          <h2 className="text-sm font-semibold text-ink">{info.name}</h2>
          {pill}
        </div>
        <p className="mt-1 text-[13px] text-ink-secondary">{info.description}</p>
        {!managed && connected && account && (
          <p className="mt-1 text-xs text-ink-muted">
            Connected as {account}
            {lastSyncedAt ? ` · Synced ${syncedAgo(lastSyncedAt)}` : ''}
          </p>
        )}
      </div>
      {managed ? (
        <span className="text-xs text-ink-muted">Configured on the service</span>
      ) : connected ? (
        <Button variant="ghost" aria-label={`Disconnect ${info.name}`} onClick={() => setDialog('disconnect')}>
          Disconnect
        </Button>
      ) : (
        <Button variant="primary" aria-label={`Connect ${info.name}`} onClick={() => setDialog('connect')}>
          {needsReconnect ? 'Reconnect' : 'Connect'}
        </Button>
      )}

      <Dialog
        open={dialog === 'connect'}
        onClose={close}
        title={`Connect ${info.name}`}
        description={`Scrooge CRM is requesting access to your ${info.name} account.`}
        footer={
          <>
            <Button onClick={close} disabled={busy}>
              Cancel
            </Button>
            <Button variant="primary" loading={busy} onClick={() => void run(onConnect)}>
              Allow access
            </Button>
          </>
        }
      >
        <p className="text-[13px] font-medium text-ink">This lets the copilot:</p>
        <ul className="mt-2 space-y-2">
          {info.permissions.map((permission) => (
            <li key={permission} className="flex items-start gap-2 text-[13px] text-ink-secondary">
              <Check className="mt-0.5 size-3.5 shrink-0 text-emerald-600" aria-hidden />
              {permission}
            </li>
          ))}
        </ul>
        <p className="mt-4 text-xs text-ink-muted">
          Only the access listed above is requested. You can disconnect at any time from this page.
        </p>
        {error && <p className="mt-3 text-[13px] text-rose-600">{error}</p>}
      </Dialog>

      <Dialog
        open={dialog === 'disconnect'}
        onClose={close}
        tone="danger"
        title={`Disconnect ${info.name}?`}
        description="The copilot will stop using this source for new answers. Drafts you have already saved are kept."
        footer={
          <>
            <Button onClick={close} disabled={busy}>
              Cancel
            </Button>
            <Button variant="danger" loading={busy} onClick={() => void run(onDisconnect)}>
              Disconnect
            </Button>
          </>
        }
      >
        {error && <p className="text-[13px] text-rose-600">{error}</p>}
      </Dialog>
    </div>
  );
}
