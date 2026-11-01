import { useEffect, useRef, useState } from 'react';
import { ArrowDown, ArrowUp, Plus, Sparkles, Trash2 } from 'lucide-react';
import { CasePageFrame } from '../components/layout/AppShell';
import { Card, PageHeader } from '../components/ui/Card';
import { Button, ButtonLink } from '../components/ui/Button';
import { ErrorPanel, Notice } from '../components/ui/misc';
import { SelectField, TextAreaField, TextField } from '../components/ui/Field';
import { useReorderMotion } from '../components/ui/useReorderMotion';
import { describeRule, moveRule, tidyRule } from '../components/cases/priorityRules';
import { ApiError } from '../api/http';
import { useToast } from '../components/ui/Toast';
import {
  CATEGORY_LABEL,
  OPEN_STATUSES,
  REQUEST_CATEGORIES,
  STATUS_LABEL,
  type PriorityConditions,
  type PriorityRule,
} from '../api/clientRequests';
import { useCasesApi } from '../api/useCasesApi';

function problem(error: unknown) {
  if (error instanceof ApiError) return error.fieldErrors[0]?.message ?? error.detail ?? error.title;
  return error instanceof Error ? error.message : 'Something went wrong';
}

const number = (value: string) => (value.trim() === '' ? null : Number(value));
const yesNo = (value: string) => (value === '' ? null : value === 'yes');
const yesNoValue = (value: boolean | null | undefined) => (value == null ? '' : value ? 'yes' : 'no');

function toggle<T>(list: T[] | null | undefined, value: T): T[] {
  const current = list ?? [];
  return current.includes(value) ? current.filter((v) => v !== value) : [...current, value];
}

function Checks<T extends string>({
  legend,
  values,
  labels,
  chosen,
  onChange,
}: {
  legend: string;
  values: readonly T[];
  labels: Record<T, string>;
  chosen: T[] | null | undefined;
  onChange: (next: T[]) => void;
}) {
  return (
    <fieldset>
      <legend className="mb-1.5 text-xs font-medium text-ink-secondary">{legend}</legend>
      <div className="flex flex-wrap gap-x-4 gap-y-1.5">
        {values.map((value) => (
          <label key={value} className="inline-flex items-center gap-1.5 text-sm text-ink">
            <input type="checkbox" checked={chosen?.includes(value) ?? false} onChange={() => onChange(toggle(chosen, value))} />
            {labels[value]}
          </label>
        ))}
      </div>
    </fieldset>
  );
}

/** Every condition a rule can use. A blank field or "Either" is not checked. */
function ConditionsForm({ rule, onChange }: { rule: PriorityRule; onChange: (rule: PriorityRule) => void }) {
  const w = rule.when;
  const set = (patch: Partial<PriorityConditions>) => onChange({ ...rule, when: { ...w, ...patch } });
  return (
    <div className="mt-4 grid animate-[fade-in_180ms_var(--ease-out)] gap-4 border-t border-slate-100 pt-4 md:grid-cols-2">
      <TextField
        label="Rule name"
        value={rule.name}
        maxLength={80}
        onChange={(e) => onChange({ ...rule, name: e.target.value })}
        className="md:col-span-2"
      />
      <Checks
        legend="Category (none ticked: any)"
        values={REQUEST_CATEGORIES}
        labels={CATEGORY_LABEL}
        chosen={w.categories}
        onChange={(categories) => set({ categories })}
      />
      <Checks
        legend="Status (none ticked: any open status)"
        values={OPEN_STATUSES}
        labels={STATUS_LABEL}
        chosen={w.statuses}
        onChange={(statuses) => set({ statuses })}
      />
      <TextField
        label="The email mentions any of"
        hint="Words or phrases, separated by commas"
        value={(w.words ?? []).join(',')}
        onChange={(e) => set({ words: e.target.value === '' ? null : e.target.value.split(',') })}
        className="md:col-span-2"
      />
      <TextField
        label="Client waiting for a reply at least (hours)"
        type="number"
        min={1}
        value={w.clientWaitingHours ?? ''}
        onChange={(e) => set({ clientWaitingHours: number(e.target.value) })}
      />
      <TextField
        label="Amount in the email at least (S$)"
        type="number"
        min={1}
        value={w.amountAtLeast ?? ''}
        onChange={(e) => set({ amountAtLeast: number(e.target.value) })}
      />
      <TextField
        label="Open at least (days)"
        type="number"
        min={1}
        value={w.openForDays ?? ''}
        onChange={(e) => set({ openForDays: number(e.target.value) })}
      />
      <TextField
        label="No change for at least (days)"
        type="number"
        min={1}
        value={w.noChangeForDays ?? ''}
        onChange={(e) => set({ noChangeForDays: number(e.target.value) })}
      />
      <TextField
        label="Due within (hours)"
        hint="Overdue cases match too; 0 means overdue only"
        type="number"
        min={0}
        value={w.dueWithinHours ?? ''}
        onChange={(e) => set({ dueWithinHours: number(e.target.value) })}
      />
      <SelectField
        label="Category confirmed?"
        value={yesNoValue(w.categoryUnconfirmed)}
        onChange={(e) => set({ categoryUnconfirmed: yesNo(e.target.value) })}
        options={[
          { value: '', label: 'Either' },
          { value: 'yes', label: 'Not confirmed yet' },
          { value: 'no', label: 'Confirmed' },
        ]}
      />
      <SelectField
        label="Flagged by you?"
        value={yesNoValue(w.flagged)}
        onChange={(e) => set({ flagged: yesNo(e.target.value) })}
        options={[
          { value: '', label: 'Either' },
          { value: 'yes', label: 'Flagged' },
          { value: 'no', label: 'Not flagged' },
        ]}
      />
    </div>
  );
}

