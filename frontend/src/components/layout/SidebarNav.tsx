import { type MouseEvent, useEffect, useMemo, useRef, useState } from 'react';
import { NavLink, useNavigate } from 'react-router-dom';
import {
  closestCenter,
  DndContext,
  type DragEndEvent,
  KeyboardSensor,
  type Modifier,
  MouseSensor,
  TouchSensor,
  useSensor,
  useSensors,
} from '@dnd-kit/core';
import { SortableContext, sortableKeyboardCoordinates, useSortable, verticalListSortingStrategy } from '@dnd-kit/sortable';
import { CSS } from '@dnd-kit/utilities';
import type { LayoutGrid } from 'lucide-react';
import {
  applyOrder,
  isCustomised,
  isTypingTarget,
  movePath,
  readOrders,
  SHORTCUT_SLOTS,
  type SavedOrders,
  shortcutSlot,
  writeOrders,
} from '@/lib/navOrder';

export interface NavItem {
  to: string;
  label: string;
  icon: typeof LayoutGrid;
  count?: number;
  end?: boolean;
  preview?: boolean;
}

export interface NavGroupSpec {
  title: string;
  items: NavItem[];
}

/** Classes that apply only on wide screens with the sidebar collapsed to icons; a phone's drawer always shows labels. */
export const railOnly = (collapsed: boolean, classes: string) => (collapsed ? classes : '');

/** Holding ⌥ this long shows the numbers, so a quick ⌥-something elsewhere doesn't flash them. */
const HINT_DELAY_MS = 120;
/** Quick and settled: tabs make way for a dragged one without bouncing. */
const SLIDE = { duration: 180, easing: 'cubic-bezier(0.2, 0, 0, 1)' };
const CLICK_AFTER_DROP_MS = 300;
const verticalOnly: Modifier = ({ transform }) => ({ ...transform, x: 0 });

const reducedMotion = () => typeof window !== 'undefined' && window.matchMedia?.('(prefers-reduced-motion: reduce)').matches;

/**
 * The sidebar's tabs. Hold ⌥ (Alt) to see a number beside each of the first nine and press ⌥1–⌥9 to go there; drag a
 * tab (or focus it, press Space, then ↑/↓ and Space) to reorder it within its group. The order is kept in this browser
 * and the numbers follow it.
 */
export function SidebarNav({ groups, collapsed, onNavigate }: { groups: NavGroupSpec[]; collapsed: boolean; onNavigate: () => void }) {
  const navigate = useNavigate();
  const [orders, setOrders] = useState<SavedOrders>(readOrders);
  const [hint, setHint] = useState(false);
  const ordered = useMemo(() => groups.map((g) => ({ ...g, items: applyOrder(g.items, orders[g.title]) })), [groups, orders]);
  const slots = useMemo(() => {
    const flat = ordered.flatMap((g) => g.items).slice(0, SHORTCUT_SLOTS);
    return new Map(flat.map((item, i) => [item.to, i + 1]));
  }, [ordered]);

  // Kept in a ref so the key listener, added once, always jumps by the current order.
  const flatRef = useRef<NavItem[]>([]);
  flatRef.current = ordered.flatMap((g) => g.items);
  const goRef = useRef(onNavigate);
  goRef.current = onNavigate;

  useEffect(() => {
    let timer: number | undefined;
    const hide = () => {
      window.clearTimeout(timer);
      setHint(false);
    };
    const down = (e: KeyboardEvent) => {
      if (e.key === 'Alt' && !e.ctrlKey && !e.metaKey && !e.repeat) {
        window.clearTimeout(timer);
        timer = window.setTimeout(() => setHint(true), HINT_DELAY_MS);
        return;
      }
      const slot = shortcutSlot(e);
      if (slot === null || isTypingTarget(e.target)) return;
      const item = flatRef.current[slot - 1];
      if (!item) return;
      e.preventDefault();
      hide();
      navigate(item.to);
      goRef.current();
    };
    const up = (e: KeyboardEvent) => {
      if (e.key === 'Alt') hide();
    };
    window.addEventListener('keydown', down);
    window.addEventListener('keyup', up);
    window.addEventListener('blur', hide);
    return () => {
      hide();
      window.removeEventListener('keydown', down);
      window.removeEventListener('keyup', up);
      window.removeEventListener('blur', hide);
    };
  }, [navigate]);

  const save = (next: SavedOrders) => {
    setOrders(next);
    writeOrders(next);
  };

  return (
    <>
      {ordered.map((group) => (
        <SortableGroup
          key={group.title}
          group={group}
          collapsed={collapsed}
          hint={hint}
          slots={slots}
          onNavigate={onNavigate}
          onReorder={(paths) => save({ ...orders, [group.title]: paths })}
        />
      ))}
      {isCustomised(groups, orders) && (
        <button
          type="button"
          onClick={() => save({})}
          className={`px-2.5 text-xs text-ink-muted hover:text-ink ${railOnly(collapsed, 'lg:hidden')}`}
        >
          Reset tab order
        </button>
      )}
    </>
  );
}

