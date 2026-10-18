import { Check, X } from 'lucide-react';
import { PASSWORD_RULES } from '@/auth/passwordPolicy';

/** Live checklist of the password rules, ticked as the person types. */
export function PasswordRequirements({ value, confirm }: { value: string; confirm?: string }) {
  const rows = [
    ...PASSWORD_RULES.map((rule) => ({ id: rule.id, label: rule.label, met: rule.test(value) })),
    ...(confirm === undefined ? [] : [{ id: 'match', label: 'Both passwords match', met: value.length > 0 && value === confirm }]),
  ];
  return (
    <div className="rounded-lg border border-line bg-slate-50 px-4 py-3" aria-live="polite">
      <p className="text-[12px] font-medium text-ink-secondary">Your password needs:</p>
      <ul className="mt-1.5 space-y-1">
        {rows.map((row) => (
          <li key={row.id} className={`flex items-center gap-2 text-[12px] ${row.met ? 'text-emerald-700' : 'text-ink-secondary'}`}>
            {row.met ? <Check className="size-3.5 shrink-0" aria-hidden /> : <X className="size-3.5 shrink-0 text-slate-400" aria-hidden />}
            <span>
              {row.label}
              <span className="sr-only">{row.met ? ' (met)' : ' (not met)'}</span>
            </span>
          </li>
        ))}
      </ul>
    </div>
  );
}