/** One rule on one line: its number, name and conditions in plain words. Edit opens the conditions. */
function RuleCard({
  rule,
  index,
  count,
  open,
  onToggle,
  onChange,
  onMove,
  onRemove,
}: {
  rule: PriorityRule;
  index: number;
  count: number;
  open: boolean;
  onToggle: () => void;
  onChange: (rule: PriorityRule) => void;
  onMove: (by: -1 | 1) => void;
  onRemove: () => void;
}) {
  return (
    <Card className="p-4">
      {/* Where the rule's words would be squeezed beside the buttons, as on a phone, the buttons drop to their own line. */}
      <div className="flex flex-wrap items-start gap-x-3 gap-y-2">
        <span className="flex size-8 shrink-0 items-center justify-center rounded-full bg-ink text-sm font-semibold text-white">
          {index + 1}
        </span>
        <div className="min-w-0 flex-1 basis-56">
          <div className="text-sm font-semibold text-ink">{rule.name.trim() || 'Unnamed rule'}</div>
          <p className="mt-0.5 text-sm text-slate-600">
            <span className="text-slate-500">Matches when </span>
            {describeRule(rule)}
          </p>
        </div>
        <div className="ml-auto flex shrink-0 items-center gap-1">
          <Button size="sm" variant="secondary" aria-expanded={open} onClick={onToggle}>
            {open ? 'Done' : 'Edit'}
          </Button>
          <Button size="icon" variant="ghost" aria-label={`Move rule ${index + 1} up`} disabled={index === 0} onClick={() => onMove(-1)}>
            <ArrowUp size={15} />
          </Button>
          <Button
            size="icon"
            variant="ghost"
            aria-label={`Move rule ${index + 1} down`}
            disabled={index === count - 1}
            onClick={() => onMove(1)}
          >
            <ArrowDown size={15} />
          </Button>
          <Button size="icon" variant="ghost" aria-label={`Delete rule ${index + 1}`} onClick={onRemove}>
            <Trash2 size={15} />
          </Button>
        </div>
      </div>
      {open && <ConditionsForm rule={rule} onChange={onChange} />}
    </Card>
  );
}

type Row = { id: number; rule: PriorityRule };

/**
 * The agent's own priority rules. Cases are checked against them from the top and take the number of the first
 * rule they match. The AI can write a draft from the agent's words; nothing applies until the agent saves.
 */
