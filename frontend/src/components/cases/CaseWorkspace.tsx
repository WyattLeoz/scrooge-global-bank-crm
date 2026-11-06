import { useEffect, useRef, useState } from 'react';
import { CheckCircle2, Circle, Download, FileSearch, Loader2, Mail, MinusCircle, Paperclip, PenLine, Send, Sparkles } from 'lucide-react';
import { Card } from '../ui/Card';
import { Button } from '../ui/Button';
import { Notice } from '../ui/misc';
import { WordReveal, wordRevealMs } from '../ui/WordReveal';
import { ApiError } from '../../api/http';
import {
  CATEGORY_LABEL,
  type AttachmentReading,
  type CaseAttachment,
  type CaseDetail,
  type CaseRequirement,
  type CaseSummary,
  type CheckedDocument,
  type DocumentKind,
  type MeetingNote,
  type ReplyDraft,
  type RequirementStatus,
} from '../../api/clientRequests';
import { DocumentChecksList, ReadingWarnings } from './DocumentChecks';
import { evidenceText, meetingEvidence } from './meetingNotes';
import { formatCaseDate, useCasesApi } from '../../api/useCasesApi';
import { deadlineLabel } from '../../lib/caseDeadline';

/** Where a case came from, shown wherever cases are listed: email cases can be answered in the CRM. */
export function CaseSourceLabel({ c }: { c: Pick<CaseSummary, 'source' | 'replyByEmail'> }) {
  return c.source === 'GMAIL' ? (
    <span className="inline-flex h-[22px] shrink-0 items-center gap-1 rounded-md bg-sky-50 px-1.5 text-xs font-medium text-sky-700">
      <Mail size={11} aria-hidden /> From email
    </span>
  ) : (
    <span className="inline-flex h-[22px] shrink-0 items-center gap-1 rounded-md bg-slate-100 px-1.5 text-xs font-medium text-slate-700">
      <PenLine size={11} aria-hidden /> Entered by hand
    </span>
  );
}

type Run = (action: () => Promise<CaseDetail>, message: string) => Promise<boolean>;

function errorText(error: unknown) {
  if (error instanceof ApiError) return error.detail ?? error.title;
  return error instanceof Error ? error.message : 'Something went wrong';
}

function fileSize(bytes: number) {
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1024 * 1024) return `${Math.round(bytes / 1024)} KB`;
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
}

function classifierLabel(by: string | null) {
  if (!by) return null;
  if (by === 'AGENT') return 'set by you';
  if (by === 'KEYWORD_RULES') return 'keyword rules';
  return by;
}

const DUE_TONE = { rose: 'text-rose-700', amber: 'text-amber-800', slate: 'text-slate-500' } as const;

/** The day in Singapore, as a date input wants it: "2026-11-06". */
function singaporeDay(iso: string) {
  return new Date(iso).toLocaleDateString('en-CA', { timeZone: 'Asia/Singapore' });
}

/** The time of day in Singapore, "17:00", so a new due day keeps it. */
function singaporeTime(iso: string) {
  return new Date(iso).toLocaleTimeString('en-GB', { hour: '2-digit', minute: '2-digit', hour12: false, timeZone: 'Asia/Singapore' });
}

/**
 * When the client is owed an answer, how that stands, and for an open case a way to agree another day with the client.
 * The new day keeps the time of day; the change goes on the timeline.
 */
export function DueDate({ c, busy, run }: { c: CaseSummary; busy: boolean; run: Run }) {
  const api = useCasesApi();
  const [changing, setChanging] = useState(false);
  const [day, setDay] = useState('');
  const closed = c.nextStatuses.length === 0;
  const state = deadlineLabel(c);
  if (!c.dueAt) return <span className="text-slate-500">No deadline</span>;
  if (changing) {
    return (
      <form
        className="flex flex-wrap items-center gap-2"
        onSubmit={async (e) => {
          e.preventDefault();
          const dueAt = new Date(`${day}T${singaporeTime(c.dueAt as string)}:00+08:00`).toISOString();
          if (await run(() => api.edit(c.caseNumber, { dueAt }), 'Due date changed')) setChanging(false);
        }}
      >
        <input
          type="date"
          aria-label="New due day"
          required
          value={day}
          min={singaporeDay(c.createdAt)}
          onChange={(e) => setDay(e.target.value)}
          className="h-8 rounded-md border border-line bg-white px-2 text-base sm:text-[13px]"
        />
        <Button size="sm" variant="primary" type="submit" disabled={busy || !day}>
          Save
        </Button>
        <Button size="sm" variant="ghost" type="button" onClick={() => setChanging(false)}>
          Cancel
        </Button>
      </form>
    );
  }
  return (
    <span className="inline-flex flex-wrap items-center gap-x-2">
      <span>{formatCaseDate(c.dueAt)}</span>
      {state && <span className={`text-xs font-medium ${DUE_TONE[state.tone]}`}>{state.text}</span>}
      {!closed && (
        <button
          type="button"
          className="text-xs text-slate-500 underline-offset-2 hover:underline"
          disabled={busy}
          onClick={() => {
            setDay(singaporeDay(c.dueAt as string));
            setChanging(true);
          }}
        >
          Change
        </button>
      )}
    </span>
  );
}

