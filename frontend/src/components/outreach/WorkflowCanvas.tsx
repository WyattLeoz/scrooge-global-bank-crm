import { useState } from 'react';
import {
  DndContext,
  DragOverlay,
  KeyboardSensor,
  PointerSensor,
  useDraggable,
  useDroppable,
  useSensor,
  useSensors,
  closestCenter,
  type DragEndEvent,
} from '@dnd-kit/core';
import { SortableContext, useSortable, sortableKeyboardCoordinates, verticalListSortingStrategy } from '@dnd-kit/sortable';
import { CSS } from '@dnd-kit/utilities';
import {
  ArrowDown,
  ArrowDownToLine,
  ArrowUp,
  Check,
  Clock3,
  Flag,
  GripVertical,
  LockKeyhole,
  Mail,
  Phone,
  Plus,
  ShieldCheck,
  Sparkles,
} from 'lucide-react';
import type { VisualWorkflowDefinition, WorkflowStep } from '@/api/outreachWorkflows';
import { insertAction, reorderStep, stepSummary } from '@/lib/workflowBuilder';

const icons = { ELIGIBILITY: ShieldCheck, EMAIL: Mail, WAIT: Clock3, CALL_TASK: Phone, END: Flag };
export function PaletteBlock({ type, disabled }: { type: 'EMAIL' | 'CALL_TASK'; disabled: boolean }) {
  const drag = useDraggable({ id: `palette:${type}`, disabled });
  const Icon = type === 'EMAIL' ? Mail : Phone;
  return (
    <button
      type="button"
      ref={drag.setNodeRef}
      {...drag.attributes}
      {...drag.listeners}
      disabled={disabled}
      aria-label={`Drag ${type === 'EMAIL' ? 'reminder email' : 'call task'} from palette`}
      className="flex w-full touch-none items-center gap-3 rounded-lg border border-line bg-white p-3 text-left text-xs disabled:opacity-40 focus-visible:outline-2 focus-visible:outline-brand"
    >
      <span className="rounded-md bg-slate-100 p-2">
        <Icon size={16} />
      </span>
      <span className="flex-1">
        <strong className="block">{type === 'EMAIL' ? 'Reminder email' : 'Follow-up call'}</strong>
        <span className="text-ink-secondary">Includes a required wait</span>
      </span>
      <GripVertical size={14} className="text-ink-muted" />
    </button>
  );
}
function Slot({
  index,
  definition,
  active,
  disabled,
  onInsert,
}: {
  index: number;
  definition: VisualWorkflowDefinition;
  active: string | null;
  disabled: boolean;
  onInsert: (type: 'EMAIL' | 'CALL_TASK', index: number) => void;
}) {
  const drop = useDroppable({ id: `slot:${index}`, disabled });
  let reason = '',
    valid = false;
  if (active?.startsWith('palette:')) {
    try {
      insertAction(definition, active.slice(8) as 'EMAIL' | 'CALL_TASK', index, 'preview');
      valid = true;
    } catch (e) {
      reason = (e as Error).message;
    }
  }
  const canEmail = (() => {
    try {
      insertAction(definition, 'EMAIL', index, 'preview');
      return true;
    } catch {
      return false;
    }
  })();
  const canCall = (() => {
    try {
      insertAction(definition, 'CALL_TASK', index, 'preview');
      return true;
    } catch {
      return false;
    }
  })();
  return (
    <div
      ref={drop.setNodeRef}
      data-testid={`drop-slot-${index}`}
      data-drag-over={drop.isOver}
      className={`relative flex min-h-10 items-center justify-center gap-2 border-y border-dashed transition-colors ${drop.isOver ? (valid ? 'border-emerald-500 bg-emerald-50' : 'border-rose-400 bg-rose-50') : active && valid ? 'border-emerald-300 bg-emerald-50/50' : 'border-transparent'}`}
    >
      <span aria-hidden className="absolute top-0 bottom-0 left-1/2 -z-0 w-px bg-slate-200" />
      {active ? (
        <span className={`relative z-10 rounded bg-white px-2 text-[10px] ${valid ? 'text-emerald-800' : 'text-ink-muted'}`}>
          {drop.isOver && reason ? reason : valid ? 'Drop action here' : 'Protected position'}
        </span>
      ) : !disabled && (canEmail || canCall) ? (
        <div className="relative z-10 flex gap-1 rounded-full bg-white p-1">
          {canEmail && (
            <button
              type="button"
              aria-label={`Add reminder email at position ${index}`}
              className="flex items-center gap-1 rounded-full border border-line px-2 py-1 text-[10px] hover:border-brand focus-visible:outline-2"
              onClick={() => onInsert('EMAIL', index)}
            >
              <Plus size={11} />
              Email
            </button>
          )}
          {canCall && (
            <button
              type="button"
              aria-label={`Add call task at position ${index}`}
              className="flex items-center gap-1 rounded-full border border-line px-2 py-1 text-[10px] hover:border-brand focus-visible:outline-2"
              onClick={() => onInsert('CALL_TASK', index)}
            >
              <Plus size={11} />
              Call
            </button>
          )}
        </div>
      ) : (
        <ArrowDown size={13} className="relative bg-[#f7f8f6] text-ink-muted" />
      )}
    </div>
  );
}
function CanvasCard({
  step,
  selected,
  readOnly,
  difference,
  onSelect,
  onMove,
  definition,
}: {
  step: WorkflowStep;
  selected: boolean;
  readOnly: boolean;
  difference?: string;
  onSelect: () => void;
  onMove: (direction: number) => void;
  definition: VisualWorkflowDefinition;
}) {
  const locked = ['ELIGIBILITY', 'END'].includes(step.type);
  const Icon = icons[step.type];
  const peers = definition.steps.filter((s) => s.type === step.type);
  const peerIndex = peers.findIndex((s) => s.id === step.id);
  const movable = !readOnly && ['EMAIL', 'WAIT'].includes(step.type) && peers.length > 1;
  const sort = useSortable({ id: step.id, disabled: !movable });
  return (
    <div
      ref={sort.setNodeRef}
      style={{ transform: CSS.Transform.toString(sort.transform), transition: sort.transition, opacity: sort.isDragging ? 0.35 : 1 }}
      data-testid={`step-card-${step.id}`}
      data-drag-over={sort.isOver}
      className={`relative rounded-lg border bg-white shadow-sm ${selected ? 'border-brand ring-1 ring-brand/20' : 'border-line'} ${difference ? 'border-amber-400 bg-amber-50/60' : ''}`}
    >
      <div className="flex items-center gap-2 p-3">
        <span className={`rounded-lg p-2.5 ${step.type === 'EMAIL' ? 'bg-emerald-50 text-emerald-800' : 'bg-slate-100 text-slate-600'}`}>
          <Icon size={17} />
        </span>
        <button
          type="button"
          onClick={onSelect}
          aria-pressed={selected}
          className="min-w-0 flex-1 text-left focus-visible:outline-2 focus-visible:outline-brand"
        >
          <span className="flex flex-wrap items-center gap-2">
            <strong className="text-xs">{step.name}</strong>
            {(locked || step.type === 'CALL_TASK') && <LockKeyhole size={11} aria-label="Locked position" />}
            {difference && <span className="rounded bg-amber-100 px-1.5 py-0.5 text-[9px] font-semibold text-amber-900">{difference}</span>}
          </span>
          <span className="mt-1 block truncate text-[11px] text-ink-secondary">{stepSummary(step)}</span>
        </button>
        {movable && (
          <button
            type="button"
            ref={sort.setActivatorNodeRef}
            {...sort.attributes}
            {...sort.listeners}
            aria-label={`Drag ${step.name}`}
            className="touch-none rounded p-1.5 text-ink-muted hover:bg-slate-100 focus-visible:outline-2"
          >
            <GripVertical size={16} />
          </button>
        )}
      </div>
      {movable && (
        <div className="flex justify-end gap-1 border-t border-line-subtle px-3 py-1">
          <button
            type="button"
            aria-label={`Move ${step.name} earlier`}
            disabled={peerIndex === 0}
            onClick={() => onMove(-1)}
            className="rounded p-1 hover:bg-slate-100 disabled:opacity-30 focus-visible:outline-2 focus-visible:outline-brand"
          >
            <ArrowUp size={12} />
          </button>
          <button
            type="button"
            aria-label={`Move ${step.name} later`}
            disabled={peerIndex === peers.length - 1}
            onClick={() => onMove(1)}
            className="rounded p-1 hover:bg-slate-100 disabled:opacity-30 focus-visible:outline-2 focus-visible:outline-brand"
          >
            <ArrowDown size={12} />
          </button>
        </div>
      )}
    </div>
  );
}
export function WorkflowCanvas({
  definition,
  original,
  selectedId,
  readOnly = false,
  onSelect,
  onChange,
  onError,
  palette,
}: {
  definition: VisualWorkflowDefinition;
  original?: VisualWorkflowDefinition;
  selectedId: string;
  readOnly?: boolean;
  onSelect: (id: string) => void;
  onChange: (d: VisualWorkflowDefinition) => void;
  onError: (message: string) => void;
  palette?: React.ReactNode;
}) {
  const [active, setActive] = useState<string | null>(null);
  const sensors = useSensors(
    useSensor(PointerSensor, { activationConstraint: { distance: 6 } }),
    useSensor(KeyboardSensor, { coordinateGetter: sortableKeyboardCoordinates }),
  );
  const insert = (type: 'EMAIL' | 'CALL_TASK', index: number) => {
    try {
      onChange(insertAction(definition, type, index));
      onError('');
    } catch (e) {
      onError((e as Error).message);
    }
  };
  const move = (id: string, direction: number) => {
    const step = definition.steps.find((s) => s.id === id)!;
    const peers = definition.steps.filter((s) => s.type === step.type),
      i = peers.findIndex((s) => s.id === id);
    const target = peers[i + direction];
    if (!target) {
      onError('This step is already at the first or last permitted position.');
      return;
    }
    try {
      onChange(reorderStep(definition, id, target.id));
      onError('');
    } catch (e) {
      onError((e as Error).message);
    }
  };
  const finish = (event: DragEndEvent) => {
    setActive(null);
    if (!event.over || readOnly) return;
    const from = String(event.active.id),
      to = String(event.over.id);
    if (from.startsWith('palette:')) {
      const i = to.startsWith('slot:') ? Number(to.slice(5)) : definition.steps.findIndex((s) => s.id === to);
      insert(from.slice(8) as 'EMAIL' | 'CALL_TASK', i);
    } else {
      const target = to.startsWith('slot:') ? (definition.steps[Number(to.slice(5))]?.id ?? 'end') : to;
      try {
        onChange(reorderStep(definition, from, target));
        onError('');
      } catch (e) {
        onError((e as Error).message);
      }
    }
  };
  const removed = original?.steps.filter((s) => !definition.steps.some((p) => p.id === s.id)) ?? [];
  return (
    <DndContext
      sensors={sensors}
      collisionDetection={closestCenter}
      onDragStart={(e) => setActive(String(e.active.id))}
      onDragCancel={() => setActive(null)}
      onDragEnd={finish}
      accessibility={{
        screenReaderInstructions: {
          draggable:
            'Press Space to pick up a step, arrow keys to move, Space to drop, Escape to cancel. You can also use Add, Move earlier/later and Remove buttons.',
        },
      }}
    >
      {palette}
      <div
        className="min-w-0 rounded-xl border border-line bg-[#f7f8f6] p-4 sm:p-6"
        data-testid="workflow-canvas"
        data-active-drag={active ?? undefined}
      >
        <div className="mb-5 flex items-center justify-between">
          <p className="text-[10px] font-semibold uppercase tracking-[.14em] text-ink-secondary">
            {original ? 'Proposed sequence' : 'Workflow canvas'}
          </p>
          <span className="text-[10px] text-ink-muted">
            {definition.steps.filter((s) => ['EMAIL', 'CALL_TASK'].includes(s.type)).length} actions · Check-in
          </span>
        </div>
        <p className="mb-3 text-[11px] text-ink-secondary">Scroll the sequence to see every step. Select a card to edit its settings.</p>
        <section
          aria-label="Workflow sequence"
          // biome-ignore lint/a11y/noNoninteractiveTabindex: Keyboard users must be able to focus and scroll this bounded sequence.
          tabIndex={0}
          className="mx-auto max-h-[70dvh] max-w-lg touch-pan-y overflow-y-auto rounded-lg px-1 pb-2 [scrollbar-gutter:stable] focus-visible:outline-2 focus-visible:outline-brand"
        >
          <div className="rounded-lg border border-emerald-200 bg-emerald-50 p-3">
            <div className="flex items-center gap-2 text-xs font-semibold text-emerald-950">
              <Sparkles size={16} />
              Check-in trigger
              <LockKeyhole size={11} />
            </div>
            <p className="mt-1 text-[11px] text-emerald-900">No successful contact for {definition.noSuccessfulContactMonths} months</p>
          </div>
          <Slot index={0} definition={definition} active={active} disabled={readOnly} onInsert={insert} />
          <SortableContext items={definition.steps.map((s) => s.id)} strategy={verticalListSortingStrategy}>
            {definition.steps.map((step, i) => {
              const old = original?.steps.find((s) => s.id === step.id);
              const commonBefore = original?.steps.filter((s) => definition.steps.some((p) => p.id === s.id)) ?? [];
              const commonAfter = definition.steps.filter((s) => original?.steps.some((p) => p.id === s.id));
              const moved = old && commonBefore.indexOf(old) !== commonAfter.findIndex((s) => s.id === step.id);
              const difference = original
                ? !old
                  ? 'Added'
                  : JSON.stringify(old) !== JSON.stringify(step) ||
                      moved ||
                      (step.type === 'ELIGIBILITY' && original.noSuccessfulContactMonths !== definition.noSuccessfulContactMonths)
                    ? 'Changed'
                    : undefined
                : undefined;
              return (
                <div key={step.id}>
                  {(step.type === 'EMAIL' && i > 1) || step.type === 'CALL_TASK' ? (
                    <section
                      className="mb-3 rounded-lg border border-dashed border-slate-300 bg-white/70 p-2.5 text-[10px] text-ink-secondary"
                      aria-label="Built-in response check"
                    >
                      <span className="font-semibold text-ink">Response recorded?</span>
                      <div className="mt-1 flex justify-between gap-2">
                        <span className="text-emerald-800">
                          <Check size={10} className="mr-1 inline" />
                          Response recorded → End
                        </span>
                        <span>No response recorded → Continue ↓</span>
                      </div>
                    </section>
                  ) : null}
                  <CanvasCard
                    step={step}
                    selected={selectedId === step.id}
                    readOnly={readOnly}
                    difference={difference}
                    onSelect={() => onSelect(step.id)}
                    onMove={(direction) => move(step.id, direction)}
                    definition={definition}
                  />
                  {i < definition.steps.length - 1 && (
                    <Slot index={i + 1} definition={definition} active={active} disabled={readOnly} onInsert={insert} />
                  )}
                </div>
              );
            })}
          </SortableContext>
          {removed.length > 0 && (
            <div className="mt-4 rounded border border-rose-200 bg-rose-50 p-3 text-xs text-rose-900">
              Removed: {removed.map((s) => s.name).join(', ')}
            </div>
          )}
          <p className="mt-5 flex items-start gap-2 text-[10px] leading-relaxed text-ink-muted">
            <ArrowDownToLine size={13} className="shrink-0" />
            Opt-out, recorded response and lost eligibility stop future work. These rules are enforced by the backend.
          </p>
        </section>
      </div>
      <DragOverlay>
        {active && (
          <div className="rounded-lg border border-emerald-300 bg-white px-5 py-3 text-xs font-semibold shadow-xl">
            {active.startsWith('palette:')
              ? active.endsWith('EMAIL')
                ? 'Reminder email + wait'
                : 'Follow-up call + wait'
              : definition.steps.find((s) => s.id === active)?.name}
          </div>
        )}
      </DragOverlay>
    </DndContext>
  );
}
