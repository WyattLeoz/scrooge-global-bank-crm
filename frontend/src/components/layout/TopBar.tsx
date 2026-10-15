import { useState } from 'react';
import { useToast } from '../../api/lifecycle';
import type { ReactNode } from 'react';
import { RefreshCw, Bell } from 'lucide-react';
import { Badge } from '../ui/LifecycleBadge';

export function TopBar({ breadcrumb, actions }: { breadcrumb: ReactNode; actions?: ReactNode }) {
  const toast = useToast();
  const [syncing, setSyncing] = useState(false);
  const [notifications, setNotifications] = useState(false);
  const sync = () => {
    setSyncing(true);
    window.setTimeout(() => {
      setSyncing(false);
      toast.show('Demo data refreshed');
    }, 600);
  };
  return (
    <header className="h-14 shrink-0 bg-white border-b border-slate-200 flex items-center justify-between gap-4 px-6">
      <div className="min-w-0 truncate text-sm text-slate-600">{breadcrumb}</div>
      <div className="flex shrink-0 items-center gap-4">
        <Badge tone="emerald">Demo workspace</Badge>
        <button type="button" aria-label="Sync demo data" onClick={sync} disabled={syncing} className="text-slate-400 hover:text-ink">
          <RefreshCw size={16} className={syncing ? 'animate-spin' : undefined} />
        </button>
        <button
          type="button"
          aria-label="Notifications"
          aria-expanded={notifications}
          onClick={() => setNotifications((v) => !v)}
          className="relative text-slate-400 hover:text-ink"
        >
          <Bell size={16} />
        </button>
        {notifications && (
          <div className="absolute right-6 top-12 z-30 rounded-lg border border-slate-200 bg-white p-4 text-xs text-slate-500 shadow-sm">
            No demo notifications.
          </div>
        )}
        {actions}
      </div>
    </header>
  );
}