/** The first of the agent's priority rules this case matches, and why. Nothing when no rule does. */
export function PriorityCard({ c }: { c: CaseSummary }) {
  if (!c.priority) return null;
  return (
    <Card className="p-5">
      <h2 className="text-sm font-semibold text-ink">
        Priority {c.priority.rank} · {c.priority.rule}
      </h2>
      <p className="mt-1 text-sm text-slate-700">Because {c.priority.because.join(', and ')}.</p>
      <a href="/app/cases/priority-rules" className="mt-2 inline-block text-xs text-slate-500 hover:underline">
        Change your priority rules
      </a>
    </Card>
  );
}

/** How the category was chosen, and a prompt to confirm it when the classifier was unsure. */
export function ClassificationCard({ c, busy, run, onChange }: { c: CaseSummary; busy: boolean; run: Run; onChange: () => void }) {
  const api = useCasesApi();
  if (!c.classifiedBy) return null;
  const closed = c.nextStatuses.length === 0;
  return (
    <Card className="p-5">
      <div className="flex items-start gap-3">
        <Sparkles size={16} className="mt-0.5 shrink-0 text-slate-500" aria-hidden />
        <div className="min-w-0 flex-1">
          <h2 className="text-sm font-semibold text-ink">Category: {CATEGORY_LABEL[c.category]}</h2>
          <p className="mt-0.5 text-xs text-slate-500">
            Chosen by {classifierLabel(c.classifiedBy)}
            {c.classificationConfidence != null && ` · confidence ${Math.round(c.classificationConfidence * 100)}%`}
          </p>
          {c.classificationReason && <p className="mt-2 text-sm text-slate-700">{c.classificationReason}</p>}
          {c.categoryNeedsReview && !closed && (
            <div className="mt-3 space-y-2">
              <Notice tone="amber">
                The classifier was not sure. Confirm the category or change it; changing it replaces the checklist.
              </Notice>
              <div className="flex flex-wrap gap-2">
                <Button
                  size="sm"
                  variant="primary"
                  disabled={busy}
                  onClick={() => run(() => api.confirmCategory(c.caseNumber), 'Category confirmed')}
                >
                  Confirm {CATEGORY_LABEL[c.category]}
                </Button>
                <Button size="sm" variant="secondary" disabled={busy} onClick={onChange}>
                  Change category
                </Button>
              </div>
            </div>
          )}
        </div>
      </div>
    </Card>
  );
}

const STATUS_ICON: Record<RequirementStatus, typeof Circle> = {
  PENDING: Circle,
  RECEIVED: CheckCircle2,
  NOT_APPLICABLE: MinusCircle,
};

const STATUS_TEXT: Record<RequirementStatus, string> = {
  PENDING: 'Pending',
  RECEIVED: 'Received',
  NOT_APPLICABLE: 'Not applicable',
};

