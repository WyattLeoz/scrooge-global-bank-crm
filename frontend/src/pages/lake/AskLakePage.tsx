import { createContext, useContext, useEffect, useId, useRef, useState, type FormEvent, type KeyboardEvent, type ReactNode } from 'react';
import { useMutation, useQuery } from '@tanstack/react-query';
import {
  ArrowUp,
  Bot,
  Check,
  ClipboardCheck,
  Clock3,
  Copy,
  DatabaseZap,
  FlaskConical,
  Loader2,
  RotateCcw,
  ThumbsDown,
  ThumbsUp,
  User,
} from 'lucide-react';
import { lakeAgent, setLakeStaffRole, type LakeAnswer, type LakeQuery, type LakeStep } from '@/api/lake';
import { useCurrentUser } from '@/auth/session';
import { TopBar } from '@/components/layout/TopBarSlot';
import { Pill } from '@/components/ui/Badge';
import { Button, ButtonLink } from '@/components/ui/Button';
import { Card } from '@/components/ui/Card';
import { ErrorPanel, Notice } from '@/components/ui/misc';
import { useToast } from '@/components/ui/Toast';
import { useDebounced } from '@/lib/useDebounced';
import { AnswerChart, chartData } from './AnswerChart';
import { CaseLinks } from './caseLinks';

/** Questions to start from before anyone has asked anything. */
const STARTERS = [
  'How many cases are open in each category right now?',
  'Which clients were charged the same amount twice within 10 minutes?',
  'What is the median number of days to close a dispute?',
  'Which agents have the most open cases?',
];

const CHIP =
  'inline-flex min-h-8 max-w-full items-center rounded-md border border-line bg-white px-3 py-1.5 text-left text-[12px] font-medium text-ink hover:bg-slate-50 focus-visible:outline-2 focus-visible:outline-slate-900 disabled:cursor-not-allowed disabled:opacity-50';

interface Turn {
  question: string;
  answer?: LakeAnswer;
  error?: unknown;
  /** What the agent has done so far, while the answer is being worked out. */
  steps?: LakeStep[];
}

/** "22 Oct, 4:01 pm" in Singapore time, for when the data was last exported. */
function asOf(iso: string) {
  const date = new Date(iso.replace(' ', 'T'));
  if (Number.isNaN(date.getTime())) return 'unknown';
  return new Intl.DateTimeFormat('en-SG', {
    day: 'numeric',
    month: 'short',
    hour: 'numeric',
    minute: '2-digit',
    timeZone: 'Asia/Singapore',
  }).format(date);
}