function SortableGroup({
  group,
  collapsed,
  hint,
  slots,
  onNavigate,
  onReorder,
}: {
  group: NavGroupSpec;
  collapsed: boolean;
  hint: boolean;
  slots: Map<string, number>;
  onNavigate: () => void;
  onReorder: (paths: string[]) => void;
}) {
  const paths = group.items.map((item) => item.to);
  const label = (id: string | number) => group.items.find((item) => item.to === id)?.label ?? 'Tab';
  const position = (id: string | number) => `${paths.indexOf(String(id)) + 1} of ${paths.length} in ${group.title}`;
  const sensors = useSensors(
    // A few pixels of movement before a drag starts, so a click is still a click.
    useSensor(MouseSensor, { activationConstraint: { distance: 6 } }),
    // On touch, a short hold, so the drawer still scrolls.
    useSensor(TouchSensor, { activationConstraint: { delay: 250, tolerance: 6 } }),
    useSensor(KeyboardSensor, {
      coordinateGetter: sortableKeyboardCoordinates,
      keyboardCodes: { start: ['Space'], cancel: ['Escape'], end: ['Space', 'Enter'] },
    }),
  );
  // A drag ends with the pointer still over a tab, and the browser follows the drop with a click. dnd-kit stops that
  // click from reaching React, but a link would still be followed, so it is cancelled here first, while dragging and
  // for a moment after.
  const dragging = useRef(false);
  const quietUntil = useRef(0);
  const settle = () => {
    dragging.current = false;
    quietUntil.current = performance.now() + CLICK_AFTER_DROP_MS;
  };
  useEffect(() => {
    const cancel = (e: globalThis.MouseEvent) => {
      if (dragging.current || performance.now() < quietUntil.current) e.preventDefault();
    };
    window.addEventListener('click', cancel, true);
    return () => window.removeEventListener('click', cancel, true);
  }, []);

  const end = (event: DragEndEvent) => {
    settle();
    const over = event.over?.id;
    if (over && over !== event.active.id) onReorder(movePath(paths, String(event.active.id), String(over)));
  };

  return (
    <div>
      <p className={`eyebrow mb-1.5 px-2.5 ${railOnly(collapsed, 'lg:sr-only')}`}>{group.title}</p>
      <DndContext
        sensors={sensors}
        collisionDetection={closestCenter}
        modifiers={[verticalOnly]}
        onDragStart={() => {
          dragging.current = true;
        }}
        onDragEnd={end}
        onDragCancel={settle}
        accessibility={{
          screenReaderInstructions: {
            draggable: 'To move this tab, press Space, use the up and down arrow keys, then press Space again. Escape cancels.',
          },
          announcements: {
            onDragStart: ({ active }) => `Picked up ${label(active.id)}.`,
            onDragOver: ({ active, over }) => (over ? `${label(active.id)} is now ${position(over.id)}.` : undefined),
            onDragEnd: ({ active, over }) => `${label(active.id)} dropped${over ? `, ${position(over.id)}` : ''}.`,
            onDragCancel: ({ active }) => `Moving ${label(active.id)} cancelled.`,
          },
        }}
      >
        <SortableContext items={paths} strategy={verticalListSortingStrategy}>
          <ul className="space-y-px">
            {group.items.map((item) => (
              <SortableTab
                key={item.to}
                item={item}
                collapsed={collapsed}
                hint={hint}
                slot={slots.get(item.to)}
                onClick={(e) => {
                  if (dragging.current || performance.now() < quietUntil.current) {
                    e.preventDefault();
                    return;
                  }
                  onNavigate();
                }}
              />
            ))}
          </ul>
        </SortableContext>
      </DndContext>
    </div>
  );
}