/** What the category needs before approval. The agent decides each item; nothing is ticked automatically. */
export function RequirementsCard({
  detail,
  busy,
  run,
  meetingNotes = [],
}: {
  detail: CaseDetail;
  busy: boolean;
  run: Run;
  /** Kept meeting statements show under the pending item they answer. They never tick it. */
  meetingNotes?: MeetingNote[];
}) {
  const c = detail.requestCase;
  const evidence = meetingEvidence(detail.requirements, meetingNotes);
  const api = useCasesApi();
  const [documents, setDocuments] = useState<CheckedDocument[]>([]);
  // Read again whenever an attachment is read, or its reading changes.
  const readings = detail.attachments.map((a) => a.reading?.readAt ?? '').join('|');
  // biome-ignore lint/correctness/useExhaustiveDependencies: readings is the refresh trigger
  useEffect(() => {
    if (!detail.attachments.some((a) => a.reading?.status === 'READ')) {
      setDocuments([]);
      return;
    }
    api
      .documentChecks(c.caseNumber)
      .then((r) => setDocuments(r.documents))
      .catch(() => setDocuments([]));
  }, [api, c.caseNumber, readings]);
  if (detail.requirements.length === 0) {
    return (
      <Card className="p-5">
        <h2 className="text-sm font-semibold text-ink">Requirements</h2>
        <p className="mt-2 text-xs text-slate-500">A general enquiry needs no documents.</p>
      </Card>
    );
  }
  const done = detail.requirements.filter((r) => r.status !== 'PENDING').length;
  return (
    <Card className="p-5">
      <div className="flex items-baseline justify-between gap-2">
        <h2 className="text-sm font-semibold text-ink">Requirements</h2>
        <span className="text-xs text-slate-500 tnum">
          {done} of {detail.requirements.length} done
        </span>
      </div>
      <p className="mt-1 text-xs text-slate-500">Every item must be received or not applicable before the case can be approved.</p>
      <ul className="mt-3 divide-y divide-line">
        {detail.requirements.map((requirement) => (
          <RequirementRow
            key={requirement.code}
            caseNumber={c.caseNumber}
            requirement={requirement}
            attachments={detail.attachments}
            documents={documents.filter((d) => d.requirement === requirement.code && d.checks.length > 0)}
            said={(evidence[requirement.code] ?? []).map(evidenceText)}
            locked={busy || c.nextStatuses.length === 0}
            run={run}
          />
        ))}
      </ul>
    </Card>
  );
}

