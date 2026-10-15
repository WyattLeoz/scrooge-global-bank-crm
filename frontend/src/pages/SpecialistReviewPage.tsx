import { useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import { ArrowRight, ClipboardCheck, ShieldAlert } from 'lucide-react';
import { CasePageFrame } from '../components/layout/AppShell';
import { Badge } from '../components/ui/Badge';
import { Button } from '../components/ui/Button';
import { Card } from '../components/ui/Card';
import { Eyebrow } from '../components/ui/Eyebrow';
import { MetricCard } from '../components/ui/MetricCard';
import { useStore, useToast, formatDate, formatDateTime, DEMO_NOW } from '../api';
import type { RequestCase, SpecialistDisposition } from '../types';

const DISPOSITIONS: SpecialistDisposition[] = [
  'Concern confirmed',
  'Flag not substantiated',
  'More customer information needed',
  'Refer to fraud/compliance',
];

function casePriority(requestCase: RequestCase): 'Critical' | 'Elevated' | 'Standard' {
  const findings = requestCase.documents.filter((document) => !document.supersededBy).flatMap((document) => document.findings);
  if (findings.some((finding) => finding.severity === 'Critical')) return 'Critical';
  if (findings.some((finding) => finding.severity === 'Warning')) return 'Elevated';
  return 'Standard';
}

function escalationTimestamp(requestCase: RequestCase): string {
  return (
    [...requestCase.timeline].reverse().find((event) => event.description.startsWith('Case escalated to'))?.timestamp ??
    requestCase.createdAt
  );
}

function maskQueueText(value: string, clientName: string): string {
  const escapedName = clientName.trim().replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
  return value
    .replace(new RegExp(escapedName, 'gi'), 'Client')
    .replace(/[\w.+-]+@[\w.-]+\.[A-Z]{2,}/gi, '••••@••••')
    .replace(/\b[STFG]\d{7}[A-Z]\b/gi, '••••••••')
    .replace(/\+?\d[\d\s().-]{7,}\d/g, '••••••••');
}

function SpecialistQueueCard({ requestCase }: { requestCase: RequestCase }) {
  const { agents, takeSpecialistReview, completeSpecialistReview } = useStore();
  const toast = useToast();
  const [outcome, setOutcome] = useState('');
  const [disposition, setDisposition] = useState<SpecialistDisposition>('Concern confirmed');
  const [submitting, setSubmitting] = useState(false);
  const inReview = requestCase.specialistReviewStatus === 'In review';
  const findings = requestCase.documents
    .filter((document) => !document.supersededBy)
    .flatMap((document) =>
      document.findings
        .filter((finding) => finding.severity === 'Warning' || finding.severity === 'Critical')
        .map((finding) => ({ documentType: document.documentType, finding })),
    );

  const startReview = () => {
    takeSpecialistReview(requestCase.id);
    toast.show('Case picked up for specialist review');
  };

  const returnToAgent = () => {
    if (!outcome.trim()) return;
    completeSpecialistReview(requestCase.id, disposition, outcome.trim());
    toast.show('Review completed and returned to the agent');
    setOutcome('');
    setSubmitting(false);
  };

  return (
    <Card className="p-5">
      <div className="flex flex-wrap items-start justify-between gap-4">
        <div className="min-w-0">
          <div className="flex flex-wrap items-center gap-2">
            <Link to={`/app/cases/${requestCase.id}?view=specialist`} className="text-sm font-semibold text-ink hover:underline">
              {requestCase.id}
            </Link>
            <Badge tone={inReview ? 'amber' : 'rose'}>{inReview ? 'In specialist review' : 'Queued'}</Badge>
            <Badge tone={casePriority(requestCase) === 'Critical' ? 'rose' : casePriority(requestCase) === 'Elevated' ? 'amber' : 'slate'}>
              {casePriority(requestCase)} priority
            </Badge>
          </div>
          <div className="mt-1 text-sm text-slate-700">Client identity hidden · {requestCase.category}</div>
          <div className="mt-1 text-xs text-slate-400">
            Escalated {formatDateTime(escalationTimestamp(requestCase))} · Owner:{' '}
            {agents.find((agent) => agent.id === requestCase.assignedAgent)?.name ?? 'Unassigned'} ·{' '}
            {requestCase.escalatedTo ?? 'Specialist Review Queue'}
          </div>
        </div>
        <Link
          to={`/app/cases/${requestCase.id}?view=specialist`}
          className="inline-flex items-center gap-1 text-xs font-medium text-slate-600 hover:text-slate-900"
        >
          Open case <ArrowRight size={13} />
        </Link>
      </div>

      <div className="mt-4 rounded-lg border border-slate-200 bg-slate-50 p-3">
        <div className="text-[10px] font-semibold uppercase tracking-wider text-slate-500">Escalation reason</div>
        <p className="mt-1 text-sm leading-5 text-slate-700">
          {maskQueueText(requestCase.decisionReason ?? 'Specialist review requested.', requestCase.clientName)}
        </p>
      </div>

      {findings.length > 0 && (
        <div className="mt-3 space-y-2">
          {findings.map(({ documentType, finding }) => (
            <div key={finding.id} className="flex items-start gap-2 rounded-lg border border-rose-100 bg-rose-50/60 px-3 py-2">
              <ShieldAlert size={14} className="mt-0.5 shrink-0 text-rose-600" />
              <div>
                <div className="text-xs font-semibold text-rose-800">
                  {finding.severity} · {documentType} · {finding.kind}
                </div>
                <p className="mt-0.5 text-xs leading-5 text-slate-600">{maskQueueText(finding.message, requestCase.clientName)}</p>
              </div>
            </div>
          ))}
        </div>
      )}

      {inReview ? (
        <div className="mt-4 border-t border-slate-100 pt-4">
          <div className="mb-2 flex items-center gap-2 text-xs text-slate-500">
            <ClipboardCheck size={14} /> Reviewing specialist:{' '}
            <span className="font-medium text-slate-700">{requestCase.specialistReviewBy ?? 'Unassigned'}</span>
          </div>
          {submitting ? (
            <div className="space-y-2">
              <label className="block text-xs font-medium text-slate-600">
                Assessment
                <select
                  value={disposition}
                  onChange={(event) => setDisposition(event.target.value as SpecialistDisposition)}
                  className="mt-1 h-9 w-full rounded-lg border border-slate-200 bg-white px-2.5 text-sm"
                >
                  {DISPOSITIONS.map((item) => (
                    <option key={item}>{item}</option>
                  ))}
                </select>
              </label>
              <textarea
                value={outcome}
                onChange={(event) => setOutcome(event.target.value)}
                rows={3}
                placeholder="Explain the evidence and what the owning agent should do next"
                className="w-full rounded-lg border border-slate-200 px-3 py-2 text-sm focus:outline-none focus:ring-1 focus:ring-slate-900"
              />
              <div className="flex flex-wrap gap-2">
                <Button size="sm" onClick={returnToAgent} disabled={!outcome.trim()}>
                  Send assessment to agent
                </Button>
                <Button size="sm" variant="secondary" onClick={() => setSubmitting(false)}>
                  Cancel
                </Button>
              </div>
            </div>
          ) : (
            <Button size="sm" onClick={() => setSubmitting(true)}>
              Record outcome
            </Button>
          )}
        </div>
      ) : (
        <div className="mt-4 border-t border-slate-100 pt-4">
          <Button size="sm" onClick={startReview}>
            Take this case
          </Button>
        </div>
      )}
    </Card>
  );
}

export function SpecialistReviewPage() {
  const { cases } = useStore();
  const queue = useMemo(
    () =>
      cases
        .filter((requestCase) => requestCase.status === 'Escalated')
        .sort((a, b) => {
          const priority = { Critical: 0, Elevated: 1, Standard: 2 };
          return (
            priority[casePriority(a)] - priority[casePriority(b)] ||
            new Date(escalationTimestamp(a)).getTime() - new Date(escalationTimestamp(b)).getTime()
          );
        }),
    [cases],
  );
  const queuedCount = queue.filter((requestCase) => requestCase.specialistReviewStatus !== 'In review').length;
  const inReviewCount = queue.length - queuedCount;

  return (
    <CasePageFrame breadcrumb="Specialist Review">
      <Eyebrow>{formatDate(DEMO_NOW)} · Client Request Management</Eyebrow>
      <div className="mt-1 flex flex-wrap items-center gap-3">
        <h1 className="text-2xl font-semibold tracking-[-0.035em] text-ink">Specialist Review</h1>
        <Badge tone="rose">{queue.length} open</Badge>
      </div>
      <p className="mt-1 text-sm text-slate-500">
        Assess flagged evidence, add a clear recommendation, and send the handoff to the owning agent. Client identity is hidden in this
        queue.
      </p>

      <div className="mt-6 grid grid-cols-2 gap-4 sm:max-w-xl">
        <MetricCard label="Waiting in queue" value={String(queuedCount)} />
        <MetricCard label="In specialist review" value={String(inReviewCount)} />
      </div>

      <div className="mt-6 space-y-3">
        {queue.map((requestCase) => (
          <SpecialistQueueCard key={requestCase.id} requestCase={requestCase} />
        ))}
        {queue.length === 0 && (
          <Card className="p-10 text-center">
            <ClipboardCheck size={24} className="mx-auto text-emerald-600" />
            <h2 className="mt-3 text-sm font-semibold text-slate-800">Queue is clear</h2>
            <p className="mt-1 text-sm text-slate-500">Escalated cases will appear here for specialist review.</p>
          </Card>
        )}
      </div>
    </CasePageFrame>
  );
}
