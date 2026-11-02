import type { MailboxStatus, MeetingSources } from '../../api/clientRequests';

export type ConnectorId = 'gmail' | 'calendar';
export type ConnectorPill = 'CONNECTED' | 'NOT CONNECTED' | 'RECONNECT';
export type ConnectorAction = 'Connect' | 'Reconnect' | 'Disconnect';

export interface ConnectorRow {
  id: ConnectorId;
  name: string;
  description: string;
  /** The parts of the CRM that read this connector. */
  usedBy: string;
  pill: ConnectorPill;
  /** The account the agent connected, when the service knows it. */
  account: string | null;
  /** When the source was last read, as an ISO timestamp. */
  syncedAt: string | null;
  /** Null when there is nothing the agent can do, for example while loading or when the deployment has no setup for it. */
  action: ConnectorAction | null;
  /** Extra one-line explanation shown under the row, or null. */
  note: string | null;
}

/** Where an agent manages their connectors. */
export const CONNECTED_APPS_PATH = '/app/profile/connected-apps';

const DESCRIPTION: Record<ConnectorId, string> = {
  gmail: 'Client emails become cases.',
  calendar: 'Meetings with your clients.',
};

const NAME: Record<ConnectorId, string> = { gmail: 'Gmail', calendar: 'Google Calendar' };

const USED_BY: Record<ConnectorId, string> = {
  gmail: 'Request inbox and replies to clients',
  calendar: 'Meeting briefs, the notetaker and meeting notes on cases',
};

function row(id: ConnectorId, rest: Partial<Omit<ConnectorRow, 'id' | 'name' | 'description' | 'usedBy'>>): ConnectorRow {
  return {
    id,
    name: NAME[id],
    description: DESCRIPTION[id],
    usedBy: USED_BY[id],
    pill: 'NOT CONNECTED',
    account: null,
    syncedAt: null,
    action: null,
    note: null,
    ...rest,
  };
}

function gmailRow(mailbox: MailboxStatus | null): ConnectorRow {
  switch (mailbox?.state) {
    case 'CONNECTED':
      return row('gmail', { pill: 'CONNECTED', account: mailbox.emailAddress, syncedAt: mailbox.lastFetchedAt, action: 'Disconnect' });
    case 'NEEDS_REAUTH':
      return row('gmail', { pill: 'RECONNECT', account: mailbox.emailAddress, action: 'Reconnect' });
    case 'NOT_CONNECTED':
      return row('gmail', { action: 'Connect' });
    default:
      // Still loading, or the deployment has no Google client: nothing to offer.
      return row('gmail', {});
  }
}

function calendarRow(sources: MeetingSources | null): ConnectorRow {
  if (!sources) return row('calendar', {});
  const { calendar } = sources;
  if (sources.builtIn) return row('calendar', { pill: 'CONNECTED' });
  switch (calendar.state) {
    case 'CONNECTED':
      return row('calendar', {
        pill: 'CONNECTED',
        account: calendar.accountEmail,
        syncedAt: calendar.lastUsedAt,
        // An older Gmail grant has no separate connection to remove; connecting here replaces it.
        action: calendar.viaGmail ? 'Connect' : 'Disconnect',
        note: calendar.viaGmail ? 'Using your Gmail permission. Connect Google Calendar to manage it on its own.' : null,
      });
    case 'RECONNECT':
      return row('calendar', { pill: 'RECONNECT', account: calendar.accountEmail, action: 'Reconnect' });
    case 'NOT_CONNECTED':
      return row('calendar', { action: 'Connect' });
    case 'NOT_CONFIGURED':
      return row('calendar', {});
  }
}

/** One row per connector, in the order the panel lists them. */
export function connectorRows(mailbox: MailboxStatus | null, sources: MeetingSources | null): ConnectorRow[] {
  return [gmailRow(mailbox), calendarRow(sources)];
}

/** "Connected as a@x.com · Synced 5 min ago"; null when the row is not connected. The account may be unknown. */
export function connectedLine(row: ConnectorRow, relative: (iso: string) => string): string | null {
  if (row.pill !== 'CONNECTED') return null;
  const parts: string[] = [];
  if (row.account) parts.push(`Connected as ${row.account}`);
  if (row.syncedAt) parts.push(`Synced ${relative(row.syncedAt)}`);
  return parts.length ? parts.join(' · ') : null;
}

export interface LandingNotice {
  tone: 'emerald' | 'rose';
  text: string;
}

/**
 * Google's consent screen sends the agent back to the inbox with ?gmail= or ?calendar=, because the case
 * service names the inbox as its landing page. The inbox passes that on to Connected apps; null otherwise.
 */
export function googleReturnTarget(search: URLSearchParams): string | null {
  const kept = new URLSearchParams();
  for (const key of ['gmail', 'calendar']) {
    const value = search.get(key);
    if (value !== null) kept.set(key, value);
  }
  const query = kept.toString();
  return query ? `${CONNECTED_APPS_PATH}?${query}` : null;
}

/**
 * What to tell the agent after Google sends them back with ?gmail= or ?calendar=.
 * The Gmail "connected" message only applies while Gmail really shows as connected.
 */
export function landingNotices(gmail: string | null, calendar: string | null, gmailConnected: boolean): LandingNotice[] {
  const notices: LandingNotice[] = [];
  if (gmail === 'connected' && gmailConnected) notices.push({ tone: 'emerald', text: 'Gmail connected. Fetch to import client emails.' });
  if (gmail === 'failed') notices.push({ tone: 'rose', text: 'Gmail was not connected. Try again and allow reading and sending email.' });
  if (calendar === 'connected') notices.push({ tone: 'emerald', text: 'Google Calendar connected.' });
  if (calendar === 'failed')
    notices.push({ tone: 'rose', text: 'Google Calendar was not connected. Try again and allow access to your events.' });
  return notices;
}

export function connectorsHint(rows: ConnectorRow[]): { connected: number; needsAttention: boolean; label: string } {
  const connected = rows.filter((r) => r.pill === 'CONNECTED').length;
  return { connected, needsAttention: rows.some((r) => r.pill === 'RECONNECT'), label: `Connected apps · ${connected} connected` };
}