export function AskLakePage() {
  const user = useCurrentUser();
  setLakeStaffRole(user.role, user.id);
  const [turns, setTurns] = useState<Turn[]>([]);
  const [input, setInput] = useState('');
  const conversation = useRef<HTMLDivElement>(null);
  const popular = useQuery({ queryKey: ['lake', 'popular'], queryFn: () => lakeAgent.popular(), select: (r) => r.questions });

  const ask = useMutation({
    mutationFn: ({ question, history }: { question: string; history: string[] }) =>
      lakeAgent.ask(question, history, undefined, (steps) =>
        setTurns((all) => all.map((turn) => (turn.question === question && !turn.answer && !turn.error ? { ...turn, steps } : turn))),
      ),
    onSuccess: (answer, { question }) =>
      setTurns((all) => all.map((turn) => (turn.question === question && !turn.answer && !turn.error ? { ...turn, answer } : turn))),
    onError: (error, { question }) =>
      setTurns((all) => all.map((turn) => (turn.question === question && !turn.answer && !turn.error ? { ...turn, error } : turn))),
    onSettled: () => void popular.refetch(),
  });

  const send = (question: string) => {
    const text = question.trim();
    if (!text || ask.isPending) return;
    // The last three answers travel with the question by id, so "and by agent?" can be understood.
    const history = turns.flatMap((turn) => (turn.answer ? [turn.answer.id] : [])).slice(-3);
    setTurns((all) => [...all, { question: text }]);
    setInput('');
    ask.mutate({ question: text, history });
  };

  // biome-ignore lint/correctness/useExhaustiveDependencies: scroll whenever a turn is added or answered
  useEffect(() => {
    conversation.current?.scrollTo({ top: conversation.current.scrollHeight, behavior: 'smooth' });
  }, [turns]);

  const latest = [...turns].reverse().find((turn) => turn.answer)?.answer;
  const asked = popular.data ?? [];

  return (
    <>
      <TopBar
        crumbs={[{ label: 'Ask the Lake' }]}
        actions={
          <ButtonLink to="/app/lake/reviews" size="sm" icon={<ClipboardCheck className="size-3.5" />}>
            Answer reviews
          </ButtonLink>
        }
      />
      <h1 className="sr-only">Ask the Lake</h1>
      <div className="mb-3">
        <Notice>
          Answers come from de-identified CRM data, refreshed every 15 minutes
          {latest ? ` (last export ${asOf(latest.dataAsOf)})` : ''}. Each answer shows the SQL it ran: check it before acting on a number.
        </Notice>
      </div>
      <div className="grid items-start gap-4 xl:grid-cols-[minmax(0,1fr)_280px]">
        <Card className="flex min-w-0 flex-col overflow-hidden lg:h-[calc(100dvh-13.5rem)]">
          <div className="flex items-center justify-between gap-3 border-b border-line px-4 py-2.5">
            <p className="text-[13px] font-semibold text-ink">Conversation</p>
            <Button
              size="sm"
              icon={<RotateCcw className="size-3.5" />}
              disabled={!turns.length || ask.isPending}
              onClick={() => setTurns([])}
            >
              New conversation
            </Button>
          </div>
          <div
            ref={conversation}
            role="log"
            aria-label="Conversation"
            aria-live="polite"
            className="max-h-[60vh] min-h-64 space-y-5 overflow-y-auto p-4 sm:p-5 lg:max-h-none lg:min-h-0 lg:flex-1"
          >
            {turns.length === 0 ? (
              <Intro onPick={send} />
            ) : (
              turns.map((turn, index) => (
                <div key={`${index}-${turn.question}`} className="animate-[rise-in_220ms_var(--ease-out)] space-y-3">
                  <Bubble who="you">
                    <p className="whitespace-pre-wrap break-words text-[13px]">{turn.question}</p>
                  </Bubble>
                  {turn.answer ? (
                    <AnswerBubble answer={turn.answer} onAsk={send} busy={ask.isPending} last={index === turns.length - 1} />
                  ) : turn.error ? (
                    <ErrorPanel error={turn.error} onRetry={() => send(turn.question)} />
                  ) : (
                    <Bubble who="lake">
                      <Progress steps={turn.steps ?? []} />
                    </Bubble>
                  )}
                </div>
              ))
            )}
          </div>
          <Composer value={input} onChange={setInput} onSend={send} busy={ask.isPending} />
        </Card>
        <aside className="min-w-0 space-y-4">
          <Card className="p-4">
            <h2 className="eyebrow mb-3">Asked most often</h2>
            {asked.length === 0 ? (
              <p className="text-[13px] text-ink-muted">Questions appear here as Admins ask them.</p>
            ) : (
              <ol className="space-y-1.5">
                {asked.map((item) => (
                  <li key={item.question}>
                    <button
                      type="button"
                      onClick={() => send(item.question)}
                      disabled={ask.isPending}
                      className="flex w-full items-start justify-between gap-2 rounded-md px-2 py-1.5 text-left text-[13px] text-ink hover:bg-slate-50 disabled:opacity-50 transition-colors"
                    >
                      <span className="min-w-0">{item.question}</span>
                      <span className="shrink-0 text-xs text-ink-muted tnum">{item.count}×</span>
                    </button>
                  </li>
                ))}
              </ol>
            )}
          </Card>
          <Card className="p-4 text-[13px] text-ink-secondary">
            <h2 className="eyebrow mb-2">What it can do</h2>
            <p>Count, compare and trend cases, transactions, accounts and clients across every service.</p>
            <p className="mt-2">
              It cannot see names or contact details, change any data, or list individual clients with their traits. Repeated questions are
              answered from a shared cache until new data arrives.
            </p>
          </Card>
        </aside>
      </div>
    </>
  );
}