function RequirementRow({
  caseNumber,
  requirement,
  attachments,
  documents,
  said,
  locked,
  run,
}: {
  caseNumber: string;
  requirement: CaseRequirement;
  attachments: CaseAttachment[];
  /** Documents read as evidence for this item, with their checks. */
  documents: CheckedDocument[];
  /** What the client said in a meeting that answers this item, already worded for the agent. */
  said: string[];
  locked: boolean;
  run: Run;
}) {
  const api = useCasesApi();
  const [status, setStatus] = useState<RequirementStatus>(requirement.status);
  const [attachmentId, setAttachmentId] = useState(requirement.attachmentId ?? '');
  const [note, setNote] = useState(requirement.note ?? '');
  // Every save and background refresh brings new requirement objects, so reset only when this row's saved values or the
  // case change; otherwise saving one row would throw away the agent's unsaved change on another.
  // biome-ignore lint/correctness/useExhaustiveDependencies: caseNumber resets a row reused for another case
  useEffect(() => {
    setStatus(requirement.status);
    setAttachmentId(requirement.attachmentId ?? '');
    setNote(requirement.note ?? '');
  }, [caseNumber, requirement.status, requirement.attachmentId, requirement.note]);
  const changed = status !== requirement.status || attachmentId !== (requirement.attachmentId ?? '') || note !== (requirement.note ?? '');
  const Icon = STATUS_ICON[requirement.status];
  // The icon pops in when the agent's saved change swaps it, never when a case opens: the row is reused when another
  // case of the same category opens, so only a change within the same case counts.
  const shown = useRef({ caseNumber, status: requirement.status, swapped: false });
  if (shown.current.caseNumber !== caseNumber) shown.current = { caseNumber, status: requirement.status, swapped: false };
  else if (shown.current.status !== requirement.status) shown.current = { caseNumber, status: requirement.status, swapped: true };
  const linked = attachments.find((a) => a.id === requirement.attachmentId);

  return (
    <li className="py-3">
      <div className="flex items-start gap-2">
        <Icon
          key={requirement.status}
          size={16}
          className={`mt-0.5 shrink-0 ${requirement.status === 'RECEIVED' ? 'text-emerald-600' : requirement.status === 'PENDING' ? 'text-amber-600' : 'text-slate-400'} ${shown.current.swapped ? 'animate-[pop-in_200ms_var(--ease-out)]' : ''}`}
          aria-label={STATUS_TEXT[requirement.status]}
        />
        <div className="min-w-0 flex-1">
          <div className="text-sm font-medium text-ink">{requirement.label}</div>
          <div className="text-xs text-slate-500">{requirement.guidance}</div>
          {said.map((line) => (
            <div key={line} className="mt-1 text-xs text-sky-800">
              {line}
            </div>
          ))}
          {linked && (
            <div className="mt-1 flex items-center gap-1 text-xs text-slate-600">
              <Paperclip size={11} aria-hidden /> {linked.filename}
            </div>
          )}
          {documents.map((document) => (
            <div key={document.attachmentId}>
              <DocumentChecksList document={document} />
              {requirement.attachmentId !== document.attachmentId && (
                <Button
                  size="sm"
                  variant="secondary"
                  className="mt-1.5"
                  disabled={locked}
                  onClick={() =>
                    run(
                      () =>
                        api.updateRequirement(caseNumber, requirement.code, { status: 'RECEIVED', attachmentId: document.attachmentId }),
                      `${requirement.label}: received`,
                    )
                  }
                >
                  Use {document.filename} for this item
                </Button>
              )}
            </div>
          ))}
          <div className="mt-2 grid gap-2 sm:grid-cols-[150px_1fr]">
            <select
              aria-label={`${requirement.label} status`}
              value={status}
              disabled={locked}
              onChange={(e) => setStatus(e.target.value as RequirementStatus)}
              className="h-8 rounded-md border border-line bg-white px-2 text-base sm:text-[13px]"
            >
              {(Object.keys(STATUS_TEXT) as RequirementStatus[]).map((value) => (
                <option key={value} value={value}>
                  {STATUS_TEXT[value]}
                </option>
              ))}
            </select>
            {status === 'RECEIVED' && attachments.length > 0 ? (
              <select
                aria-label={`${requirement.label} attachment`}
                value={attachmentId}
                disabled={locked}
                onChange={(e) => setAttachmentId(e.target.value)}
                className="h-8 rounded-md border border-line bg-white px-2 text-base sm:text-[13px]"
              >
                <option value="">No attachment (stated in the email)</option>
                {attachments.map((a) => (
                  <option key={a.id} value={a.id}>
                    {a.filename}
                  </option>
                ))}
              </select>
            ) : (
              <span />
            )}
          </div>
          <input
            aria-label={`${requirement.label} note`}
            placeholder="Note (optional)"
            value={note}
            maxLength={1000}
            disabled={locked}
            onChange={(e) => setNote(e.target.value)}
            className="mt-2 h-8 w-full rounded-md border border-line px-2 text-base sm:text-[13px]"
          />
          {changed && (
            <div className="mt-2 flex gap-2">
              <Button
                size="sm"
                variant="primary"
                disabled={locked}
                onClick={() =>
                  run(
                    () =>
                      api.updateRequirement(caseNumber, requirement.code, {
                        status,
                        attachmentId: status === 'RECEIVED' && attachmentId ? attachmentId : null,
                        note: note.trim() || undefined,
                      }),
                    `${requirement.label}: ${STATUS_TEXT[status].toLowerCase()}`,
                  )
                }
              >
                Save
              </Button>
              <Button
                size="sm"
                variant="ghost"
                onClick={() => {
                  setStatus(requirement.status);
                  setAttachmentId(requirement.attachmentId ?? '');
                  setNote(requirement.note ?? '');
                }}
              >
                Undo
              </Button>
            </div>
          )}
        </div>
      </div>
    </li>
  );
}

