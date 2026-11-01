import { useLayoutEffect, useRef, useState, type ReactNode, type RefObject } from 'react';

interface Option<T extends string> {
  value: T;
  label: ReactNode;
}

/**
 * Where the selected option sits in its group, for an indicator that slides between options. Measured before paint on
 * every render, since counts in labels change widths. The indicator slides only when another option is chosen. When the
 * chosen one changes size, as its count or the font loads, it follows at once, so nothing moves on page load.
 */
function useIndicator(group: RefObject<HTMLElement | null>, selected: string) {
  const [place, setPlace] = useState<{ x: number; width: number; moved: boolean } | null>(null);
  const placedOn = useRef<HTMLElement | null>(null);
  useLayoutEffect(() => {
    const active = group.current?.querySelector<HTMLElement>(selected) ?? null;
    const next = active ? { x: active.offsetLeft, width: active.offsetWidth } : null;
    if (next?.x === place?.x && next?.width === place?.width) return;
    const moved = placedOn.current !== null && active !== placedOn.current;
    placedOn.current = active;
    setPlace(next && { ...next, moved });
  });
  return place && { x: place.x, width: place.width, transitionDuration: place.moved ? undefined : '0s' };
}

/**
 * A mask that fades a row which scrolls sideways at whichever end has more beyond it, so on a phone it's clear there are
 * more options than fit. Rows that fit get none.
 */
function useOverflowFade(row: RefObject<HTMLElement | null>) {
  const [mask, setMask] = useState<string>();
  useLayoutEffect(() => {
    const el = row.current;
    if (!el) return;
    const measure = () => {
      const start = el.scrollLeft > 1;
      const end = el.scrollLeft + el.clientWidth < el.scrollWidth - 1;
      setMask(
        start || end
          ? `linear-gradient(to right, ${start ? 'transparent' : '#000'}, #000 24px, #000 calc(100% - 24px), ${end ? 'transparent' : '#000'})`
          : undefined,
      );
    };
    measure();
    el.addEventListener('scroll', measure, { passive: true });
    const resize = new ResizeObserver(measure);
    resize.observe(el);
    return () => {
      el.removeEventListener('scroll', measure);
      resize.disconnect();
    };
  }, [row]);
  return mask;
}

/** Brings a chosen option clear of its row's faded edges; the row's `scroll-px-6` keeps that margin. */
function reveal(option: HTMLElement) {
  option.scrollIntoView({
    block: 'nearest',
    inline: 'nearest',
    behavior: matchMedia('(prefers-reduced-motion: reduce)').matches ? 'auto' : 'smooth',
  });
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
  const group = useRef<HTMLDivElement>(null);
  const thumb = useIndicator(group, '[aria-checked="true"]');
  const mask = useOverflowFade(group);
  return (
    <div
      ref={group}
      role="radiogroup"
      aria-label={label}
      style={{ maskImage: mask }}
      className="relative inline-flex max-w-full scroll-px-6 gap-0.5 overflow-x-auto rounded-md bg-slate-100 p-0.5 [scrollbar-width:none] [&::-webkit-scrollbar]:hidden"
    >
      {/* The thumb resizes by width: scaling would bend its rounded corners and ring. */}
      {thumb && (
        <span
          aria-hidden
          style={{ translate: `${thumb.x}px 0`, width: thumb.width, transitionDuration: thumb.transitionDuration }}
          className="pointer-events-none absolute inset-y-0.5 left-0 rounded bg-white shadow-[0_1px_2px_rgb(0_0_0/0.06)] ring-1 ring-line transition-[translate,width] duration-200 ease-out"
        />
      )}
      {options.map((o) => {
        const active = o.value === value;
        return (
          // biome-ignore lint/a11y/useSemanticElements: a styled segmented control; the button carries the radio semantics
          <button
            key={o.value}
            type="button"
            role="radio"
            aria-checked={active}
            onClick={(e) => {
              reveal(e.currentTarget);
              onChange(o.value);
            }}
            className={`relative h-7 rounded px-2.5 text-xs font-medium whitespace-nowrap transition-colors ${
              active ? 'text-ink' : 'text-ink-secondary hover:text-ink'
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
  const list = useRef<HTMLDivElement>(null);
  const underline = useIndicator(list, '[aria-selected="true"]');
  const mask = useOverflowFade(list);
  return (
    <div
      ref={list}
      role="tablist"
      aria-label={label}
      style={{ maskImage: mask }}
      className="relative flex scroll-px-6 gap-6 overflow-x-auto shadow-[inset_0_-1px_0_var(--color-line)] [scrollbar-width:none] [&::-webkit-scrollbar]:hidden"
    >
      {/* A 1px bar stretched to the tab's width, so the underline moves and resizes without layout. */}
      {underline && (
        <span
          aria-hidden
          style={{ translate: `${underline.x}px 0`, scale: `${underline.width} 1`, transitionDuration: underline.transitionDuration }}
          className="pointer-events-none absolute bottom-0 left-0 h-0.5 w-px origin-left bg-brand transition-[translate,scale] duration-200 ease-out"
        />
      )}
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
            onClick={(e) => {
              reveal(e.currentTarget);
              onChange(o.value);
            }}
            className={`flex h-10 items-center gap-2 border-b-2 border-transparent text-[13px] font-medium whitespace-nowrap transition-colors ${
              active ? 'text-ink' : 'text-ink-secondary hover:text-ink'
            }`}
          >
            {o.label}
            {o.count !== undefined && (
              <span className={`px-1 text-xs tnum ${active ? 'text-ink-secondary' : 'text-ink-muted'}`}>{o.count}</span>
            )}
          </button>
        );
      })}
    </div>
  );
}