function Intro({ onPick }: { onPick: (question: string) => void }) {
  return (
    <div className="mx-auto max-w-xl animate-[fade-in_200ms_var(--ease-out)] py-6 text-center">
      <span
        className="mx-auto mb-3 inline-flex size-10 items-center justify-center rounded-lg border border-brand bg-brand text-white"
        aria-hidden
      >
        <DatabaseZap className="size-5" />
      </span>
      <h2 className="text-base font-semibold text-ink">Ask a question about the CRM's data</h2>
      <p className="mt-1 text-[13px] text-ink-secondary">The agent writes SQL over the data lake, runs it, and explains the result.</p>
      <div className="mt-4 flex flex-wrap justify-center gap-2">
        {STARTERS.map((question) => (
          <button key={question} type="button" className={CHIP} onClick={() => onPick(question)}>
            {question}
          </button>
        ))}
      </div>
    </div>
  );
}

/** The steps the agent has taken so far, then a spinner for the one it is on. */
function Progress({ steps }: { steps: LakeStep[] }) {
  // Steps that come back in the same fetch rise in one after another rather than all at once. Steps already shown keep no delay.
  const shown = useRef(0);
  useEffect(() => {
    shown.current = steps.length;
  }, [steps.length]);
  return (
    <div className="space-y-1.5 text-[13px] text-ink-muted">
      {steps.map((step, index) => (
        <p
          key={`${index}-${step.text}`}
          className="flex animate-[rise-in_320ms_var(--ease-out)_both] items-start gap-2"
          style={{ animationDelay: `${Math.max(0, index - shown.current) * 150}ms` }}
        >
          {step.error ? (
            <RotateCcw className="mt-0.5 size-3.5 shrink-0 text-amber-600" aria-hidden />
          ) : (
            <Check className="mt-0.5 size-3.5 shrink-0 text-emerald-600" aria-hidden />
          )}
          <span>
            {step.text}
            {step.error ? ` (${step.error})` : step.rows !== undefined ? ` · ${step.rows} row${step.rows === 1 ? '' : 's'}` : ''}
          </span>
        </p>
      ))}
      <p className="flex items-center gap-2">
        <Loader2 className="size-3.5 shrink-0 animate-spin" aria-hidden />
        {/* Keyed by its wording, so a new wording fades in rather than swapping in place. */}
        <span key={steps.length ? 'working' : 'reading'} className="animate-[fade-in_320ms_var(--ease-out)_both]">
          {steps.length ? 'Working on the next step…' : 'Reading your question…'}
        </span>
      </p>
    </div>
  );
}

/** `className` goes on the message itself, so a new message can fade in without its avatar moving. */
function Bubble({ who, children, className = '' }: { who: 'you' | 'lake'; children: ReactNode; className?: string }) {
  const you = who === 'you';
  return (
    <div className="flex gap-2.5">
      <span
        className={`mt-0.5 inline-flex size-7 shrink-0 items-center justify-center rounded-lg border ${you ? 'border-line bg-slate-50 text-ink-muted' : 'border-brand bg-brand text-white'}`}
        aria-hidden
      >
        {you ? <User className="size-3.5" /> : <Bot className="size-3.5" />}
      </span>
      <div className={`min-w-0 flex-1 rounded-lg border border-line-subtle bg-slate-50/60 p-3 ${className}`}>
        <p className="mb-2 text-[11px] font-semibold text-ink-muted">{you ? 'You' : 'Lake agent'}</p>
        {children}
      </div>
    </div>
  );
}

