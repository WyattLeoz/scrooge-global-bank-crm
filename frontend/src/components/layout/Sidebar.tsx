import { NavLink } from 'react-router-dom';
import { ListChecks, Users, Megaphone } from 'lucide-react';
import clsx from 'clsx';
import { useStore } from '../../api/lifecycle';
import { BrandIcon } from './BrandIcon';

const AGENT_ID = 'agent-7';

export function Sidebar() {
  const { getQueue, agents } = useStore();
  const queueLength = getQueue(AGENT_ID).length;
  const me = agents.find((a) => a.id === AGENT_ID)!;

  const navItems = [
    { to: '/queue', label: 'My Queue', icon: ListChecks, badge: queueLength },
    { to: '/clients', label: 'Clients', icon: Users },
    { to: '/campaigns', label: 'Campaigns', icon: Megaphone },
  ];

  return (
    <aside className="w-64 shrink-0 h-screen sticky top-0 bg-white border-r border-slate-200 flex flex-col">
      <div className="px-4 py-5 border-b border-slate-200">
        <BrandIcon size="size-7" />
      </div>

      <nav className="flex-1 px-3 py-4 space-y-1">
        {navItems.map(({ to, label, icon: Icon, badge }) => (
          <NavLink
            key={to}
            to={to}
            className={({ isActive }) =>
              clsx(
                'flex items-center justify-between rounded-lg px-3 py-2 text-sm transition-colors',
                isActive ? 'bg-slate-100 text-ink font-semibold' : 'text-slate-600 hover:bg-slate-50 hover:text-ink',
              )
            }
          >
            <span className="flex items-center gap-2">
              <Icon size={16} />
              {label}
            </span>
            {typeof badge === 'number' && (
              <span className="bg-slate-100 text-slate-600 text-xs px-2 py-0.5 rounded-full font-mono tnum">{badge}</span>
            )}
          </NavLink>
        ))}
      </nav>

      <div className="px-3 py-4 border-t border-slate-200 flex items-center gap-2.5">
        <div className="w-8 h-8 rounded-lg bg-brand text-white flex items-center justify-center text-xs font-semibold shrink-0">
          {me.name
            .split(' ')
            .map((n) => n[0])
            .slice(0, 2)
            .join('')}
        </div>
        <div className="min-w-0 flex-1">
          <div className="text-sm font-medium text-ink truncate">{me.name}</div>
          <div className="text-[11px] text-slate-400 truncate">{me.role}</div>
          <div className="text-[11px] text-slate-400">Settings unavailable</div>
        </div>
      </div>
    </aside>
  );
}