export function PriorityRulesPage() {
  const api = useCasesApi();
  const toast = useToast();
  // Each rule keeps its own id while it is renamed or moved, so the one being edited stays open.
  const nextId = useRef(0);
  const [rows, setRows] = useState<Row[] | null>(null);
  const [openId, setOpenId] = useState<number | null>(null);
  const [custom, setCustom] = useState(false);
  const [dirty, setDirty] = useState(false);
  const [loadError, setLoadError] = useState<unknown>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [instruction, setInstruction] = useState('');
  const [draftNotes, setDraftNotes] = useState<string | null>(null);
  // The rule just added rises in; a list from the service has fresh ids, so it never matches.
  const [addedId, setAddedId] = useState<number | null>(null);
  const list = useRef<HTMLOListElement>(null);
  useReorderMotion(
    list,
    (rows ?? []).map((row) => String(row.id)),
  );

  const asRows = (rules: PriorityRule[]) => rules.map((rule) => ({ id: nextId.current++, rule }));
  const rules = () => (rows ?? []).map((row) => row.rule);

  // biome-ignore lint/correctness/useExhaustiveDependencies: asRows only reads a ref
  useEffect(() => {
    api
      .priorityRules()
      .then((r) => {
        setRows(asRows(r.rules));
        setCustom(r.custom);
      })
      .catch(setLoadError);
  }, [api]);

  const change = (next: Row[]) => {
    setRows(next);
    setDirty(true);
    setError(null);
  };

  /** Rules from the service: a fresh list, all closed. */
  const replace = (next: PriorityRule[]) => {
    setRows(asRows(next));
    setOpenId(null);
  };

  async function run(action: () => Promise<void>) {
    setBusy(true);
    setError(null);
    try {
      await action();
    } catch (e) {
      setError(problem(e));
    } finally {
      setBusy(false);
    }
  }

  const draft = () =>
    run(async () => {
      const result = await api.draftPriorityRules(instruction, rules().map(tidyRule));
      replace(result.rules);
      setDirty(true);
      setDraftNotes(result.notes);
    });

  const save = () =>
    run(async () => {
      const saved = await api.savePriorityRules(rules().map(tidyRule));
      replace(saved.rules);
      setCustom(true);
      setDirty(false);
      setDraftNotes(null);
      toast('Priority rules saved');
    });

  const reset = () =>
    run(async () => {
      const defaults = await api.resetPriorityRules();
      replace(defaults.rules);
      setCustom(false);
      setDirty(false);
      setDraftNotes(null);
      toast('Back to the default rules');
    });

  return (
    <CasePageFrame page="Priority rules">
      <PageHeader
        title="Priority rules"
        description={
          <p className="max-w-3xl">
            Your open cases are checked against these rules from the top. A case gets the number of the first rule it matches, and cases
            that match none come after. The same case always gets the same priority, and the Inbox shows which rule it matched and why.
            These rules are yours alone.
          </p>
        }
      />

      <Card className="p-5">
        <div className="flex items-start gap-3">
          <Sparkles size={16} className="mt-0.5 shrink-0 text-slate-500" aria-hidden />
          <div className="min-w-0 flex-1 space-y-3">
            <TextAreaField
              label="Or describe it, and AI writes the rules"
              placeholder="e.g. Stolen cards and fraud first, then any client waiting over a day, then disputes over $500"
              value={instruction}
              maxLength={1000}
              onChange={(e) => setInstruction(e.target.value)}
            />
            <Button variant="secondary" loading={busy} disabled={busy || !instruction.trim() || !rows} onClick={draft}>
              Draft rules
            </Button>
          </div>
        </div>
      </Card>

      {draftNotes !== null && (
        <div className="mt-4">
          <Notice tone="amber">
            <strong>AI draft, not saved.</strong> Check each rule below, then save. Nothing changes until you do.
            {draftNotes && <span className="mt-1 block">The AI noted: {draftNotes}</span>}
          </Notice>
        </div>
      )}
      {error && (
        <div className="mt-4">
          <Notice tone="rose">{error}</Notice>
        </div>
      )}

      {loadError ? (
        <ErrorPanel className="mt-6" error={loadError} />
      ) : !rows ? (
        <p className="mt-6 text-sm text-slate-500">Loading your rules…</p>
      ) : (
        <>
          <p className="mt-6 text-xs text-slate-500">
            {custom ? 'Your own rules' : 'The default rules: change any of them to make them yours'}
            {dirty && ' · unsaved changes'}
          </p>
          <ol ref={list} className="mt-2 space-y-2">
            {rows.map((row, index) => (
              <li
                key={row.id}
                data-key={row.id}
                className={`relative ${row.id === addedId ? 'animate-[rise-in_220ms_var(--ease-out)]' : ''}`}
                // Moving a node restarts its CSS animation, so the entrance is dropped once it has played.
                onAnimationEnd={(e) => {
                  if (row.id === addedId && e.target === e.currentTarget) setAddedId(null);
                }}
              >
                <RuleCard
                  rule={row.rule}
                  index={index}
                  count={rows.length}
                  open={openId === row.id}
                  onToggle={() => setOpenId(openId === row.id ? null : row.id)}
                  onChange={(next) => change(rows.map((r) => (r.id === row.id ? { ...r, rule: next } : r)))}
                  onMove={(by) => change(moveRule(rows, index, by))}
                  onRemove={() => change(rows.filter((r) => r.id !== row.id))}
                />
              </li>
            ))}
          </ol>
          {rows.length === 0 && <p className="mt-2 text-sm text-slate-500">No rules: every case will be unranked.</p>}
          <div className="mt-4 flex flex-wrap items-center gap-2">
            <Button
              variant="secondary"
              icon={<Plus size={15} />}
              disabled={rows.length >= 20}
              onClick={() => {
                const added = { id: nextId.current++, rule: { name: 'New rule', when: {} } };
                change([...rows, added]);
                setOpenId(added.id);
                setAddedId(added.id);
              }}
            >
              Add rule
            </Button>
            <div className="ml-auto flex gap-2">
              <ButtonLink to="/app/cases/inbox" variant="ghost">
                Back to Inbox
              </ButtonLink>
              <Button variant="secondary" disabled={busy || !custom} onClick={reset}>
                Use the defaults
              </Button>
              <Button variant="primary" disabled={busy || !dirty} onClick={save}>
                Save rules
              </Button>
            </div>
          </div>
        </>
      )}
    </CasePageFrame>
  );
}