function AnswerBubble({
  answer,
  onAsk,
  busy,
  last,
}: {
  answer: LakeAnswer;
  onAsk: (question: string) => void;
  busy: boolean;
  last: boolean;
}) {
  const toast = useToast();
  const [rated, setRated] = useState<'up' | 'down' | null>(null);
  const feedback = useMutation({
    mutationFn: (helpful: boolean) => lakeAgent.feedback(answer.id, helpful),
    onSuccess: (_, helpful) => {
      setRated(helpful ? 'up' : 'down');
      toast(helpful ? 'Thanks. Marked as helpful.' : 'Thanks. This answer will not be reused, and it is listed for review.');
    },
  });
  const saveTest = useMutation({
    mutationFn: () => lakeAgent.saveTest(answer.id),
    onSuccess: () => toast('Saved as a test. Future changes to the agent are checked against this answer.'),
  });
  const ran = answer.queries.filter((query) => !query.error);
  const chart = answer.queries.map(chartData).find((data) => data !== null) ?? null;
  // The answer arrives whole, so its words fade in one after another, and how it got there and what to do next follow the last one.
  const after = (beat: number) => ({ animationDelay: `${revealMs(answer.answer) + beat * 80}ms` });
  return (
    <Bubble who="lake" className="animate-[fade-in_320ms_var(--ease-out)]">
      <div className="mb-2 flex flex-wrap items-center gap-1.5">
        {answer.cached && (
          <Pill tone="sky" dot={false}>
            From cache
          </Pill>
        )}
        <span className="inline-flex items-center gap-1 text-[11px] text-ink-muted">
          <Clock3 className="size-3" aria-hidden />
          Data as of {asOf(answer.dataAsOf)}
        </span>
      </div>
      {answer.flags.length > 0 && (
        <div className="mb-2">
          <Notice tone="amber">Safety check: {answer.flags.join('; ')}.</Notice>
        </div>
      )}
      {(answer.unchecked?.length ?? 0) > 0 && (
        <div className="mb-2">
          <Notice tone="amber">
            Check before using: {answer.unchecked?.join(', ')} {answer.unchecked?.length === 1 ? 'was' : 'were'} not returned by any query
            below, so {answer.unchecked?.length === 1 ? 'it was' : 'they were'} worked out without being checked against the data.
          </Notice>
        </div>
      )}
      <LakeMarkdown text={answer.answer} reveal />
      {chart && (
        <div className="animate-[rise-in_240ms_var(--ease-out)_both]" style={after(0)}>
          <AnswerChart data={chart} delay={revealMs(answer.answer)} />
        </div>
      )}
      {answer.queries.length > 0 && (
        <div className="animate-[rise-in_240ms_var(--ease-out)_both]" style={after(0)}>
          <QueryDetails queries={answer.queries} />
        </div>
      )}
      <div
        className="mt-3 flex animate-[rise-in_240ms_var(--ease-out)_both] flex-wrap items-center gap-1.5 border-t border-line-subtle pt-2.5"
        style={after(1)}
      >
        <span className="mr-1 text-[11px] text-ink-muted">Was this right?</span>
        <button
          type="button"
          aria-label="Helpful"
          aria-pressed={rated === 'up'}
          disabled={feedback.isPending || rated !== null}
          onClick={() => feedback.mutate(true)}
          className={`inline-flex size-7 items-center justify-center rounded-md border ${rated === 'up' ? 'border-emerald-300 bg-emerald-50 text-emerald-700' : 'border-line bg-white text-ink-secondary hover:bg-slate-50'} transition-[background-color,border-color,color,scale] duration-150 ease-out enabled:active:scale-[0.97] disabled:cursor-not-allowed`}
        >
          <ThumbsUp className="size-3.5" aria-hidden />
        </button>
        <button
          type="button"
          aria-label="Not helpful"
          aria-pressed={rated === 'down'}
          disabled={feedback.isPending || rated !== null}
          onClick={() => feedback.mutate(false)}
          className={`inline-flex size-7 items-center justify-center rounded-md border ${rated === 'down' ? 'border-rose-300 bg-rose-50 text-rose-700' : 'border-line bg-white text-ink-secondary hover:bg-slate-50'} transition-[background-color,border-color,color,scale] duration-150 ease-out enabled:active:scale-[0.97] disabled:cursor-not-allowed`}
        >
          <ThumbsDown className="size-3.5" aria-hidden />
        </button>
        {ran.length > 0 && rated !== 'down' && (
          <Button
            size="sm"
            variant="ghost"
            icon={<FlaskConical className="size-3.5" />}
            loading={saveTest.isPending}
            onClick={() => saveTest.mutate()}
          >
            {saveTest.isSuccess ? 'Saved as a test' : 'Save as test'}
          </Button>
        )}
      </div>
      {(feedback.isError || saveTest.isError) && <ErrorPanel className="mt-2" error={feedback.error ?? saveTest.error} />}
      {last && answer.followUps.length > 0 && (
        <div className="mt-3 animate-[rise-in_240ms_var(--ease-out)_both]" style={after(2)}>
          <p className="mb-1.5 text-[11px] font-semibold text-ink-muted">Ask next</p>
          <div className="flex flex-wrap gap-1.5">
            {answer.followUps.map((question) => (
              <button key={question} type="button" className={CHIP} disabled={busy} onClick={() => onAsk(question)}>
                {question}
              </button>
            ))}
          </div>
        </div>
      )}
    </Bubble>
  );
}