/** Files the client attached, streamed from the agent's Gmail on request, with what kind of document each is. */
export function AttachmentsCard({ detail, busy, run }: { detail: CaseDetail; busy: boolean; run: Run }) {
  const api = useCasesApi();
  const c = detail.requestCase;
  const attachments = detail.attachments;
  const [error, setError] = useState<string | null>(null);
  const [downloading, setDownloading] = useState<string | null>(null);

  async function download(attachment: CaseAttachment) {
    setError(null);
    setDownloading(attachment.id);
    try {
      const blob = await api.attachment(c.caseNumber, attachment.id);
      const url = URL.createObjectURL(blob);
      const link = document.createElement('a');
      link.href = url;
      link.download = attachment.filename;
      link.click();
      setTimeout(() => URL.revokeObjectURL(url), 1000);
    } catch (e) {
      setError(errorText(e));
    } finally {
      setDownloading(null);
    }
  }

  return (
    <Card className="p-5">
      <h2 className="text-sm font-semibold text-ink">Attachments</h2>
      {attachments.length === 0 ? (
        <p className="mt-2 text-xs text-slate-500">No files attached yet.</p>
      ) : (
        <ul className="mt-3 divide-y divide-line">
          {attachments.map((attachment) => (
            <li key={attachment.id} className="py-2 first:pt-0 last:pb-0">
              <div className="flex items-center justify-between gap-2">
                <div className="min-w-0">
                  <div className="truncate text-sm text-ink">{attachment.filename}</div>
                  <div className="text-[11px] text-slate-400">
                    {fileSize(attachment.sizeBytes)} · {formatCaseDate(attachment.receivedAt)}
                  </div>
                </div>
                <div className="flex shrink-0 gap-1">
                  {/* Not read yet, failed, or read before documents were checked (no kind): offer to read it (again). */}
                  {attachment.reading?.status !== 'UNSUPPORTED' &&
                    attachment.reading?.status !== 'READING' &&
                    (attachment.reading?.status !== 'READ' || !attachment.reading.kind) && (
                      <Button
                        size="sm"
                        variant="secondary"
                        disabled={busy}
                        onClick={() => run(() => api.readAttachment(c.caseNumber, attachment.id), `Read ${attachment.filename}`)}
                        aria-label={`Read ${attachment.filename} again`}
                        title="Read this file again"
                      >
                        <FileSearch size={13} />
                      </Button>
                    )}
                  <Button
                    size="sm"
                    variant="secondary"
                    loading={downloading === attachment.id}
                    onClick={() => download(attachment)}
                    aria-label={`Download ${attachment.filename}`}
                  >
                    <Download size={13} />
                  </Button>
                </div>
              </div>
              {attachment.reading && (
                <ReadingSummary
                  attachment={attachment}
                  reading={attachment.reading}
                  requirement={detail.requirements.find((r) => r.code === attachment.reading?.suggestedRequirement)}
                />
              )}
            </li>
          ))}
        </ul>
      )}
      {error && (
        <div className="mt-3">
          <Notice tone="rose">{error}</Notice>
        </div>
      )}
    </Card>
  );
}

/** What kind of document a file is and which checklist item its checks are under; the checks show on that item. */
function ReadingSummary({
  attachment,
  reading,
  requirement,
}: {
  attachment: CaseAttachment;
  reading: AttachmentReading;
  requirement: CaseRequirement | undefined;
}) {
  if (reading.status === 'UNSUPPORTED') {
    return <p className="mt-1 text-[11px] text-slate-400">Not read: {reading.detail ?? 'file type not supported'}</p>;
  }
  if (reading.status === 'READING') {
    return (
      <p className="mt-1 flex items-center gap-1 text-[11px] text-slate-500" role="status">
        <Loader2 size={11} className="animate-spin" aria-hidden /> Reading the document…
      </p>
    );
  }
  if (reading.status !== 'READ') {
    return (
      <p className="mt-1 text-[11px] text-amber-700">
        {reading.status === 'UNREADABLE' ? 'Not a document' : 'Reading failed'}: {reading.detail ?? 'try again'}
      </p>
    );
  }
  if (!reading.kind) {
    return <p className="mt-1 text-[11px] text-slate-500">Read before documents were checked: read it again to check it.</p>;
  }
  const alreadyLinked = requirement?.status === 'RECEIVED' && requirement.attachmentId === attachment.id;
  return (
    <div className="mt-1 flex flex-wrap items-center gap-x-2 gap-y-1 text-[11px]">
      <span className="text-slate-600">{KIND_LABEL[reading.kind]}</span>
      {requirement && reading.suggestedLabel ? (
        alreadyLinked ? (
          <span className="text-emerald-700">· used for {reading.suggestedLabel}</span>
        ) : (
          <span className="text-slate-400">· checked under {reading.suggestedLabel}, in Requirements</span>
        )
      ) : (
        <span className="text-slate-400">· not evidence for any item on this case</span>
      )}
      <div className="basis-full">
        <ReadingWarnings warnings={reading.warnings} />
      </div>
    </div>
  );
}