function SortableTab({
  item,
  collapsed,
  hint,
  slot,
  onClick,
}: {
  item: NavItem;
  collapsed: boolean;
  hint: boolean;
  slot: number | undefined;
  onClick: (e: MouseEvent<HTMLAnchorElement>) => void;
}) {
  const { setNodeRef, listeners, attributes, transform, transition, isDragging } = useSortable({
    id: item.to,
    transition: reducedMotion() ? null : SLIDE,
  });
  const style = { transform: CSS.Translate.toString(transform), transition };
  const shortcut = slot ? `Alt+${slot}` : undefined;

  return (
    <li
      ref={setNodeRef}
      style={style}
      className={`relative rounded-md ${isDragging ? 'z-10 bg-white shadow-[0_4px_16px_rgb(15_23_42/0.12)] ring-1 ring-line' : ''}`}
    >
      <NavLink
        to={item.to}
        end={item.end}
        onClick={onClick}
        title={collapsed ? item.label : undefined}
        aria-label={collapsed ? item.label : undefined}
        aria-keyshortcuts={shortcut}
        aria-describedby={attributes['aria-describedby']}
        aria-roledescription="sortable tab"
        // Browsers drag links on their own and open them where they're dropped; this list does its own dragging.
        draggable={false}
        {...listeners}
        className={({ isActive }) =>
          `flex h-8 items-center gap-2.5 rounded-md px-2.5 text-[13px] font-medium transition-colors ${railOnly(
            collapsed,
            'lg:justify-center lg:px-0',
          )} ${isDragging ? 'cursor-grabbing' : ''} ${
            isActive ? 'bg-slate-200/70 text-ink' : 'text-ink-secondary hover:bg-slate-100 hover:text-ink'
          }`
        }
      >
        <item.icon className="size-4 shrink-0" strokeWidth={1.75} aria-hidden />
        <span className={`flex-1 truncate ${railOnly(collapsed, 'lg:hidden')}`}>{item.label}</span>
        {item.preview && <span className={`text-[10px] font-normal text-ink-muted ${railOnly(collapsed, 'lg:hidden')}`}>Preview</span>}
        {item.count !== undefined && !(hint && slot) && (
          <span className={`text-xs text-ink-muted tnum ${railOnly(collapsed, 'lg:hidden')}`}>{item.count}</span>
        )}
      </NavLink>
      {slot && (
        <kbd
          aria-hidden
          className={`pointer-events-none absolute top-1/2 grid h-5 min-w-5 -translate-y-1/2 place-items-center rounded border border-line bg-white px-1 font-sans text-[11px] font-medium text-ink-secondary shadow-[0_1px_0_rgb(15_23_42/0.06)] transition-[opacity,transform] duration-150 ease-out motion-reduce:transition-none ${
            collapsed ? 'right-0.5 lg:top-1 lg:translate-y-0 lg:h-4 lg:min-w-4 lg:text-[10px]' : 'right-2'
          } ${hint ? 'translate-x-0 opacity-100' : 'translate-x-0.5 opacity-0'}`}
        >
          {slot}
        </kbd>
      )}
    </li>
  );
}