function QueryDetails({ queries }: { queries: LakeQuery[] }) {
  const toast = useToast();
  return (
    <details className="mt-3 rounded-md border border-line bg-white">
      <summary className="cursor-pointer px-3 py-2 text-[12px] font-medium text-ink-secondary">
        How it got this: {queries.length} {queries.length === 1 ? 'query' : 'queries'}
      </summary>
      <div className="space-y-3 border-t border-line p-3">
        {queries.map((query, index) => (
          <div key={`${index}-${query.sql}`} className="space-y-1.5">
            <div className="flex items-center justify-between gap-2">
              <p className="text-[11px] font-semibold text-ink-muted">
                Query {index + 1}
                {query.error ? ' · not run' : ` · ${query.rows.length} row${query.rows.length === 1 ? '' : 's'}`}
              </p>
              <button
                type="button"
                aria-label={`Copy query ${index + 1}`}
                onClick={() => void navigator.clipboard?.writeText(query.sql).then(() => toast('Query copied.'))}
                className="inline-flex size-6 items-center justify-center rounded-md text-ink-muted hover:bg-slate-100 transition-colors"
              >
                <Copy className="size-3.5" aria-hidden />
              </button>
            </div>
            <pre className="overflow-x-auto rounded-md bg-slate-50 p-2.5 font-mono text-[11px] leading-relaxed text-ink">{query.sql}</pre>
            {query.error ? (
              <p className="text-[12px] text-rose-700">{query.error}</p>
            ) : (
              query.rows.length > 0 && <ResultTable columns={query.columns} rows={query.rows.slice(0, 10)} more={query.rows.length - 10} />
            )}
          </div>
        ))}
      </div>
    </details>
  );
}

function ResultTable({ columns, rows, more }: { columns: string[]; rows: unknown[][]; more: number }) {
  return (
    <div className="overflow-x-auto">
      <table className="w-full border-collapse text-left text-[11px]">
        <thead className="text-ink-muted">
          <tr>
            {columns.map((column) => (
              <th key={column} className="border-b border-line px-2 py-1 font-medium">
                {column}
              </th>
            ))}
          </tr>
        </thead>
        <tbody className="tnum">
          {rows.map((row, r) => (
            <tr key={r} className="border-b border-line-subtle last:border-0">
              {row.map((value, c) => (
                <td key={c} className="px-2 py-1 font-mono text-ink">
                  {value === null ? '–' : <CaseLinks text={String(value)} />}
                </td>
              ))}
            </tr>
          ))}
        </tbody>
      </table>
      {more > 0 && <p className="mt-1 text-[11px] text-ink-muted">and {more} more rows</p>}
    </div>
  );
}