const KIND_LABEL: Record<DocumentKind, string> = {
  ID_CARD: 'Identity card',
  PASSPORT: 'Passport',
  UTILITY_BILL: 'Utility bill',
  BANK_STATEMENT: 'Bank statement',
  CARD_STATEMENT: 'Card statement',
  TELCO_STATEMENT: 'Telco bill',
  TENANCY_AGREEMENT: 'Tenancy agreement',
  MARRIAGE_CERTIFICATE: 'Marriage certificate',
  DEED_POLL: 'Deed poll',
  OTHER: 'Other document',
  UNREADABLE: 'Not a document',
};

/** The emails on the case, oldest first, as plain text. */
export function EmailThreadCard({ detail }: { detail: CaseDetail }) {
  if (detail.messages.length === 0) return null;
  return (
    <Card className="p-5">
      <h2 className="text-sm font-semibold text-ink">Email thread</h2>
      <ol className="mt-3 space-y-4">
        {detail.messages.map((message) => (
          <li
            key={message.id}
            className={`rounded-md border px-4 py-3 ${message.direction === 'OUTBOUND' ? 'border-sky-200 bg-sky-50/50' : 'border-line bg-white'}`}
          >
            <div className="flex flex-wrap items-baseline justify-between gap-2 text-xs text-slate-500">
              <span>
                <span className="font-medium text-ink">{message.direction === 'OUTBOUND' ? 'You' : message.fromAddress}</span>
                {message.direction === 'OUTBOUND' && message.toAddress && ` → ${message.toAddress}`}
              </span>
              <span>{formatCaseDate(message.occurredAt)}</span>
            </div>
            {message.subject && <div className="mt-1 text-sm font-medium text-ink">{message.subject}</div>}
            <p className="mt-2 max-h-80 overflow-y-auto whitespace-pre-wrap text-sm text-slate-700">{message.body}</p>
          </li>
        ))}
      </ol>
    </Card>
  );
}

