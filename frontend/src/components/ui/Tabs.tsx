import type { ReactNode } from 'react';

interface Option<T extends string> {
  value: T;
  label: ReactNode;
}

/** Segmented filter control, as in the registry header. */
export function Segmented<T extends string>({
  value,
  options,
  onChange,
  label,
}: {
  value: T;
  options: Option<T>[];
  onChange: (value: T) => void;
  label: string;
}) {
  return (
    <div role="radiogroup" aria-label={label} className="inline-flex max-w-full overflow-x-auto gap-0.5 rounded-md bg-slate-100 p-0.5">
      {options.map((o) => {
        const active = o.value === value;
        return (
          // biome-ignore lint/a11y/useSemanticElements: a styled segmented control; the button carries the radio semantics
          <button
            key={o.value}
            type="button"
            role="radio"
            aria-checked={active}
            onClick={() => onChange(o.value)}
            className={`h-7 rounded px-2.5 text-xs font-medium whitespace-nowrap transition-colors ${
              active ? 'bg-white text-ink shadow-[0_1px_2px_rgb(0_0_0/0.06)] ring-1 ring-line' : 'text-ink-secondary hover:text-ink'
            }`}
          >
            {o.label}
          </button>
        );
      })}
    </div>
  );
}

/** Underlined section tabs, as in the client workbench. */
export function Tabs<T extends string>({
  value,
  options,
  onChange,
  label,
}: {
  value: T;
  options: Array<Option<T> & { count?: number }>;
  onChange: (value: T) => void;
  label: string;
}) {
  return (
    <div
      role="tablist"
      aria-label={label}
      className="flex gap-6 overflow-x-auto shadow-[inset_0_-1px_0_var(--color-line)] [scrollbar-width:none] [&::-webkit-scrollbar]:hidden"
    >
      {options.map((o) => {
        const active = o.value === value;
        return (
          <button
            key={o.value}
            type="button"
            role="tab"
            aria-selected={active}
            id={`tab-${o.value}`}
            aria-controls={`panel-${o.value}`}
            onClick={() => onChange(o.value)}
            className={`flex h-10 items-center gap-2 border-b-2 text-[13px] font-medium whitespace-nowrap transition-colors ${
              active ? 'border-brand text-ink' : 'border-transparent text-ink-secondary hover:text-ink'
            }`}
          >
            {o.label}
            {o.count !== undefined && (
              <span className={`rounded px-1.5 font-mono text-[10px] font-semibold tnum ${active ? 'text-ink' : 'text-ink-secondary'}`}>
                {o.count}
              </span>
            )}
          </button>
        );
      })}
    </div>
  );
}
