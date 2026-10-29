import { NavLink } from 'react-router-dom';
import { IdCard, List, UserPlus } from 'lucide-react';

export function ClientManagementNav() {
  return (
    <nav aria-label="Client management" className="mb-6 flex gap-5 overflow-x-auto border-b border-line">
      {[
        { to: '/app/clients', label: 'Client directory', icon: List, end: true },
        { to: '/app/cases/onboarding', label: 'Onboarding requests', icon: UserPlus },
        { to: '/app/cases/verification', label: 'Document analysis', icon: IdCard },
      ].map(({ to, label, icon: Icon, end }) => (
        <NavLink
          key={to}
          to={to}
          end={end}
          className={({ isActive }) =>
            `flex shrink-0 items-center gap-2 border-b-2 py-3 text-[13px] ${isActive ? 'border-brand font-semibold text-ink' : 'border-transparent text-ink-secondary hover:text-ink'}`
          }
        >
          <Icon className="size-3.5" aria-hidden />
          {label}
        </NavLink>
      ))}
    </nav>
  );
}