/** The whole text fades in over about this long, however many words it has. */
const REVEAL_MS = 1400;
/** The words the markdown renders as text, leaving out table rules, list bullets and heading marks. */
const wordCount = (text: string) => countWords(text.replace(/^\s*([-*]|#+) |[|*`]|:?-{2,}:?/gm, ' '));
const wordStep = (text: string) => Math.min(30, Math.max(8, REVEAL_MS / Math.max(wordCount(text), 1)));
/** When the last word of a revealed answer has started to fade in. */
const revealMs = (text: string) => Math.round(wordCount(text) * wordStep(text));

/** How far apart the words' fades start, and the latest any may start. Null means no reveal. */
const Reveal = createContext<{ step: number; end: number } | null>(null);

/** Plain text split as `Words` renders it: words, with the spaces between them kept as they are. */
const splitWords = (text: string) => text.split(/(\s+)/).filter(Boolean);
const isSpace = (part: string) => /^\s+$/.test(part);
/** Inline text split as `Inline` renders it: bold, code and plain runs. */
const splitInline = (text: string) => text.split(/(\*\*[^*]+\*\*|`[^`]+`)/g).filter(Boolean);
const unmark = (part: string) => (part.startsWith('**') ? part.slice(2, -2) : part.startsWith('`') ? part.slice(1, -1) : part);
const countWords = (text: string) => splitWords(text).filter((part) => !isSpace(part)).length;
const countInline = (text: string) => splitInline(text).reduce((sum, part) => sum + countWords(unmark(part)), 0);

/**
 * Renders the agent's markdown (headings, lists, tables, bold and code) as plain React text: no HTML is ever injected.
 * With `reveal`, the words fade in one after another in reading order, as if being written.
 */
export function LakeMarkdown({ text, reveal = false }: { text: string; reveal?: boolean }) {
  const timing = reveal ? { step: wordStep(text), end: revealMs(text) } : null;
  // Each piece of inline text starts counting where the one before it ended, so the words fade in in reading order.
  let n = 0;
  const at = (inline: string) => {
    const start = n;
    n += countInline(inline);
    return start;
  };
  const lines = text.split('\n');
  const blocks: ReactNode[] = [];
  let i = 0;
  while (i < lines.length) {
    const line = lines[i].trim();
    if (line.startsWith('|') && i + 1 < lines.length && /^\|?\s*:?-{2,}/.test(lines[i + 1].trim())) {
      const cells = (row: string) =>
        row
          .trim()
          .replace(/^\||\|$/g, '')
          .split('|')
          .map((cell) => cell.trim());
      const head = cells(line);
      const body: string[][] = [];
      i += 2;
      while (i < lines.length && lines[i].trim().startsWith('|')) body.push(cells(lines[i++]));
      blocks.push(
        <div key={`t${i}`} className="overflow-x-auto">
          <table className="w-full border-collapse text-left text-[12px]">
            <thead className="text-ink-muted">
              <tr>
                {head.map((cell, c) => (
                  <th key={c} className="border-b border-line px-2 py-1.5 font-medium">
                    <Inline text={cell} start={at(cell)} />
                  </th>
                ))}
              </tr>
            </thead>
            <tbody className="tnum">
              {body.map((row, r) => (
                <tr key={r} className="border-b border-line-subtle last:border-0">
                  {row.map((cell, c) => (
                    <td key={c} className="px-2 py-1.5 text-ink">
                      <Inline text={cell} start={at(cell)} />
                    </td>
                  ))}
                </tr>
              ))}
            </tbody>
          </table>
        </div>,
      );
      continue;
    }
    if (/^[-*] /.test(line)) {
      const items: string[] = [];
      while (i < lines.length && /^[-*] /.test(lines[i].trim())) items.push(lines[i++].trim().slice(2));
      blocks.push(
        <ul key={`l${i}`} className="ml-4 list-disc space-y-1 text-[13px] text-ink-secondary">
          {items.map((item, n) => (
            <li key={n}>
              <Inline text={item} start={at(item)} />
            </li>
          ))}
        </ul>,
      );
      continue;
    }
    if (/^#{1,4} /.test(line)) {
      const heading = line.replace(/^#+ /, '');
      blocks.push(
        <h3 key={`h${i}`} className="text-sm font-semibold text-ink">
          <Inline text={heading} start={at(heading)} />
        </h3>,
      );
    } else if (line) {
      const paragraph = line.replace(/^>\s?/, '');
      blocks.push(
        <p key={`p${i}`} className="text-[13px] text-ink-secondary">
          <Inline text={paragraph} start={at(paragraph)} />
        </p>,
      );
    }
    i += 1;
  }
  return (
    <Reveal.Provider value={timing}>
      <div className="space-y-2 break-words leading-relaxed">{blocks}</div>
    </Reveal.Provider>
  );
}

/** Plain text, word by word when the answer is being revealed. A case number stays one word, so its link stays whole. */
function Words({ text, start }: { text: string; start: number }) {
  const timing = useContext(Reveal);
  if (!timing) return <CaseLinks text={text} />;
  let index = start;
  return (
    <>
      {splitWords(text).map((part, n) => {
        if (isSpace(part)) return part;
        // Never later than `end`, so no word is still to come once the parts after the text start.
        const delay = Math.min(index++ * timing.step, timing.end);
        return (
          <span key={n} className="animate-[fade-in_320ms_var(--ease-out)_both]" style={{ animationDelay: `${Math.round(delay)}ms` }}>
            <CaseLinks text={part} />
          </span>
        );
      })}
    </>
  );
}

function Inline({ text, start = 0 }: { text: string; start?: number }) {
  let offset = start;
  return (
    <>
      {splitInline(text).map((part, n) => {
        const words = unmark(part);
        const from = offset;
        offset += countWords(words);
        return part.startsWith('**') ? (
          <strong key={n} className="font-semibold text-ink">
            <Words text={words} start={from} />
          </strong>
        ) : part.startsWith('`') ? (
          <code key={n} className="rounded bg-slate-100 px-1 font-mono text-[12px] text-ink">
            <Words text={words} start={from} />
          </code>
        ) : (
          <span key={n}>
            <Words text={words} start={from} />
          </span>
        );
      })}
    </>
  );
}

/** The question box. As you type, earlier and suggested questions appear in a list under it. */
function Composer({
  value,
  onChange,
  onSend,
  busy,
}: {
  value: string;
  onChange: (value: string) => void;
  onSend: (question: string) => void;
  busy: boolean;
}) {
  const [open, setOpen] = useState(false);
  const [active, setActive] = useState(-1);
  const listId = useId();
  const typed = useDebounced(value.trim(), 250);
  const suggestions = useQuery({
    queryKey: ['lake', 'suggest', typed],
    queryFn: ({ signal }) => lakeAgent.suggest(typed, signal),
    enabled: typed.length >= 3,
    select: (r) => r.suggestions.filter((s) => s.toLowerCase() !== value.trim().toLowerCase()).slice(0, 5),
    staleTime: 60_000,
  });
  const options = open && value.trim().length >= 3 ? (suggestions.data ?? []) : [];

  const choose = (question: string) => {
    setOpen(false);
    setActive(-1);
    onSend(question);
  };
  const submit = (e: FormEvent) => {
    e.preventDefault();
    choose(value);
  };
  const keys = (e: KeyboardEvent<HTMLTextAreaElement>) => {
    if (options.length && e.key === 'ArrowDown') {
      e.preventDefault();
      setActive((n) => (n + 1) % options.length);
    } else if (options.length && e.key === 'ArrowUp') {
      e.preventDefault();
      setActive((n) => (n <= 0 ? options.length - 1 : n - 1));
    } else if (options.length && e.key === 'Tab' && !e.shiftKey) {
      e.preventDefault();
      onChange(options[Math.max(active, 0)]);
      setActive(-1);
    } else if (e.key === 'Escape') {
      setOpen(false);
      setActive(-1);
    } else if (e.key === 'Enter' && !e.shiftKey && !e.nativeEvent.isComposing) {
      e.preventDefault();
      choose(active >= 0 && options[active] ? options[active] : value);
    }
  };

  return (
    <div className="relative border-t border-line p-3 sm:p-4">
      {options.length > 0 && (
        <div
          id={listId}
          role="listbox"
          aria-label="Suggested questions"
          className="absolute right-3 bottom-full left-3 mb-1 overflow-hidden rounded-lg border border-line bg-white py-1 shadow-sm sm:right-4 sm:left-4"
        >
          {options.map((option, index) => (
            <div
              key={option}
              id={`${listId}-${index}`}
              role="option"
              tabIndex={-1}
              aria-selected={index === active}
              onMouseDown={(e) => {
                e.preventDefault();
                choose(option);
              }}
              className={`cursor-pointer px-3 py-2 text-[13px] ${index === active ? 'bg-slate-100 text-ink' : 'text-ink-secondary hover:bg-slate-50'}`}
            >
              {option}
            </div>
          ))}
          <p className="border-t border-line-subtle px-3 pt-1.5 pb-1 text-[11px] text-ink-muted" aria-hidden>
            ↑↓ to choose · Tab to fill in · Enter to ask
          </p>
        </div>
      )}
      <form onSubmit={submit} className="flex items-end gap-2">
        <textarea
          aria-label="Question for the lake"
          role="combobox"
          aria-expanded={options.length > 0}
          aria-controls={listId}
          aria-autocomplete="list"
          aria-activedescendant={active >= 0 ? `${listId}-${active}` : undefined}
          value={value}
          onChange={(e) => {
            onChange(e.target.value);
            setOpen(true);
            setActive(-1);
          }}
          onKeyDown={keys}
          onBlur={() => setOpen(false)}
          onFocus={() => setOpen(true)}
          maxLength={1000}
          rows={1}
          placeholder="Ask about cases, transactions, accounts or clients…"
          className="max-h-40 min-h-10 min-w-0 flex-1 resize-none rounded-lg border border-line bg-white px-3.5 py-2.5 text-base [field-sizing:content] sm:text-[13px] focus-visible:outline-2 focus-visible:outline-slate-900"
        />
        <button
          type="submit"
          aria-label="Ask"
          disabled={busy || !value.trim()}
          className="inline-flex size-10 shrink-0 items-center justify-center rounded-md bg-brand text-white hover:bg-brand-hover focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-slate-900 disabled:cursor-not-allowed transition-colors"
        >
          {busy ? <Loader2 className="size-4 animate-spin" aria-hidden /> : <ArrowUp className="size-4" aria-hidden />}
        </button>
      </form>
    </div>
  );
}