/** Reply to the client in their own email thread, from the agent's Gmail. */
export function ReplyCard({ detail, busy, run }: { detail: CaseDetail; busy: boolean; run: Run }) {
  const api = useCasesApi();
  const c = detail.requestCase;
  const [body, setBody] = useState('');
  const [markNeedsInfo, setMarkNeedsInfo] = useState(false);
  const [draft, setDraft] = useState<ReplyDraft | null>(null);
  const [drafting, setDrafting] = useState(false);
  const [draftError, setDraftError] = useState<string | null>(null);
  // A new AI draft fades in word by word over the reply box; the box itself takes over once the last word is in.
  const [revealing, setRevealing] = useState<string | null>(null);
  const replyBox = useRef<HTMLTextAreaElement>(null);
  const canMarkNeedsInfo = c.nextStatuses.includes('NEEDS_INFORMATION');

  useEffect(() => {
    if (revealing === null) return;
    const timer = window.setTimeout(() => setRevealing(null), wordRevealMs(revealing));
    return () => window.clearTimeout(timer);
  }, [revealing]);

  /** Ends the reveal at once and hands over to the reply box, for an agent who wants to edit straight away. */
  function skipReveal() {
    setRevealing(null);
    requestAnimationFrame(() => replyBox.current?.focus());
  }
  const missing = detail.requirements.filter((r) => r.status === 'PENDING');

  async function draftReply() {
    if (body.trim() && !window.confirm('Replace what you have written with a new draft?')) return;
    setDrafting(true);
    setDraftError(null);
    try {
      const suggested = await api.replyDraft(c.caseNumber);
      setDraft(suggested);
      setBody(suggested.text);
      // Only the model's text is written out; a template draft appears whole, as it always has.
      if (suggested.generatedBy === 'model') setRevealing(suggested.text);
      setMarkNeedsInfo(canMarkNeedsInfo && missing.length > 0);
    } catch (e) {
      setDraftError(errorText(e));
    } finally {
      setDrafting(false);
    }
  }

  // A case entered by hand has no email thread to send in, but a draft is still useful to copy.
  const canSend = c.replyByEmail;
  const [copied, setCopied] = useState(false);

  async function copyReply() {
    try {
      await navigator.clipboard.writeText(body);
      setCopied(true);
      setTimeout(() => setCopied(false), 2000);
    } catch {
      setDraftError('Could not copy; select the text and copy it instead.');
    }
  }

  async function sendReply() {
    const text = body.trim();
    const sent = await run(() => api.reply(c.caseNumber, text), `Reply sent to ${c.clientEmail}`);
    if (!sent) return;
    setBody('');
    setDraft(null);
    if (markNeedsInfo && canMarkNeedsInfo) {
      const reason = missing.length
        ? `Asked the client for: ${missing.map((r) => r.label).join(', ')}`
        : 'Asked the client for more information';
      await run(() => api.changeStatus(c.caseNumber, 'NEEDS_INFORMATION', reason), 'Moved to Needs information');
    }
    setMarkNeedsInfo(false);
  }

  return (
    <Card className="p-5">
      <div className="flex flex-wrap items-baseline justify-between gap-2">
        <h2 className="text-sm font-semibold text-ink">Reply to client</h2>
        <span className="text-xs text-slate-500">
          {canSend ? `To ${c.clientEmail}, in the same thread` : 'Entered by hand: no email thread to send in, so copy the reply'}
        </span>
      </div>
      <div className="mt-3 flex flex-wrap items-center gap-2">
        <Button size="sm" variant="secondary" disabled={busy || drafting} loading={drafting} onClick={() => void draftReply()}>
          <Sparkles size={13} /> Draft reply
        </Button>
        <span className="text-[11px] text-slate-500">Uses the email, the checklist and the client's records. Check it before sending.</span>
      </div>
      {draftError && (
        <div className="mt-2">
          <Notice tone="rose">{draftError}</Notice>
        </div>
      )}
      {draft && (
        <div className="mt-3 animate-[fade-in_320ms_var(--ease-out)] space-y-2 rounded-md border border-line bg-slate-50 p-3 text-xs">
          <div className="font-medium text-ink">
            {draft.generatedBy === 'model' ? 'AI draft' : 'Template draft'}
            <span className="font-normal text-slate-500">
              {draft.generatedBy === 'model' && draft.model ? ` · ${draft.model}` : ''} ·{' '}
              {canSend ? 'nothing is sent until you press Send reply' : 'nothing is sent from here'}
            </span>
          </div>
          {draft.warnings.length > 0 && (
            <ul className="space-y-1">
              {draft.warnings.map((w) => (
                <li key={w} className="text-amber-800">
                  ⚠ {w}
                </li>
              ))}
            </ul>
          )}
          {draft.facts.length > 0 && (
            <details>
              <summary className="cursor-pointer text-slate-600">Based on {draft.facts.length} facts</summary>
              <ul className="mt-1 list-disc space-y-0.5 pl-4 text-slate-600">
                {draft.facts.map((f) => (
                  <li key={f}>{f}</li>
                ))}
              </ul>
            </details>
          )}
        </div>
      )}
      <div className="relative mt-3">
        <textarea
          ref={replyBox}
          aria-label="Reply"
          rows={8}
          maxLength={20000}
          value={body}
          onChange={(e) => setBody(e.target.value)}
          placeholder="Write your reply…"
          className={`block w-full rounded-md border border-line px-3 py-2 text-base focus:outline-none focus:ring-1 focus:ring-slate-900 sm:text-[13px] ${revealing === null ? '' : 'invisible'}`}
        />
        {revealing !== null && (
          // The same box, type and spacing as the textarea, so nothing moves when it takes over. Screen readers get the
          // textarea itself a moment later; a click skips straight to it.
          <div
            aria-hidden
            data-testid="reply-reveal"
            onClick={skipReveal}
            className="absolute inset-0 cursor-text overflow-hidden whitespace-pre-wrap break-words rounded-md border border-line px-3 py-2 text-base sm:text-[13px]"
          >
            <WordReveal text={revealing} />
          </div>
        )}
      </div>
      {canSend && canMarkNeedsInfo && (
        <label className="mt-2 flex items-center gap-2 text-xs text-slate-600">
          <input type="checkbox" checked={markNeedsInfo} onChange={(e) => setMarkNeedsInfo(e.target.checked)} />
          Also move the case to Needs information
        </label>
      )}
      <div className="mt-3 flex justify-end">
        {canSend ? (
          <Button variant="primary" disabled={busy || body.trim().length === 0} loading={busy} onClick={sendReply}>
            <Send size={14} /> Send reply
          </Button>
        ) : (
          <Button variant="secondary" disabled={body.trim().length === 0} onClick={() => void copyReply()}>
            {copied ? 'Copied' : 'Copy reply'}
          </Button>
        )}
      </div>
    </Card>
  );
}
