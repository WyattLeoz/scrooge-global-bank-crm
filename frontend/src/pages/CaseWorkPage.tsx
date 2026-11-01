import { useCallback, useEffect, useRef, useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { Flag, FlagOff, Pencil } from 'lucide-react';
import { CasePageFrame } from '../components/layout/AppShell';
import { Card, DataRow, PageHeader } from '../components/ui/Card';
import { Button, IconSwap } from '../components/ui/Button';
import { CaseStatusBadge } from '../components/ui/CaseStatusBadge';
import { Dialog } from '../components/ui/Dialog';
import { ErrorPanel } from '../components/ui/misc';
import { useArrivals } from '../components/ui/useArrivals';
import { Badge } from '../components/ui/Badge';
import { CaseForm } from '../components/cases/CaseForm';
import { ClientContextCard } from '../components/cases/ClientContextCard';
import { CompleteCaseDialog } from '../components/cases/CompleteCaseDialog';
import { MeetingNotesCard } from '../components/cases/MeetingNotesCard';
import { MergedNote, RepeatCaseCard } from '../components/cases/RepeatCaseCard';
import { SimilarCasesCard } from '../components/cases/SimilarCasesCard';
import {
  AttachmentsCard,
  CaseSourceLabel,
  ClassificationCard,
  DueDate,
  PriorityCard,
  EmailThreadCard,
  ReplyCard,
  RequirementsCard,
} from '../components/cases/CaseWorkspace';
import { useToast } from '../components/ui/Toast';
import {
  CATEGORY_LABEL,
  REASON_REQUIRED,
  STATUS_LABEL,
  type CaseDetail,
  type CaseEvent,
  type CaseStatus,
  type MeetingNote,
  type ProfileChanges,
} from '../api/clientRequests';
import { formatCaseDate, useCasesApi } from '../api/useCasesApi';
import type { CaseStatus as StatusLabel } from '../types';

const ACTION_VARIANT: Partial<Record<CaseStatus, 'primary' | 'danger'>> = {
  APPROVED: 'primary',
  COMPLETED: 'primary',
  REJECTED: 'danger',
};

const eventKey = (event: CaseEvent) => `${event.type}-${event.occurredAt}`;

function describe(event: CaseEvent) {
  switch (event.type) {
    case 'CREATED':
      return 'Case created';
    case 'EDITED':
      return 'Details edited';
    case 'FLAGGED':
      return 'Flagged';
    case 'UNFLAGGED':
      return 'Flag removed';
    case 'STATUS_CHANGED':
      return `${event.fromStatus ? STATUS_LABEL[event.fromStatus] : '—'} → ${event.toStatus ? STATUS_LABEL[event.toStatus] : '—'}`;
    case 'CLASSIFIED':
      return 'Category set automatically';
    case 'REQUIREMENT_UPDATED':
      return 'Requirement updated';
    case 'REPLY_SENT':
      return 'Reply sent';
    case 'CLIENT_REPLIED':
      return 'Client replied';
    case 'MEETING_NOTE_ADDED':
      return 'Meeting note added';
    case 'MEETING_NOTE_REMOVED':
      return 'Meeting note removed';
  }
}

const READING_REFRESH_MS = 4000;
const READING_REFRESH_LIMIT_MS = 50 * 60 * 1000;

export function CaseWorkPage() {
  const { caseId = '' } = useParams<{ caseId: string }>();
  const api = useCasesApi();
  const toast = useToast();
  const navigate = useNavigate();
  const [detail, setShownDetail] = useState<CaseDetail | null>(null);
  // Counts every case the page has shown, so a background refresh that comes back late never replaces a newer one.
  const shown = useRef(0);
  const setDetail = useCallback((next: CaseDetail) => {
    shown.current += 1;
    setShownDetail(next);
  }, []);
  const [meetingNotes, setMeetingNotes] = useState<MeetingNote[]>([]);
  const [error, setError] = useState<unknown>(null);
  const [busy, setBusy] = useState(false);
  const [editing, setEditing] = useState(false);
  const [pending, setPending] = useState<CaseStatus | null>(null);
  const [completing, setCompleting] = useState(false);
  const [reason, setReason] = useState('');
  const [actionError, setActionError] = useState<string | null>(null);
  const arrived = useArrivals(detail?.timeline.map(eventKey), detail?.requestCase.caseNumber ?? '');

  const load = useCallback(() => {
    setError(null);
    api.get(caseId).then(setDetail).catch(setError);
  }, [api, caseId, setDetail]);

  useEffect(load, [load]);

  // Documents are read in the background; refresh quietly, one request at a time, until every reading has come back.
  // The service gives up on a reading after 45 minutes, so the page stops asking a little after that.
  const reading = detail?.attachments.some((a) => a.reading?.status === 'READING') ?? false;
  useEffect(() => {
    if (!reading) return;
    let stopped = false;
    let timer: number | undefined;
    const started = Date.now();
    const refresh = () => {
      if (stopped || Date.now() - started > READING_REFRESH_LIMIT_MS) return;
      const asked = shown.current;
      api
        .get(caseId)
        .then((fresh) => {
          if (!stopped && asked === shown.current) setDetail(fresh);
        })
        .catch(() => {})
        .finally(() => {
          if (!stopped) timer = window.setTimeout(refresh, READING_REFRESH_MS);
        });
    };
    timer = window.setTimeout(refresh, READING_REFRESH_MS);
    return () => {
      stopped = true;
      window.clearTimeout(timer);
    };
  }, [api, caseId, reading, setDetail]);

  async function run(action: () => Promise<CaseDetail>, message: string) {
    setBusy(true);
    setActionError(null);
    try {
      setDetail(await action());
      toast(message);
      return true;
    } catch (e) {
      setActionError(e instanceof Error ? e.message : 'Action failed');
      return false;
    } finally {
      setBusy(false);
    }
  }

  async function moveTo(target: CaseStatus, why?: string, profileChanges?: ProfileChanges) {
    const ok = await run(
      () => api.changeStatus(caseId, target, why, profileChanges),
      profileChanges ? "Completed; the client's profile was updated" : `Moved to ${STATUS_LABEL[target]}`,
    );
    if (ok) {
      setPending(null);
      setCompleting(false);
    }
  }

  if (error) {
    return (
      <CasePageFrame page={caseId}>
        <ErrorPanel error={error} onRetry={load} />
      </CasePageFrame>
    );
  }
  if (!detail) {
    return (
      <CasePageFrame page={caseId}>
        <p className="text-sm text-slate-400">Loading case…</p>
      </CasePageFrame>
    );
  }

  const c = detail.requestCase;
  const closed = c.nextStatuses.length === 0;

  return (
    <CasePageFrame page={c.caseNumber}>
      <PageHeader
        title={c.caseNumber}
        description={`${CATEGORY_LABEL[c.category]} · ${c.clientName}`}
        badges={
          <>
            <CaseStatusBadge status={STATUS_LABEL[c.status] as StatusLabel} />
            <CaseSourceLabel c={c} />
            {c.flaggedByMe && <Badge tone="rose">Flagged by you</Badge>}
          </>
        }
        actions={
          <>
            <Button
              variant="secondary"
              onClick={() =>
                run(() => (c.flaggedByMe ? api.unflag(caseId) : api.flag(caseId)), c.flaggedByMe ? 'Flag removed' : 'Flagged for you')
              }
              disabled={busy}
            >
              <IconSwap swapped={c.flaggedByMe} from={Flag} to={FlagOff} className="size-3.5" />
              {c.flaggedByMe ? 'Remove flag' : 'Flag'}
            </Button>
            <Button variant="secondary" onClick={() => setEditing(true)} disabled={busy || closed}>
              <Pencil size={14} /> Edit
            </Button>
          </>
        }
      />

      {actionError && (
        <p role="alert" className="mb-4 rounded-md border border-rose-200 bg-rose-50 px-3 py-2 text-xs font-medium text-rose-700">
          {actionError}
        </p>
      )}

      {(detail.repeatOf || detail.mergedInto) && (
        <div className="mb-6">
          {detail.mergedInto ? (
            <MergedNote into={detail.mergedInto} />
          ) : (
            <RepeatCaseCard
              detail={detail}
              busy={busy}
              onMerge={async (into) => {
                const ok = await run(() => api.merge(caseId, into), `Merged into ${into}`);
                if (ok) navigate(`/app/cases/${encodeURIComponent(into)}`);
                return ok;
              }}
              onNotARepeat={(of) => void run(() => api.notARepeat(caseId, of), `Marked as not a repeat of ${of}`)}
            />
          )}
        </div>
      )}

      <div className="grid gap-6 lg:grid-cols-[1fr_360px]">
        <div className="min-w-0 space-y-6">
          <PriorityCard c={c} />
          <ClassificationCard c={c} busy={busy} run={run} onChange={() => setEditing(true)} />
          <Card className="p-5">
            <h2 className="text-sm font-semibold text-ink">Request</h2>
            <dl className="mt-3 divide-y divide-line">
              <DataRow label="Client">{c.clientName}</DataRow>
              <DataRow label="Client ID">
                <Link to={`/app/clients/${encodeURIComponent(c.clientRef)}`} className="font-mono tnum hover:underline">
                  {c.clientRef}
                </Link>
              </DataRow>
              {c.clientEmail && <DataRow label="Email">{c.clientEmail}</DataRow>}
              <DataRow label="Source">{c.source === 'GMAIL' ? 'Gmail' : 'Entered by hand'}</DataRow>
              <DataRow label="Due">
                <DueDate c={c} busy={busy} run={run} />
              </DataRow>
              {c.receivedAt && <DataRow label="Received">{formatCaseDate(c.receivedAt)}</DataRow>}
              <DataRow label="Created">{formatCaseDate(c.createdAt)}</DataRow>
              <DataRow label="Updated">{formatCaseDate(c.updatedAt)}</DataRow>
            </dl>
            {c.source !== 'GMAIL' && <p className="mt-4 whitespace-pre-wrap text-sm text-slate-700">{c.details}</p>}
            {c.source === 'GMAIL' && (
              <p className="mt-3 text-xs text-slate-500">
                Compare the new details in the email with the current record on the client's profile before approving.
              </p>
            )}
          </Card>

          <ClientContextCard caseNumber={c.caseNumber} />
          {!closed && <SimilarCasesCard caseNumber={c.caseNumber} category={c.category} />}
          <MeetingNotesCard
            caseNumber={c.caseNumber}
            clientName={c.clientName}
            closed={c.status === 'REJECTED' || c.status === 'COMPLETED'}
            onNotes={setMeetingNotes}
            onChanged={load}
          />
          <EmailThreadCard detail={detail} />
          <ReplyCard detail={detail} busy={busy} run={run} />

          <Card className="p-5">
            <h2 className="text-sm font-semibold text-ink">Timeline</h2>
            <ol className="mt-3 space-y-3">
              {[...detail.timeline].reverse().map((event) => (
                <li
                  key={eventKey(event)}
                  className={`border-l-2 border-line pl-3 ${arrived(eventKey(event)) ? 'animate-[rise-in_220ms_var(--ease-out)]' : ''}`}
                >
                  <div className="text-sm font-medium text-ink">{describe(event)}</div>
                  {event.note && <div className="text-xs text-slate-600">“{event.note}”</div>}
                  <div className="text-[11px] text-slate-400">{formatCaseDate(event.occurredAt)}</div>
                </li>
              ))}
            </ol>
          </Card>
        </div>

        <div className="space-y-6">
          <RequirementsCard detail={detail} busy={busy} run={run} meetingNotes={meetingNotes} />

          <Card className="p-5">
            <h2 className="text-sm font-semibold text-ink">Change status</h2>
            {closed ? (
              <p className="mt-2 text-xs text-slate-500">This case is closed and can no longer be changed.</p>
            ) : (
              <div className="mt-3 flex flex-col gap-2">
                {c.nextStatuses.map((target) => (
                  <Button
                    key={target}
                    variant={ACTION_VARIANT[target] ?? 'secondary'}
                    disabled={busy || (target === 'APPROVED' && c.requirementsOutstanding)}
                    title={target === 'APPROVED' && c.requirementsOutstanding ? 'Finish the requirements first' : undefined}
                    onClick={() => {
                      if (REASON_REQUIRED.includes(target)) {
                        setReason('');
                        setPending(target);
                      } else if (target === 'COMPLETED' && c.category === 'PERSONAL_DETAILS_CHANGE') {
                        setActionError(null);
                        setCompleting(true);
                      } else {
                        void moveTo(target);
                      }
                    }}
                  >
                    {STATUS_LABEL[target]}
                  </Button>
                ))}
                {c.nextStatuses.includes('APPROVED') && c.requirementsOutstanding && (
                  <p className="text-xs text-amber-700">Approval opens once every requirement is received or not applicable.</p>
                )}
              </div>
            )}
          </Card>

          <AttachmentsCard detail={detail} busy={busy} run={run} />

          <Link to="/app/cases/inbox" className="text-xs text-slate-500 hover:underline">
            ← Back to inbox
          </Link>
        </div>
      </div>

      <Dialog open={editing} onClose={() => setEditing(false)} title="Edit case">
        <CaseForm
          initial={{ category: c.category, clientName: c.clientName, clientRef: c.clientRef, details: c.details }}
          submitLabel="Save changes"
          onCancel={() => setEditing(false)}
          onSubmit={async (value) => {
            const changes: Partial<typeof value> = {};
            (Object.keys(value) as (keyof typeof value)[]).forEach((key) => {
              if (value[key] !== c[key]) Object.assign(changes, { [key]: value[key] });
            });
            setDetail(await api.edit(caseId, changes));
            toast(changes.category ? 'Category changed; the checklist was replaced' : 'Case updated');
            setEditing(false);
          }}
        />
      </Dialog>

      <CompleteCaseDialog
        open={completing}
        caseNumber={c.caseNumber}
        busy={busy}
        error={actionError}
        onClose={() => setCompleting(false)}
        onComplete={(changes) => void moveTo('COMPLETED', undefined, changes)}
      />

      <Dialog
        open={pending !== null}
        onClose={() => setPending(null)}
        title={pending ? `Move to ${STATUS_LABEL[pending]}` : ''}
        description="A reason is required and is recorded on the timeline."
        footer={
          <>
            <Button variant="ghost" onClick={() => setPending(null)}>
              Cancel
            </Button>
            <Button
              variant="primary"
              disabled={busy || reason.trim().length === 0}
              onClick={() => pending && moveTo(pending, reason.trim())}
            >
              Confirm
            </Button>
          </>
        }
      >
        <textarea
          aria-label="Reason"
          rows={4}
          value={reason}
          onChange={(e) => setReason(e.target.value)}
          className="w-full rounded-md border border-line px-3 py-2 text-base focus:outline-none focus:ring-1 focus:ring-slate-900 sm:text-[13px]"
        />
      </Dialog>
    </CasePageFrame>
  );
}
