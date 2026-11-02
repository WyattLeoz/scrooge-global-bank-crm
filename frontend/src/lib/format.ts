import type { UserRole } from '@/api/types';

const SG = 'en-SG';
const TZ = 'Asia/Singapore';

export function shortId(id: string | null | undefined, prefix = '') {
  if (!id) return '—';
  const compact = id.replace(/-/g, '');
  return `${prefix}${compact.slice(0, 4)}…${compact.slice(-3)}`;
}

export function formatDate(value: string | null | undefined) {
  if (!value) return '—';
  const d = new Date(value.length === 10 ? `${value}T00:00:00+08:00` : value);
  return new Intl.DateTimeFormat(SG, { day: '2-digit', month: 'short', year: 'numeric', timeZone: TZ }).format(d);
}

export function formatDateTime(value: string | null | undefined) {
  if (!value) return '—';
  const d = new Date(value);
  const date = new Intl.DateTimeFormat('en-CA', { year: 'numeric', month: '2-digit', day: '2-digit', timeZone: TZ }).format(d);
  const time = new Intl.DateTimeFormat(SG, { hour: '2-digit', minute: '2-digit', second: '2-digit', hour12: false, timeZone: TZ }).format(
    d,
  );
  return `${date} ${time}`;
}

/** Time between two instants as "45s", "3m 05s" or "1h 02m"; "—" while the end is unknown. */
export function formatDuration(start: string, end: string | null) {
  if (!end) return '—';
  const seconds = Math.max(0, Math.round((Date.parse(end) - Date.parse(start)) / 1000));
  if (seconds < 60) return `${seconds}s`;
  const pad = (n: number) => String(n).padStart(2, '0');
  if (seconds < 3600) return `${Math.floor(seconds / 60)}m ${pad(seconds % 60)}s`;
  return `${Math.floor(seconds / 3600)}h ${pad(Math.floor(seconds / 60) % 60)}m`;
}

/** A file size as "812 B", "4.2 KB" or "2.45 MB", counting in 1024s as the rest of the app does. */
export function formatBytes(bytes: number) {
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
  return `${(bytes / (1024 * 1024)).toFixed(2)} MB`;
}

export function formatRelative(value: string) {
  const diff = Date.now() - new Date(value).getTime();
  const minutes = Math.round(diff / 60_000);
  if (minutes < 1) return 'Just now';
  if (minutes < 60) return `${minutes} min ago`;
  const hours = Math.round(minutes / 60);
  if (hours < 24) return `${hours} h ago`;
  const days = Math.round(hours / 24);
  if (days < 30) return `${days} d ago`;
  return formatDate(value);
}

export function formatSgd(amount: number) {
  return `S$${new Intl.NumberFormat(SG, { minimumFractionDigits: 2, maximumFractionDigits: 4 }).format(amount)}`;
}

/** Formats the positive API amount with its currency; preserves up to the contract's 4 decimals. */
export function formatAmount(amount: number | string, currency = 'SGD'): string {
  const numeric = typeof amount === 'string' ? Number(amount) : amount;
  if (!Number.isFinite(numeric)) return `${currency} —`;
  const symbol = currency === 'SGD' ? 'S$' : `${currency} `;
  return `${symbol}${new Intl.NumberFormat(SG, { minimumFractionDigits: 2, maximumFractionDigits: 4 }).format(numeric)}`;
}

export function initials(first: string, last: string) {
  return `${first.trim()[0] ?? ''}${last.trim()[0] ?? ''}`.toUpperCase();
}

export const roleLabel: Record<UserRole, string> = {
  AGENT: 'Agent',
  ADMIN: 'Admin',
  ROOT_ADMIN: 'Root Admin',
};

export function titleCase(value: string) {
  return value
    .toLowerCase()
    .split('_')
    .map((w) => w.charAt(0).toUpperCase() + w.slice(1))
    .join(' ');
}
