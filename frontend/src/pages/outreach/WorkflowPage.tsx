import { useCallback, useEffect, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Link } from 'react-router-dom';
import { ArrowRight, Clock3, LockKeyhole, Settings2, ShieldCheck, Trash2 } from 'lucide-react';
import { ApiError, API_MODE, request } from '@/api/http';
import type { Campaign } from '@/api/outreachTypes';
import { useSession } from '@/auth/session';
import { outreach } from '@/api/outreach';
import {
  workflowApi,
  checkInDefinition,
  workflowExample,
  type Workflow,
  type VisualWorkflowDefinition,
  type Proposal,
  type Audience,
  type WorkflowRun,
  type WorkflowStep,
} from '@/api/outreachWorkflows';
import { Frame, Section, QueryView } from '@/components/outreach/shared';
import { PaletteBlock, WorkflowCanvas } from '@/components/outreach/WorkflowCanvas';
import { TextField, TextAreaField, SelectField } from '@/components/ui/Field';
import { Button } from '@/components/ui/Button';
import { Tabs } from '@/components/ui/Tabs';
import { outreachError } from '@/lib/outreachErrors';
import { formatDateTime } from '@/lib/format';
import { removeStep, shapeErrors, toVisual } from '@/lib/workflowBuilder';

type View = 'builder' | 'audience' | 'history';
const localDemo = import.meta.env.DEV && !!import.meta.env.VITE_WORKFLOW_LOCAL_DEMO;
const developmentTools = import.meta.env.DEV && API_MODE === 'mock';
const stepLabels = {
  ELIGIBILITY: 'Eligibility',
  EMAIL: 'Template email',
  WAIT: 'Business-day wait',
  CALL_TASK: 'Agent call task',
  END: 'End',
};
interface DraftRecovery {
  definition: VisualWorkflowDefinition;
  instruction: string;
  campaignId: string;
  saved: Workflow | null;
  draftId: string;
  proposal: Proposal | null;
}
function readRecovery(key: string): DraftRecovery | null {
  try {
    const value = JSON.parse(sessionStorage.getItem(key) ?? 'null') as DraftRecovery | null;
    if (value?.definition.schemaVersion !== 2 || !Array.isArray(value.definition.steps)) return null;
    shapeErrors(value.definition); // Reject malformed recovery data; invalid unfinished settings can still be restored.
    return value;
  } catch {
    return null;
  }
}
export function WorkflowPage({ admin = false }: { admin?: boolean }) {
  const { user } = useSession();
  const recoveryKey = `outreach-workflow-recovery:${user?.id}:${admin}`;
  const [recovery] = useState(() => readRecovery(recoveryKey));
  const [definition, setDefinition] = useState<VisualWorkflowDefinition>(recovery?.definition ?? checkInDefinition);
  const [instruction, setInstruction] = useState(recovery?.instruction ?? workflowExample);
  const [campaignId, setCampaignId] = useState(recovery?.campaignId ?? '');
  const [saved, setSaved] = useState<Workflow | null>(recovery?.saved ?? null);
  const [draftId, setDraftId] = useState<string>(() => recovery?.draftId ?? crypto.randomUUID());
  const [proposal, setProposal] = useState<Proposal | null>(recovery?.proposal ?? null);
  const [audience, setAudience] = useState<Audience[] | null>(null);
  const [runs, setRuns] = useState<WorkflowRun[]>([]);
  const [busy, setBusy] = useState(false);
  const [generating, setGenerating] = useState(false);
  const [error, setError] = useState('');
  const [notice, setNotice] = useState(
    recovery ? 'Recovered unsaved work from this browser tab. Review and save it before publishing.' : '',
  );
  const [selectedId, setSelectedId] = useState('email-1');
  const [view, setView] = useState<View>('builder');
  const catalog = useQuery({
    queryKey: ['outreach', 'workflow-campaigns', admin],
    queryFn: async (): Promise<{ campaignId: string; name: string; kind: string }[]> =>
      localDemo
        ? await request<Campaign[]>('/api/__workflow-demo/campaigns')
        : admin
          ? await outreach.adminCampaigns()
          : await outreach.campaigns(),
  });
  const workflows = useQuery({ queryKey: ['outreach', 'workflows', admin], queryFn: workflowApi.list });

  const dirty = !saved || JSON.stringify(saved.draft) !== JSON.stringify(definition);
  const hasUnsavedWork = (saved ? dirty : JSON.stringify(definition) !== JSON.stringify(checkInDefinition)) || !!proposal?.definition;
  useEffect(() => {
    try {
      if (hasUnsavedWork)
        sessionStorage.setItem(recoveryKey, JSON.stringify({ definition, instruction, campaignId, saved, draftId, proposal }));
      else sessionStorage.removeItem(recoveryKey);
    } catch {
      /* Browser storage may be unavailable; the unload warning still protects edits. */
    }
    const beforeUnload = (event: BeforeUnloadEvent) => {
      if (hasUnsavedWork) {
        event.preventDefault();
        event.returnValue = '';
      }
    };
    window.addEventListener('beforeunload', beforeUnload);
    return () => window.removeEventListener('beforeunload', beforeUnload);
  }, [hasUnsavedWork, recoveryKey, definition, instruction, campaignId, saved, draftId, proposal]);
  const allowReplacement = () => !hasUnsavedWork || window.confirm('Discard unsaved workflow edits and any AI proposal?');
  const problems = shapeErrors(definition);
  const proposed = proposal?.definition ? toVisual(proposal.definition) : null;
  const canvas = proposed ?? definition;
  const selected = canvas.steps.find((s) => s.id === selectedId) ?? canvas.steps[1];
  async function act(work: () => Promise<void>) {
    setBusy(true);
    setError('');
    setNotice('');
    try {
      await work();
    } catch (e) {
      setError(
        e instanceof ApiError
          ? e.fieldErrors.length
            ? e.fieldErrors.map((f) => `${f.field}: ${f.message}`).join('; ')
            : outreachError(e)
          : e instanceof Error
            ? e.message
            : outreachError(e),
      );
    } finally {
      setBusy(false);
    }
  }
  function edit(next: VisualWorkflowDefinition) {
    setDefinition(next);
    setError('');
    setAudience(null);
    setNotice('');
  }
  function changeStep(patch: Partial<WorkflowStep>) {
    edit({ ...definition, steps: definition.steps.map((s) => (s.id === selected.id ? { ...s, ...patch } : s)) });
  }
  function reset() {
    if (!allowReplacement()) return;
    setSaved(null);
    setDraftId(crypto.randomUUID());
    setCampaignId('');
    setDefinition(checkInDefinition);
    setAudience(null);
    setProposal(null);
    setRuns([]);
    setSelectedId('email-1');
    setError('');
    setView('builder');
  }
  const load = useCallback(
    (w: Workflow) => {
      setCampaignId(w.campaignId);
      setDefinition(toVisual(w.draft));
      setProposal(null);
      setAudience(null);
      setRuns([]);
      setError('');
      setView('builder');
      setSelectedId(toVisual(w.draft).steps[1].id);
      if (w.owner === '@shared' && !admin) {
        setSaved(null);
        setDraftId(crypto.randomUUID());
      } else {
        setSaved(w);
        setDraftId(w.id);
      }
    },
    [admin],
  );
  useEffect(() => {
    if (localDemo && !campaignId && catalog.data?.length && workflows.data) {
      const campaign = catalog.data[0].campaignId;
      const existing = workflows.data.find((w) => w.campaignId === campaign && w.owner !== '@shared');
      if (existing) load(existing);
      else setCampaignId(campaign);
    }
  }, [campaignId, catalog.data, workflows.data, load]);
  async function generate() {
    setGenerating(true);
    try {
      const result = await workflowApi.generate(instruction, definition);
      if (result.definition) {
        const next = toVisual(result.definition),
          errors = shapeErrors(next);
        if (errors.length) throw new Error(`Invalid proposal: ${errors.join(' ')}`);
      }
      setProposal(result);
      setNotice(
        result.definition
          ? 'Proposal ready. Review the highlighted steps, then Apply or Discard. Nothing has been saved or published.'
          : 'The assistant needs clarification. Read its feedback, discard this response, then revise your strategy.',
      );
    } finally {
      setGenerating(false);
    }
  }
  const settingsDisabled = busy || !!proposed;
  const palette = (
    <aside className="space-y-4" aria-label="Assistant and block palette">
      <Section title="Draft with AI">
        <TextAreaField
          label="Outreach strategy"
          value={instruction}
          maxLength={2000}
          disabled={generating}
          onChange={(e) => setInstruction(e.target.value)}
        />
        <Button loading={generating} disabled={busy || !!proposal} onClick={() => void act(generate)}>
          {generating ? 'Generating proposal…' : 'Generate proposal'}
        </Button>
        {generating && (
          <div role="status" className="rounded-lg border border-emerald-200 bg-emerald-50 p-3 text-xs leading-relaxed text-emerald-950">
            Preparing your workflow proposal. This may take several seconds while the response is generated and validated. Keep this page
            open; the canvas will show the proposal when it is ready.
          </div>
        )}
        <p className="text-[11px] leading-relaxed text-ink-secondary">
          Describe a strategy without client personal data. Generation proposes changes; it cannot save, publish or send.
        </p>
        {localDemo && import.meta.env.VITE_WORKFLOW_GENERATION_LABEL === 'Real Bedrock generation' && (
          <p className="text-[11px] text-amber-900">
            Five live requests per process. One Generate click may use two calls, including a correction. Monitor “Workflow Bedrock request
            n/5” in the backend log. Discard or apply this proposal before generating again.
          </p>
        )}
        {proposal && (
          <div className="space-y-3 rounded-lg border border-amber-300 bg-amber-50 p-3" aria-live="polite">
            <p className="text-[10px] font-semibold text-amber-950">AI proposal</p>
            {developmentTools && <p className="text-[10px] text-amber-950">{proposal.provider}</p>}
            {proposal.notes.map((note, i) => (
              <p key={`${i}-${note}`} className="text-xs text-amber-950">
                {note}
              </p>
            ))}
            {proposed && (
              <p className="text-[11px] text-amber-900">
                The proposed canvas highlights added and changed steps. Your saved and manual drafts are unchanged.
              </p>
            )}
            <div className="flex gap-2">
              <Button
                disabled={!proposed || busy}
                onClick={() => {
                  if (proposed) {
                    edit(proposed);
                    setSelectedId(proposed.steps[1].id);
                  }
                  setProposal(null);
                }}
              >
                Apply
              </Button>
              <Button variant="secondary" disabled={busy} onClick={() => setProposal(null)}>
                Discard
              </Button>
            </div>
          </div>
        )}
      </Section>
      <Section title="Supported blocks">
        <div className="space-y-2">
          <PaletteBlock type="EMAIL" disabled={settingsDisabled || definition.steps.filter((s) => s.type === 'EMAIL').length >= 2} />
          <PaletteBlock type="CALL_TASK" disabled={settingsDisabled || definition.steps.some((s) => s.type === 'CALL_TASK')} />
          <div className="flex items-center gap-3 rounded-lg bg-slate-50 p-3 text-xs text-ink-secondary">
            <Clock3 size={17} />
            <span>Every added action includes a wait. Select its card to edit the duration.</span>
          </div>
        </div>
        <p className="text-[11px] leading-relaxed text-ink-secondary">
          Drag into a green slot or use the + buttons. Swapping emails moves their content; waits stay in their sequence positions. Swap
          wait cards separately to change timing. Eligibility and the final call position are protected.
        </p>
      </Section>
    </aside>
  );
  return (
    <Frame
      title={admin ? 'Shared Check-in templates' : 'Check-in workflows'}
      description="Turn an outreach strategy into a workflow you can inspect, edit and publish."
    >
      {localDemo && (
        <details className="rounded-lg border border-emerald-200 bg-emerald-50 p-4 text-sm text-emerald-950" open>
          <summary className="cursor-pointer font-semibold">Local workflow sandbox · try a Check-in</summary>
          <p className="mt-2 text-xs">
            {import.meta.env.VITE_WORKFLOW_GENERATION_LABEL ?? 'Local fake AI'} · local captured email only. Real local backend and
            database. Four synthetic clients. Other CRM pages use separate sample data; their client records and activity are not
            synchronised with this workflow database.
          </p>
          {import.meta.env.VITE_WORKFLOW_MODEL_DETAILS && <p className="mt-2 text-xs">{import.meta.env.VITE_WORKFLOW_MODEL_DETAILS}</p>}
          <ol className="mt-2 list-decimal space-y-1 pl-5 text-xs">
            <li>Generate with the example strategy → Apply → edit a card → preview the audience.</li>
            <li>Save draft → Publish saved version → Execution history → Run due work.</li>
            <li>Record Ada’s response. Advance the demo clock and run: only Ben continues through the remaining published steps.</li>
          </ol>
          <p className="mt-2 text-xs">
            Saved workflows reopen after refresh; unsaved edits can recover in this browser tab. Stop when the live request budget is
            exhausted; restarting does not authorise more model calls.
          </p>
        </details>
      )}
      {!localDemo && (
        <p role="note" className="rounded-lg border border-amber-200 bg-amber-50 p-3 text-sm text-amber-950">
          Email delivery is not enabled yet. You can review and publish workflows, but no real emails will be sent.
        </p>
      )}
      <div className="flex flex-wrap items-end gap-3 rounded-lg border border-line bg-white p-4">
        <div className="min-w-56 flex-1">
          <QueryView query={catalog}>
            {(rows) => (
              <SelectField
                label="Existing lifecycle campaign"
                value={campaignId}
                disabled={busy || saved !== null}
                onChange={(e) => {
                  setCampaignId(e.target.value);
                  setAudience(null);
                }}
                options={[
                  { value: '', label: 'Choose a campaign' },
                  ...rows.filter((c) => c.kind === 'LIFECYCLE').map((c) => ({ value: c.campaignId, label: c.name })),
                ]}
              />
            )}
          </QueryView>
        </div>
        <Button variant="secondary" disabled={busy} onClick={reset}>
          {localDemo && workflows.data?.length ? 'Reload saved draft' : 'New draft'}
        </Button>
        <Button
          disabled={busy || !campaignId || problems.length > 0 || !!proposed}
          onClick={() =>
            void act(async () => {
              const w = await workflowApi.save(draftId, campaignId, definition, saved?.revision ?? 0);
              setSaved(w);
              await workflows.refetch();
              setNotice('Draft saved. Publishing is a separate action.');
            })
          }
        >
          Save draft
        </Button>
        <Button
          disabled={busy || dirty || !saved || saved.stopped || !!proposal || problems.length > 0}
          onClick={() =>
            void act(async () => {
              if (saved) {
                setSaved(await workflowApi.publish(saved));
                setNotice(admin ? 'Shared template published.' : 'Workflow published. Existing client runs keep their original version.');
                await workflows.refetch();
              }
            })
          }
        >
          Publish saved version
        </Button>
        {saved && (
          <Button
            variant="secondary"
            disabled={busy || saved.stopped}
            onClick={() => void act(async () => setSaved(await workflowApi.control(saved, !saved.paused)))}
          >
            {saved.paused ? 'Resume' : 'Pause'}
          </Button>
        )}
        {saved && (
          <Button
            variant="danger"
            disabled={busy || saved.stopped}
            onClick={() =>
              void act(async () => {
                setSaved(await workflowApi.control(saved, true, true));
                setNotice('Emergency stopped. Future work will be cancelled; this workflow cannot resume.');
              })
            }
          >
            Emergency stop
          </Button>
        )}
      </div>
      <QueryView query={workflows}>
        {(rows) => (
          <div className="flex flex-wrap items-center gap-2">
            {rows.map((w) => (
              <Button
                key={w.id}
                variant="ghost"
                size="sm"
                disabled={busy}
                onClick={() => {
                  if (allowReplacement()) load(w);
                }}
              >
                {w.owner === '@shared' ? 'Shared template' : 'My workflow'} ·{' '}
                {w.stopped ? 'Stopped' : !w.publishedVersion ? 'Draft' : w.paused ? 'Paused' : 'Published'}
              </Button>
            ))}
            <span className="ml-auto text-xs text-ink-muted">
              {dirty ? 'Unsaved draft changes' : 'Saved draft'} · {canvas.steps.length} steps
            </span>
          </div>
        )}
      </QueryView>
      <Tabs
        label="Workflow views"
        value={view}
        onChange={(next) => {
          setView(next);
          if (next === 'history' && saved) void act(async () => setRuns(await workflowApi.runs(saved.id)));
        }}
        options={[
          { value: 'builder', label: 'Builder' },
          ...(!admin
            ? [
                { value: 'audience' as const, label: 'Audience preview' },
                { value: 'history' as const, label: 'Execution history' },
              ]
            : []),
        ]}
      />
      {error && (
        <p role="alert" className="rounded-lg border border-rose-300 bg-rose-50 p-3 text-sm text-rose-800">
          {error}
        </p>
      )}
      {notice && (
        <p role="status" className="rounded-lg border border-emerald-200 bg-emerald-50 p-3 text-sm text-emerald-900">
          {notice}
        </p>
      )}
      {view === 'builder' && (
        <div id="panel-builder" role="tabpanel" aria-labelledby="tab-builder">
          {problems.length > 0 && (
            <div role="alert" className="mb-4 rounded border border-rose-300 p-3 text-xs text-rose-700">
              {problems.join(' ')}
            </div>
          )}
          <div className="grid items-start gap-4 xl:grid-cols-[250px_minmax(300px,1fr)_280px]">
            <WorkflowCanvas
              definition={canvas}
              original={proposed ? definition : undefined}
              selectedId={selected.id}
              readOnly={settingsDisabled}
              onSelect={setSelectedId}
              onChange={edit}
              onError={setError}
              palette={palette}
            />
            <aside className="space-y-4 xl:sticky xl:top-20 xl:max-h-[calc(100dvh-6rem)] xl:overflow-y-auto" aria-label="Step settings">
              <Section title="Step settings">
                <div className="flex items-center gap-2 text-xs text-ink-secondary">
                  <Settings2 size={14} />
                  {stepLabels[selected.type]}
                  {['ELIGIBILITY', 'END'].includes(selected.type) && <LockKeyhole size={12} />}
                </div>
                {proposed && <p className="text-xs text-amber-800">Apply the proposal before editing settings.</p>}
                {!['ELIGIBILITY', 'END'].includes(selected.type) && (
                  <TextField
                    label="Step name"
                    maxLength={80}
                    disabled={settingsDisabled}
                    value={selected.name}
                    onChange={(e) => changeStep({ name: e.target.value })}
                  />
                )}
                {selected.type === 'ELIGIBILITY' && (
                  <>
                    <TextField
                      label="No successful contact for (calendar months)"
                      type="number"
                      min={3}
                      max={12}
                      disabled={settingsDisabled}
                      value={canvas.noSuccessfulContactMonths}
                      onChange={(e) => edit({ ...definition, noSuccessfulContactMonths: Number(e.target.value) })}
                    />
                    <p className="text-xs text-ink-secondary">
                      Relationship start is used when never contacted. Quiet/Dormant definitions, consent, ownership and limits remain
                      unchanged.
                    </p>
                  </>
                )}
                {selected.type === 'EMAIL' && selected.email && (
                  <>
                    <TextField
                      label="Subject"
                      maxLength={150}
                      disabled={settingsDisabled}
                      value={selected.email.subject}
                      onChange={(e) => changeStep({ email: { ...selected.email!, subject: e.target.value } })}
                    />
                    <TextAreaField
                      label="Plain-text email"
                      maxLength={4000}
                      disabled={settingsDisabled}
                      value={selected.email.body}
                      onChange={(e) => changeStep({ email: { ...selected.email!, body: e.target.value } })}
                      hint="Safe merge fields: {firstName}, {agentName}. No links or HTML."
                    />
                    <p className="text-xs text-ink-secondary">
                      An email alone does not count as successful contact. Follow-ups stop when a response is recorded.
                    </p>
                  </>
                )}
                {selected.type === 'WAIT' && (
                  <>
                    <TextField
                      label="Business days after the previous email"
                      type="number"
                      min={1}
                      max={30}
                      disabled={settingsDisabled}
                      value={selected.businessDays}
                      onChange={(e) => changeStep({ businessDays: Number(e.target.value) })}
                    />
                    <p className="text-xs text-ink-secondary">
                      Monday–Friday in Asia/Singapore. Sending date excluded; public holidays included. Total waits: at most 30 business
                      days. Runs expire 45 calendar days after enrolment.
                    </p>
                  </>
                )}
                {selected.type === 'CALL_TASK' && (
                  <p className="text-xs text-ink-secondary">
                    Creates work for the Agent only if no response is recorded. It does not log a completed call.
                  </p>
                )}
                {selected.type === 'END' && (
                  <p className="text-xs text-ink-secondary">
                    The automatic sequence ends here. Published versions and in-flight runs keep their original steps.
                  </p>
                )}
                {['EMAIL', 'CALL_TASK'].includes(selected.type) && (
                  <Button
                    variant="ghost"
                    disabled={
                      settingsDisabled || (selected.type === 'EMAIL' && definition.steps.filter((s) => s.type === 'EMAIL').length === 1)
                    }
                    onClick={() => {
                      try {
                        const next = removeStep(definition, selected.id);
                        edit(next);
                        setSelectedId(next.steps[1].id);
                        setError('');
                      } catch (e) {
                        setError((e as Error).message);
                      }
                    }}
                  >
                    <Trash2 size={13} />
                    Remove action and its wait
                  </Button>
                )}
              </Section>
              <div className="flex gap-2 rounded-lg border border-line p-3 text-[11px] leading-relaxed text-ink-secondary">
                <ShieldCheck size={17} className="shrink-0" />
                Publishing is explicit. A recorded response, opt-out or lost eligibility stops future actions. These controls cannot be
                removed.
              </div>
            </aside>
          </div>
        </div>
      )}
      {view === 'audience' && !admin && (
        <div id="panel-audience" role="tabpanel" aria-labelledby="tab-audience" className="space-y-4">
          <div className="flex items-center justify-between gap-4">
            <p className="text-sm text-ink-secondary">Only your own clients. Preview has no sending, task or save side effects.</p>
            <Button
              disabled={busy || !campaignId || !!proposal || problems.length > 0}
              onClick={() => void act(async () => setAudience(await workflowApi.preview(campaignId, definition)))}
            >
              Preview my audience
            </Button>
          </div>
          <Section title="Audience preview · no side effects">
            {audience ? (
              <ul className="space-y-3">
                {audience.map((a) => (
                  <li key={a.clientId} className="rounded-lg border border-line p-4">
                    <p className="text-sm font-semibold">
                      {a.name} · {a.included ? 'Included' : 'Excluded'}
                    </p>
                    <p className="mt-1 text-xs text-ink-secondary">{a.reasons.join('; ')}</p>
                    <details className="mt-3">
                      <summary className="cursor-pointer text-xs">Sample rendered email</summary>
                      {(a.emails ?? [{ stepId: 'first', name: 'First email', subject: a.subject, body: a.body }]).map((email) => (
                        <div key={email.stepId} className="mt-3 rounded bg-slate-50 p-3">
                          <p className="text-[10px] font-semibold uppercase text-ink-muted">{email.name}</p>
                          <p className="mt-1 text-sm font-semibold">{email.subject}</p>
                          <p className="whitespace-pre-wrap text-sm">{email.body}</p>
                        </div>
                      ))}
                    </details>
                  </li>
                ))}
              </ul>
            ) : (
              <p className="text-sm text-ink-secondary">Run a preview to see inclusion, exclusions and a sample of the first email.</p>
            )}
          </Section>
        </div>
      )}
      {view === 'history' && !admin && (
        <div id="panel-history" role="tabpanel" aria-labelledby="tab-history" className="space-y-4">
          <div className="flex items-center justify-between">
            <p className="text-sm text-ink-secondary">Each client keeps the version they started with. All times are Asia/Singapore.</p>
            <Button
              variant="secondary"
              disabled={busy || !saved}
              onClick={() =>
                void act(async () => {
                  if (saved) setRuns(await workflowApi.runs(saved.id));
                })
              }
            >
              Refresh history
            </Button>
          </div>
          <Section title="Execution history and follow-up work">
            <ul className="space-y-4">
              {runs.map((r) => (
                <li key={r.id} className="rounded-lg border border-line p-4" data-testid={`run-${r.clientId}`}>
                  <div className="flex flex-wrap items-center justify-between gap-3">
                    <Link to={`/app/outreach/clients/${r.clientId}`} className="text-sm font-semibold underline">
                      {r.clientName ?? 'Client outreach profile'}
                    </Link>
                    <span className="rounded bg-slate-100 px-2 py-1 text-[10px] font-semibold">{r.state.replaceAll('_', ' ')}</span>
                  </div>
                  <p className="mt-2 text-xs text-ink-secondary">
                    Email: {r.messageStatus === 'CAPTURED' && !developmentTools ? 'Not sent' : r.messageStatus} · Task: {r.taskStatus} ·
                    Next due: {r.state === 'WAITING' && r.dueAt ? `${formatDateTime(r.dueAt)} SGT` : 'No pending wait'}
                  </p>
                  {r.progress?.length ? (
                    <ol className="my-4 space-y-2 border-l border-line pl-4" aria-label={`Progress for ${r.clientName ?? 'client'}`}>
                      {r.progress.map((p) => (
                        <li key={p.stepId} className="text-xs">
                          <div className="flex flex-wrap items-center gap-2">
                            <span className="font-semibold">{p.name}</span>
                            <ArrowRight size={11} />
                            <span className="text-ink-secondary">
                              {p.status === 'CAPTURED' && !developmentTools ? 'Not sent' : p.status.replaceAll('_', ' ')}
                            </span>
                            <span className="ml-auto font-mono text-[10px] text-ink-muted">
                              {p.at ? `${formatDateTime(p.at)} SGT` : p.dueAt ? `Due ${formatDateTime(p.dueAt)} SGT` : ''}
                            </span>
                          </div>
                          {p.subject && (
                            <details className="mt-1 text-ink-secondary">
                              <summary className="cursor-pointer">
                                {developmentTools ? 'Captured email' : 'Email preview (not sent)'} · {p.subject}
                              </summary>
                              <p className="mt-2 whitespace-pre-wrap rounded bg-slate-50 p-3">{p.body}</p>
                            </details>
                          )}
                        </li>
                      ))}
                    </ol>
                  ) : (
                    <details className="my-3 text-xs">
                      <summary className="cursor-pointer">
                        {developmentTools ? 'Legacy captured email' : 'Email preview (not sent)'}
                      </summary>
                      <p>{r.subject}</p>
                      <p className="whitespace-pre-wrap">{r.body}</p>
                    </details>
                  )}
                  <Button
                    variant="secondary"
                    disabled={busy || !r.sentAt || !!r.responseAttemptId}
                    onClick={() =>
                      void act(async () => {
                        if (saved) {
                          await workflowApi.respond(saved.id, r.id);
                          setRuns(await workflowApi.runs(saved.id));
                        }
                      })
                    }
                  >
                    Record email response
                  </Button>
                  <details className="mt-3 text-[10px] text-ink-muted">
                    <summary className="cursor-pointer">Reference details</summary>
                    <p>Run {r.id}</p>
                    <p>Published version {r.versionId}</p>
                  </details>
                </li>
              ))}
            </ul>
            {runs.length === 0 && <p className="text-sm text-ink-secondary">No workflow activity yet.</p>}
          </Section>
          {developmentTools && (
            <details className="rounded-lg border border-amber-200 bg-amber-50 p-4">
              <summary className="cursor-pointer text-xs font-semibold text-amber-950">Development / testing · captured email only</summary>
              <p className="my-3 text-xs text-amber-900">
                This local runner never sends real email. The demo clock is available only when explicitly enabled in demo mode.
              </p>
              <div className="flex flex-wrap gap-2">
                <Button
                  variant="secondary"
                  disabled={busy || dirty || !saved?.publishedVersion || saved.paused || saved.stopped}
                  onClick={() =>
                    void act(async () => {
                      if (saved) setRuns(await workflowApi.tick(saved.id));
                    })
                  }
                >
                  Run due work (capture only)
                </Button>
                <Button
                  variant="secondary"
                  disabled={busy}
                  onClick={() =>
                    void act(async () => {
                      await workflowApi.advanceDemoClock(8);
                      setNotice('Demo clock advanced eight calendar days. Run due work to process the next step.');
                    })
                  }
                >
                  Advance demo clock 8 days
                </Button>
              </div>
            </details>
          )}
        </div>
      )}
    </Frame>
  );
}
