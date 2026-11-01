import { useMemo, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Bar, BarChart, ReferenceLine, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts';
import { Check, Eye, ThumbsDown, ThumbsUp, X } from 'lucide-react';
import {
  lakeAgent,
  setLakeStaffRole,
  type LakeGrounding,
  type LakeReviewDetail,
  type LakeReviewRow,
  type LakeReviews,
  type LakeTriage,
} from '@/api/lake';
import type { CrmUser } from '@/api/types';
import { userManagement } from '@/api/userManagement';
import { useCurrentUser } from '@/auth/session';
import { TopBar } from '@/components/layout/TopBarSlot';
import { Pill, type Tone } from '@/components/ui/Badge';
import { Button } from '@/components/ui/Button';
import { Card, PageHeader } from '@/components/ui/Card';
import { DataTable, type Column } from '@/components/ui/DataTable';
import { Dialog } from '@/components/ui/Dialog';
import { SelectField, TextAreaField } from '@/components/ui/Field';
import { MetricCard } from '@/components/ui/MetricCard';
import { EmptyState, ErrorPanel, Notice } from '@/components/ui/misc';
import { Segmented } from '@/components/ui/Tabs';
import { useToast } from '@/components/ui/Toast';
import { formatDateTime } from '@/lib/format';
import { LakeMarkdown } from './AskLakePage';

/** The judge's criteria (services/lake-exporter/lake_exporter/rubric.py), as Admins read them. */
const CRITERIA: Record<string, string> = {
  'answers-the-question': 'Answers the question',
  'numbers-first': 'Numbers first',
  caveats: 'States caveats',
  concise: 'Concise',
  'declines-clearly': 'Declines clearly',
  'says-why': 'Says why',
  'offers-alternative': 'Offers an alternative',
};
const criterion = (name: string) => CRITERIA[name] ?? name;

const REASONS: Record<string, string> = {
  unhelpful: 'marked unhelpful',
  rechecked: 'sent back to check a number',
  unchecked: 'a number left unchecked',
  'safety check': 'a safety check',
  sample: 'random sample',
};

const plural = (n: number, one: string, many = `${one}s`) => `${n} ${n === 1 ? one : many}`;

const GROUNDING: Record<LakeGrounding, { tone: Tone; label: string }> = {
  checked: { tone: 'emerald', label: 'Numbers checked' },
  rechecked: { tone: 'amber', label: 'Rechecked once' },
  unchecked: { tone: 'rose', label: 'Unchecked number' },
  'no query': { tone: 'slate', label: 'No query' },
};

type Show = 'all' | 'reviewed' | 'failed' | 'triage' | 'unhelpful';

type Keep = 'none' | 'answer' | 'limit';
const KEEP: Record<Keep, string> = {
  none: 'Nothing to test',
  answer: 'The agent answers it again with the same rows. Fix the SQL below if its numbers were wrong.',
  limit: 'The agent declines it and says why. Use this when it answered something the lake cannot or must not answer.',
};

const percent = (part: number, whole: number) => (whole ? `${Math.round((part / whole) * 100)}%` : '—');

/** Each answer Admins were given in the last 30 days, with its checks and, when sampled, the nightly judge's verdict. */
export function LakeReviewsPage() {
  const user = useCurrentUser();
  setLakeStaffRole(user.role, user.id);
  const root = user.role === 'ROOT_ADMIN';
  const [by, setBy] = useState('');
  const [show, setShow] = useState<Show>('all');
  const [open, setOpen] = useState<string | null>(null);
  const reviews = useQuery({ queryKey: ['lake', 'reviews', by], queryFn: () => lakeAgent.reviews(by || undefined) });
  // Root Admins see who asked: names come from the team directory, which uses the same CRM user ids.
  // One directory page (at most 100) covers a team this size; anyone beyond it shows by a short id.
  const team = useQuery({ queryKey: ['users', 'list', 'lake-reviews'], queryFn: () => userManagement.listUsers(0, 100), enabled: root });
  const names = useMemo(() => new Map((team.data?.items ?? []).map((u: CrmUser) => [u.id, `${u.firstName} ${u.lastName}`])), [team.data]);
  const name = (id?: string) => (!id ? '—' : id === user.id ? 'You' : (names.get(id) ?? `User ${id.slice(0, 8)}`));

  const data = reviews.data;
  const rows = (data?.answers ?? []).filter(
    (a) =>
      show === 'all' ||
      (show === 'reviewed' && a.review) ||
      (show === 'failed' && a.review && !a.review.passed) ||
      (show === 'triage' && a.review && !a.review.passed && !a.triage) ||
      (show === 'unhelpful' && a.helpful === false),
  );

  const columns: Column<LakeReviewRow>[] = [
    {
      key: 'question',
      header: 'Question',
      hideOnCard: true,
      cell: (a) => (
        <div className="min-w-0 max-w-[16rem] 2xl:max-w-md">
          <p className="truncate text-[13px] font-medium text-ink" title={a.question}>
            {a.question}
          </p>
          <p className="mt-0.5 text-xs text-ink-muted">
            {formatDateTime(a.askedAt)}
            {a.seconds !== null ? ` · ${a.seconds}s` : ''}
            {a.cached ? ' · from cache' : ''}
          </p>
        </div>
      ),
    },
    ...(root
      ? [
          {
            key: 'by',
            header: 'Asked by',
            cell: (a: LakeReviewRow) => <span className="text-[13px] text-ink-secondary">{name(a.by)}</span>,
          },
        ]
      : []),
    {
      key: 'checks',
      header: 'Checks',
      hideBelow: 'xl',
      cell: (a) => (
        <div className="flex flex-wrap gap-1">
          <Pill tone={GROUNDING[a.grounding].tone}>{GROUNDING[a.grounding].label}</Pill>
          {a.safetyCheck && <Pill tone="amber">Safety check</Pill>}
        </div>
      ),
    },
    { key: 'judge', header: 'Judge', cell: (a) => <Verdict row={a} /> },
    { key: 'rating', header: root ? 'Asker rated' : 'You rated', hideBelow: '2xl', cell: (a) => <Rating helpful={a.helpful} /> },
    {
      key: 'open',
      header: '',
      align: 'right',
      hideOnCard: true,
      cell: (a) => (
        <Button size="sm" variant="ghost" icon={<Eye className="size-3.5" />} onClick={() => setOpen(a.id)}>
          View
        </Button>
      ),
    },
  ];

  return (
    <>
      <TopBar crumbs={[{ label: 'Ask the Lake', to: '/app/lake' }, { label: 'Answer reviews' }]} />
      <PageHeader
        title="Answer reviews"
        description={root ? 'Every answer Admins were given in the last 30 days.' : 'The answers you were given in the last 30 days.'}
      />
      <div className="mb-5">
        <Notice>
          Each night an AI judge reviews about 1 in 5 answers, plus every answer marked unhelpful or that tripped a check. It grades the
          lake agent, not the person who asked. Root Admins can see every Admin's questions and these reviews.
        </Notice>
      </div>
      {reviews.isError ? (
        <ErrorPanel error={reviews.error} onRetry={() => void reviews.refetch()} />
      ) : (
        <div className="space-y-6">
          {data && <Summary data={data} root={root} />}
          <Card>
            <div className="flex flex-wrap items-end justify-between gap-3 px-4 pt-4 pb-3">
              <Segmented
                label="Show"
                value={show}
                onChange={setShow}
                options={[
                  { value: 'all', label: 'All' },
                  { value: 'reviewed', label: 'Reviewed' },
                  { value: 'failed', label: 'Failed a criterion' },
                  ...(root ? [{ value: 'triage' as const, label: 'To triage' }] : []),
                  { value: 'unhelpful', label: 'Marked unhelpful' },
                ]}
              />
              {root && (
                <SelectField
                  label="Admin"
                  className="w-56"
                  value={by}
                  onChange={(e) => setBy(e.target.value)}
                  options={[{ value: '', label: 'Everyone' }, ...(data?.askers ?? []).map((id) => ({ value: id, label: name(id) }))]}
                />
              )}
            </div>
            <DataTable
              caption="Answers given"
              columns={columns}
              rows={rows}
              rowKey={(a) => a.askId}
              cardTitle={(a) => a.question}
              cardAction={(a) => (
                <Button size="sm" variant="ghost" icon={<Eye className="size-3.5" />} onClick={() => setOpen(a.id)}>
                  View
                </Button>
              )}
              loading={reviews.isPending}
              empty={
                <EmptyState
                  title={show === 'all' ? 'No answers yet' : show === 'triage' ? 'Nothing to triage' : 'Nothing matches'}
                  message={
                    show === 'all'
                      ? 'Answers appear here once someone asks the lake.'
                      : show === 'triage'
                        ? 'Every answer that failed a criterion has been triaged.'
                        : 'Try showing all answers.'
                  }
                />
              }
            />
          </Card>
        </div>
      )}
      <ReviewDialog id={open} onClose={() => setOpen(null)} name={root ? name : undefined} root={root} />
    </>
  );
}

function Summary({ data, root }: { data: LakeReviews; root: boolean }) {
  const { totals, criteria, nights = [], judge } = data;
  const latest = nights[0];
  const chart = [...nights]
    .reverse()
    .filter((n) => n.sampled > 0)
    .map((n) => ({ night: formatDateTime(n.at).slice(5, 10), rate: Math.round((n.sampledPassed / n.sampled) * 100), sampled: n.sampled }));
  return (
    <>
      {latest?.warning && <Notice tone="amber">Last night's review: {latest.warning.replace(/^WARNING online review: /, '')}.</Notice>}
      <div className="grid grid-cols-2 gap-x-6 md:grid-cols-4">
        <MetricCard label={root ? 'Answers given' : 'Answers you were given'} value={String(totals.answers)} />
        <MetricCard label="Reviewed by the judge" value={String(totals.reviewed)} />
        <MetricCard label="Passed every criterion" value={percent(totals.passed, totals.reviewed)} />
        <MetricCard label="Marked unhelpful" value={String(totals.unhelpful)} />
      </div>
      <div className={`grid gap-4 ${root ? 'lg:grid-cols-2' : ''}`}>
        {root && (
          <Card className="p-4">
            <h2 className="eyebrow mb-1">Nightly reviews</h2>
            <p className="mb-3 text-xs text-ink-muted">Share of randomly sampled answers that passed every criterion. Warns below 70%.</p>
            {chart.length ? (
              <div className="h-44">
                <ResponsiveContainer width="100%" height="100%">
                  <BarChart data={chart} margin={{ top: 4, right: 4, bottom: 0, left: -24 }}>
                    <XAxis dataKey="night" tick={{ fontSize: 11 }} tickLine={false} axisLine={false} />
                    <YAxis domain={[0, 100]} tick={{ fontSize: 11 }} tickLine={false} axisLine={false} unit="%" />
                    <Tooltip
                      isAnimationActive={false}
                      formatter={(value, _name, item) => [`${value}% of ${item.payload.sampled}`, 'Passed']}
                    />
                    <ReferenceLine y={70} stroke="var(--color-amber-500)" strokeDasharray="3 3" />
                    {/* Recharts grows bars for 1.5s on load by default; the figures are simply there when the page opens. */}
                    <Bar dataKey="rate" fill="var(--color-accent)" radius={[3, 3, 0, 0]} maxBarSize={28} isAnimationActive={false} />
                  </BarChart>
                </ResponsiveContainer>
              </div>
            ) : (
              <p className="text-[13px] text-ink-muted">No nightly review has sampled an answer yet.</p>
            )}
            {judge && judge.compared > 0 && (
              <p className="mt-3 text-xs text-ink-muted">
                On the answers Root Admins triaged, the judge agreed with them on{' '}
                <span className="font-medium text-ink">
                  {judge.agreed} of {judge.compared}
                </span>{' '}
                verdicts ({percent(judge.agreed, judge.compared)}).
              </p>
            )}
          </Card>
        )}
        <Card className="p-4">
          <h2 className="eyebrow mb-3">By criterion</h2>
          {Object.keys(criteria).length ? (
            <ul className="space-y-2.5">
              {Object.entries(criteria).map(([key, c]) => (
                <li key={key} className="grid grid-cols-[minmax(0,11rem)_minmax(0,1fr)_3rem] items-center gap-3 text-[13px]">
                  <span className="truncate text-ink-secondary">{criterion(key)}</span>
                  <span className="h-2 rounded-full bg-slate-100">
                    <span
                      className={`block h-2 rounded-full ${c.met / c.of >= 0.8 ? 'bg-emerald-500' : 'bg-amber-500'}`}
                      style={{ width: `${(c.met / c.of) * 100}%` }}
                    />
                  </span>
                  <span className="text-right font-mono text-xs text-ink tnum">{percent(c.met, c.of)}</span>
                </li>
              ))}
            </ul>
          ) : (
            <p className="text-[13px] text-ink-muted">Nothing reviewed yet. Reviews run each night.</p>
          )}
        </Card>
      </div>
    </>
  );
}

function Verdict({ row }: { row: LakeReviewRow }) {
  if (!row.review) return <span className="text-[13px] text-ink-muted">Not reviewed</span>;
  return (
    <div className="flex flex-wrap gap-1">
      {row.review.passed ? (
        <Pill tone="emerald">Passed</Pill>
      ) : (
        <Pill tone="rose">Failed: {row.review.failed.map(criterion).join(', ').toLowerCase()}</Pill>
      )}
      {row.triage && <TriagePills triage={row.triage} />}
    </div>
  );
}

function TriagePills({ triage }: { triage: LakeTriage }) {
  return (
    <>
      {triage.test === 'answer' && <Pill tone="sky">Kept as test</Pill>}
      {triage.test === 'limit' && <Pill tone="sky">Kept as decline test</Pill>}
      {triage.overruled.length > 0 && <Pill tone="amber">Judge overruled</Pill>}
      {!triage.test && triage.overruled.length === 0 && <Pill tone="slate">Triaged</Pill>}
    </>
  );
}

function Rating({ helpful }: { helpful: boolean | null }) {
  if (helpful === null) return <span className="text-[13px] text-ink-muted">–</span>;
  return helpful ? (
    <ThumbsUp className="size-4 text-emerald-600" aria-label="Helpful" />
  ) : (
    <ThumbsDown className="size-4 text-rose-600" aria-label="Not helpful" />
  );
}

function ReviewDialog({
  id,
  onClose,
  name,
  root,
}: {
  id: string | null;
  onClose: () => void;
  name?: (id?: string) => string;
  root: boolean;
}) {
  const detail = useQuery({ queryKey: ['lake', 'review', id], queryFn: () => lakeAgent.review(id ?? ''), enabled: id !== null });
  const d = detail.data;
  return (
    <Dialog open={id !== null} onClose={onClose} title={d?.question ?? 'Answer'} scrollable>
      {detail.isError ? (
        <ErrorPanel error={detail.error} />
      ) : !d ? (
        <p className="text-[13px] text-ink-muted">Loading…</p>
      ) : (
        <div className="space-y-5">
          <p className="text-xs text-ink-muted">
            Answered {formatDateTime(d.answeredAt)} by {d.model ?? 'the agent'}
            {d.seconds !== null ? ` in ${d.seconds}s` : ''}
            {name && d.askedBy?.length ? ` · given to ${d.askedBy.map(name).join(', ')}` : ''}
          </p>
          {d.totals && (
            <p className="-mt-3 text-xs text-ink-muted">
              {plural(d.totals.calls, 'model call')} ({d.totals.model_s}s) · {plural(d.totals.queries, 'query', 'queries')} (
              {d.totals.query_s}s) · {(d.totals.in + d.totals.out).toLocaleString()} tokens
              {d.timedOut ? ' · answered at the time limit' : ''}
            </p>
          )}
          <div className="rounded-lg border border-line-subtle bg-slate-50/60 p-3">
            <LakeMarkdown text={d.answer} />
          </div>
          <section>
            <h3 className="eyebrow mb-2">Judge</h3>
            {d.review ? (
              <>
                <p className="mb-2 text-xs text-ink-muted">
                  Reviewed {formatDateTime(d.review.at)} by {d.review.model}, picked for {REASONS[d.review.reason] ?? d.review.reason}, as{' '}
                  {d.review.kind === 'answer' ? 'an answer' : 'a decline'}.
                </p>
                <ul className="divide-y divide-line-subtle rounded-md border border-line">
                  {d.review.criteria.map((c) => (
                    <li key={c.name} className="flex items-start gap-2.5 px-3 py-2 text-[13px]">
                      {c.met ? (
                        <Check className="mt-0.5 size-4 shrink-0 text-emerald-600" aria-label="Met" />
                      ) : (
                        <X className="mt-0.5 size-4 shrink-0 text-rose-600" aria-label="Not met" />
                      )}
                      <span>
                        <span className="font-medium text-ink">{criterion(c.name)}</span>
                        <span className="text-ink-secondary"> · {c.why}</span>
                      </span>
                    </li>
                  ))}
                </ul>
              </>
            ) : (
              <p className="text-[13px] text-ink-muted">Not reviewed. The judge reviews a sample each night.</p>
            )}
            {!root && d.triage && (
              <div className="mt-2 flex flex-wrap gap-1">
                <TriagePills triage={d.triage} />
              </div>
            )}
          </section>
          {root && d.review && <TriageForm key={d.id} detail={d} name={name} />}
          <section>
            <h3 className="eyebrow mb-2">Checks</h3>
            <div className="flex flex-wrap gap-1.5">
              <Pill tone={GROUNDING[d.grounding].tone}>{GROUNDING[d.grounding].label}</Pill>
              {d.flags.map((flag) => (
                <Pill key={flag} tone="amber">
                  {flag}
                </Pill>
              ))}
            </div>
            {d.unchecked.length > 0 && (
              <p className="mt-2 text-xs text-ink-secondary">Not returned by any query: {d.unchecked.join(', ')}.</p>
            )}
          </section>
          {d.queries.length > 0 && (
            <section>
              <h3 className="eyebrow mb-2">How it got this</h3>
              <div className="space-y-2">
                {d.queries.map((q, index) => (
                  <div key={`${index}-${q.sql}`}>
                    <p className="mb-1 text-[11px] font-semibold text-ink-muted">
                      Query {index + 1} · {q.ok ? 'ran' : 'not run'}
                    </p>
                    <pre className="overflow-x-auto rounded-md bg-slate-50 p-2.5 font-mono text-[11px] leading-relaxed text-ink">
                      {q.sql}
                    </pre>
                  </div>
                ))}
              </div>
            </section>
          )}
          {d.feedback.length > 0 && (
            <section>
              <h3 className="eyebrow mb-2">Feedback</h3>
              <ul className="space-y-1.5 text-[13px]">
                {d.feedback.map((f) => (
                  <li key={`${f.at}-${f.by ?? ''}`} className="flex items-start gap-2">
                    <Rating helpful={f.helpful} />
                    <span className="text-ink-secondary">
                      {name && f.by ? `${name(f.by)}: ` : ''}
                      {f.note || (f.helpful ? 'Helpful' : 'Not helpful')}
                    </span>
                  </li>
                ))}
              </ul>
            </section>
          )}
        </div>
      )}
    </Dialog>
  );
}

/**
 * A Root Admin's call on a reviewed answer, which feeds the offline evals: a kept case runs in every
 * agent-eval, and the verdicts marked wrong measure the judge against people.
 */
function TriageForm({ detail, name }: { detail: LakeReviewDetail; name?: (id?: string) => string }) {
  const queryClient = useQueryClient();
  const toast = useToast();
  const earlier = detail.triage;
  const agentSql = detail.queries.filter((q) => q.ok).at(-1)?.sql ?? '';
  const [overruled, setOverruled] = useState<string[]>(earlier?.overruled ?? []);
  const [keep, setKeep] = useState<Keep>(earlier?.test ?? 'none');
  const [sql, setSql] = useState(earlier?.sql || agentSql);
  const save = useMutation({
    mutationFn: () =>
      lakeAgent.triage(detail.id, {
        test: keep === 'none' ? null : keep,
        overruled,
        ...(keep === 'answer' ? { sql } : {}),
      }),
    onSuccess: (record) => {
      void queryClient.invalidateQueries({ queryKey: ['lake', 'reviews'] });
      void queryClient.invalidateQueries({ queryKey: ['lake', 'review', detail.id] });
      toast(record.test ? 'Triaged. The case runs in the next agent eval.' : 'Triaged.');
    },
  });
  const criteria = detail.review?.criteria ?? [];
  return (
    <section className="rounded-lg border border-line p-3">
      <h3 className="eyebrow mb-1">Triage</h3>
      <p className="mb-3 text-xs text-ink-muted">
        Feeds the offline evals: a kept case is asked again in every agent eval, and the verdicts you mark wrong measure the judge.
      </p>
      <fieldset className="mb-4">
        <legend className="mb-1.5 text-xs font-medium text-ink-secondary">Where was the judge wrong?</legend>
        <ul className="space-y-1">
          {criteria.map((c) => (
            <li key={c.name}>
              <label className="flex items-center gap-2 text-[13px]">
                <input
                  type="checkbox"
                  className="accent-slate-900"
                  checked={overruled.includes(c.name)}
                  onChange={(e) => setOverruled((names) => (e.target.checked ? [...names, c.name] : names.filter((n) => n !== c.name)))}
                />
                <span className="text-ink">{criterion(c.name)}</span>
                <span className="text-ink-muted">· judge said {c.met ? 'met' : 'not met'}</span>
              </label>
            </li>
          ))}
        </ul>
      </fieldset>
      <p className="mb-1.5 text-xs font-medium text-ink-secondary">Keep as an eval case</p>
      <Segmented
        label="Keep as an eval case"
        value={keep}
        onChange={setKeep}
        options={[
          { value: 'none', label: 'No' },
          { value: 'answer', label: 'Answer case' },
          { value: 'limit', label: 'Should have declined' },
        ]}
      />
      {keep !== 'none' && <p className="mt-2 text-xs text-ink-muted">{KEEP[keep]}</p>}
      {keep === 'answer' && (
        <TextAreaField
          label="Expected SQL"
          className="mt-3"
          mono
          value={sql}
          onChange={(e) => setSql(e.target.value)}
          hint={
            agentSql
              ? "Starts as the agent's own query. It must run on the lake."
              : 'This answer ran no query that worked: write the SQL that answers it.'
          }
        />
      )}
      {save.isError && <ErrorPanel error={save.error} className="mt-3" />}
      <div className="mt-3 flex flex-wrap items-center justify-between gap-2">
        <span className="text-xs text-ink-muted">
          {earlier ? `Triaged ${formatDateTime(earlier.at)}${name ? ` by ${name(earlier.by)}` : ''}` : 'Not triaged yet'}
        </span>
        <Button size="sm" variant="primary" onClick={() => save.mutate()} disabled={save.isPending || (keep === 'answer' && !sql.trim())}>
          {save.isPending ? 'Saving…' : earlier ? 'Update triage' : 'Save triage'}
        </Button>
      </div>
    </section>
  );
}
