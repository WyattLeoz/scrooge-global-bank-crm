import { useState } from 'react';
import { Link, useLocation, useParams } from 'react-router-dom';
import {
  AlertTriangle,
  CheckCircle2,
  ChevronDown,
  CircleHelp,
  Eye,
  EyeOff,
  FileWarning,
  MessageSquare,
  RotateCw,
  ShieldAlert,
  X,
} from 'lucide-react';
import clsx from 'clsx';
import { CasePageFrame } from '../components/layout/AppShell';
import { Card } from '../components/ui/Card';
import { Badge } from '../components/ui/Badge';
import { Button } from '../components/ui/Button';
import { Eyebrow } from '../components/ui/Eyebrow';
import { CaseStatusBadge } from '../components/ui/CaseStatusBadge';
import { DocumentStatusBadge } from '../components/ui/DocumentStatusBadge';
import { FindingSeverityBadge } from '../components/ui/FindingSeverityBadge';
import { useStore, useToast, formatDate, formatDateTime } from '../api';
import type { AccountType, CaseDocument, DocumentDecision, RequestCategory } from '../types';

const CATEGORIES: RequestCategory[] = [
  'Client onboarding',
  'Personal details change',
  'Account application',
  'Transaction dispute',
  'General enquiry',
];

function maskSensitiveText(value: string, clientName?: string): string {
  let masked = value;
  if (clientName?.trim()) {
    const escapedName = clientName.trim().replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
    masked = masked.replace(new RegExp(escapedName, 'gi'), 'Client');
  }
  return masked
    .replace(/[\w.+-]+@[\w.-]+\.[A-Z]{2,}/gi, '••••@••••')
    .replace(/\b[STFG]\d{7}[A-Z]\b/gi, '••••••••')
    .replace(/\+?\d[\d\s().-]{7,}\d/g, '••••••••');
}

function maskFieldValue(field: string, value: string, clientName?: string): string {
  if (/name|email|phone|mobile|address|postal|birth|identity|nric|passport|account number|reference|identifier/i.test(field))
    return '••••••••';
  return maskSensitiveText(value, clientName);
}

function DocumentPreviewPage({ document, clientName, maskPii }: { document: CaseDocument; clientName?: string; maskPii: boolean }) {
  const display = (field: string, value: string) => (maskPii ? maskFieldValue(field, value, clientName) : value);
  const mismatch = document.findings.find((finding) => finding.kind === 'Consistency' && finding.severity === 'Warning');
  const requestedAddress = mismatch?.evidence.match(/Requested:\s*"([^"]+)"/)?.[1] ?? 'Address provided in request';
  const address = document.extractedFields.Address ?? '77 Tanjong Pagar Road, #12-03, Singapore 088465';
  const amount = document.extractedFields.Amount ?? 'SGD 4,820.00';
  const reference = document.extractedFields['Transaction reference'] ?? 'TXN-••••19';
  const isAddressProof = /proof of address/i.test(document.documentType);
  const isDispute = /dispute declaration/i.test(document.documentType);

  if (isAddressProof) {
    return (
      <article className="relative mx-auto min-h-[600px] max-w-[520px] overflow-hidden bg-white px-8 py-8 text-slate-800 shadow-sm ring-1 ring-slate-200 sm:px-10">
        <div className="pointer-events-none absolute -right-8 top-40 rotate-[-24deg] select-none text-5xl font-black tracking-widest text-slate-100">
          SAMPLE
        </div>
        <div className="flex items-start justify-between border-b-2 border-emerald-800 pb-5">
          <div className="flex items-center gap-3">
            <div className="flex h-10 w-10 items-center justify-center rounded-lg bg-emerald-800 text-lg font-bold text-white">H</div>
            <div>
              <div className="text-[10px] font-bold uppercase tracking-[0.18em] text-emerald-800">Harbourlight</div>
              <div className="text-sm font-semibold">Utilities Cooperative</div>
            </div>
          </div>
          <div className="text-right">
            <div className="text-[9px] font-bold uppercase tracking-widest text-rose-700">Fictional sample</div>
            <div className="mt-1 text-[10px] text-slate-500">CUSTOMER STATEMENT</div>
          </div>
        </div>
        <div className="mt-6 flex items-start justify-between gap-4">
          <div>
            <div className="text-[9px] font-semibold uppercase tracking-wider text-slate-400">Account holder</div>
            <div className="mt-1 text-sm font-semibold">
              {display('Name', document.extractedFields.Name ?? clientName ?? 'Wei Lin Koh')}
            </div>
          </div>
          <div className="text-right">
            <div className="text-[9px] font-semibold uppercase tracking-wider text-slate-400">Statement date</div>
            <div className="mt-1 text-xs font-medium">27 Sep 2026</div>
          </div>
        </div>
        <div className="mt-5 rounded-lg border border-slate-200 p-4">
          <div className="flex items-center justify-between">
            <div className="text-[9px] font-bold uppercase tracking-wider text-slate-400">Service address</div>
            <span className="text-[9px] font-medium text-slate-400">PREMISES ON RECORD</span>
          </div>
          <div
            className={`relative mt-2 inline-flex min-h-10 items-center px-4 py-2 text-sm font-semibold ${mismatch ? 'rounded-[48%] border-[3px] border-rose-600 -rotate-1' : ''}`}
          >
            {display('Address', address)}
            {mismatch && (
              <span className="absolute -right-2 -top-3 rotate-1 rounded bg-rose-600 px-1.5 py-0.5 text-[8px] font-bold uppercase tracking-wide text-white">
                Mismatch
              </span>
            )}
          </div>
          {mismatch && <p className="mt-2 text-[10px] text-slate-500">Requested address: {maskPii ? '••••••••' : requestedAddress}</p>}
        </div>
        <div className="mt-5 grid grid-cols-2 gap-3">
          <div className="rounded-lg bg-slate-50 p-3">
            <div className="text-[9px] font-semibold uppercase tracking-wider text-slate-400">Billing period</div>
            <div className="mt-1 text-xs font-medium">01 Sep – 30 Sep 2026</div>
          </div>
          <div className="rounded-lg bg-slate-50 p-3">
            <div className="text-[9px] font-semibold uppercase tracking-wider text-slate-400">Amount due</div>
            <div className="mt-1 text-xs font-semibold">SGD 86.40</div>
          </div>
        </div>
        <div className="mt-5 space-y-2 border-t border-slate-200 pt-4 text-[10px] text-slate-500">
          <div className="flex justify-between">
            <span>Electricity service</span>
            <span>SGD 59.80</span>
          </div>
          <div className="flex justify-between">
            <span>Water service</span>
            <span>SGD 26.60</span>
          </div>
          <div className="flex justify-between border-t border-slate-100 pt-2 font-semibold text-slate-700">
            <span>Total payable</span>
            <span>SGD 86.40</span>
          </div>
        </div>
        <div className="mt-8 flex h-9 items-end gap-[2px] opacity-60" aria-hidden="true">
          {Array.from({ length: 54 }, (_, index) => (
            <span
              key={index}
              className="bg-slate-700"
              style={{ width: index % 4 === 0 ? 3 : 1, height: `${12 + ((index * 17) % 25)}px` }}
            />
          ))}
        </div>
        <div className="mt-2 flex justify-between border-t border-slate-200 pt-2 text-[8px] text-slate-400">
          <span>Harbourlight Utilities Cooperative · Demo issuer</span>
          <span>Page 1 of 1</span>
        </div>
      </article>
    );
  }

  if (isDispute) {
    return (
      <article className="relative mx-auto min-h-[600px] max-w-[520px] overflow-hidden bg-white px-8 py-8 text-slate-800 shadow-sm ring-1 ring-slate-200 sm:px-10">
        <div className="pointer-events-none absolute -right-8 top-44 rotate-[-24deg] select-none text-5xl font-black tracking-widest text-slate-100">
          SAMPLE
        </div>
        <div className="flex items-start justify-between border-b-2 border-slate-800 pb-5">
          <div className="flex items-center gap-3">
            <div className="flex h-10 w-10 items-center justify-center rounded-full bg-slate-900 text-sm font-bold text-white">LP</div>
            <div>
              <div className="text-[10px] font-bold uppercase tracking-[0.15em]">Lantern Pay</div>
              <div className="text-sm font-semibold">Dispute Services</div>
            </div>
          </div>
          <div className="text-right">
            <div className="text-[9px] font-bold uppercase tracking-widest text-rose-700">Fictional sample</div>
            <div className="mt-1 text-[10px] text-slate-500">FORM DS-04 · CUSTOMER COPY</div>
          </div>
        </div>
        <div className="mt-6">
          <div className="text-[9px] font-bold uppercase tracking-[0.16em] text-slate-400">Card transaction review</div>
          <h3 className="mt-1 text-lg font-semibold">Dispute declaration</h3>
          <p className="mt-1 text-[10px] text-slate-500">Submitted {formatDate(document.submittedAt)} · Page 1 of 2</p>
        </div>
        <div className="mt-5 grid grid-cols-2 gap-x-4 gap-y-3 border-y border-slate-200 py-4 text-xs">
          <div>
            <div className="text-[9px] uppercase tracking-wider text-slate-400">Cardholder</div>
            <div className="mt-1 font-medium">{display('Name', clientName ?? 'Grace Ng')}</div>
          </div>
          <div>
            <div className="text-[9px] uppercase tracking-wider text-slate-400">Card number</div>
            <div className="mt-1 font-mono">•••• •••• •••• 4812</div>
          </div>
          <div>
            <div className="text-[9px] uppercase tracking-wider text-slate-400">Transaction reference</div>
            <div className="mt-1 font-mono">{display('Transaction reference', reference)}</div>
          </div>
          <div>
            <div className="text-[9px] uppercase tracking-wider text-slate-400">Transaction date</div>
            <div className="mt-1">23 Sep 2026 · 19:42</div>
          </div>
        </div>
        <div className="mt-5 rounded-lg border border-slate-200 p-4">
          <div className="flex justify-between text-xs">
            <span className="text-slate-500">Merchant</span>
            <span className="font-medium">Cedarline Market · Demo merchant</span>
          </div>
          <div className="mt-3 flex justify-between text-xs">
            <span className="text-slate-500">Dispute reason</span>
            <span className="font-medium">Transaction not authorised</span>
          </div>
          <div className="mt-4 border-t border-slate-100 pt-3">
            <div className="text-[9px] font-bold uppercase tracking-wider text-slate-400">Amount entered on declaration</div>
            <div className="relative mt-2 inline-flex rounded-[48%] border-[3px] border-rose-600 px-6 py-2.5 text-lg font-bold -rotate-1">
              {amount}
              <span className="absolute -right-2 -top-3 rotate-1 rounded bg-rose-600 px-1.5 py-0.5 text-[8px] font-bold uppercase tracking-wide text-white">
                Flagged field
              </span>
            </div>
            <p className="mt-2 text-[9px] text-rose-700">
              Review signal only. The amount differs from the merchant record; the flag does not establish which is correct.
            </p>
          </div>
        </div>
        <div className="mt-5 rounded-lg bg-slate-50 p-3 text-[10px] leading-4 text-slate-600">
          I confirm that the transaction details above are accurate to the best of my knowledge and request an investigation.
        </div>
        <div className="mt-5 flex items-end justify-between border-b border-slate-300 pb-1">
          <div className="font-serif text-lg italic text-slate-500">{maskPii ? '••••••••' : 'G. Ng'}</div>
          <div className="text-[9px] text-slate-400">Customer signature</div>
        </div>
        <div className="mt-4 flex justify-between border-t border-slate-200 pt-2 text-[8px] text-slate-400">
          <span>Lantern Pay · Fictional prototype issuer</span>
          <span>Reference {display('Transaction reference', reference)}</span>
        </div>
      </article>
    );
  }

  return (
    <article className="relative mx-auto min-h-[440px] max-w-[520px] bg-white px-10 py-12 shadow-sm ring-1 ring-slate-200">
      <div className="flex items-start justify-between border-b-2 border-slate-800 pb-4">
        <div>
          <div className="text-[10px] font-semibold uppercase tracking-[0.2em] text-slate-400">Fictional sample · Demo record</div>
          <h3 className="mt-2 text-xl font-semibold text-slate-900">{document.documentType}</h3>
          <p className="mt-1 text-xs text-slate-500">Submitted {formatDateTime(document.submittedAt)}</p>
        </div>
        <div className="rounded border border-slate-200 px-2 py-1 text-[9px] font-bold uppercase tracking-wider text-slate-500">Sample</div>
      </div>
      <div className="mt-7 rounded-lg border border-slate-200 p-4">
        <div className="mb-2 text-[10px] font-semibold uppercase tracking-wider text-slate-400">Extracted details</div>
        {Object.entries(document.extractedFields).map(([key, value]) => (
          <div key={key} className="flex justify-between gap-4 border-t border-slate-100 py-2 first:border-0">
            <span className="text-xs text-slate-500">{key}</span>
            <span className="text-right text-xs font-medium">{display(key, value)}</span>
          </div>
        ))}
      </div>
    </article>
  );
}

function DocumentCard({
  caseId,
  document,
  previousVersions = [],
  reviewLocked = false,
  maskPii = false,
  clientName,
}: {
  caseId: string;
  document: CaseDocument;
  previousVersions?: CaseDocument[];
  reviewLocked?: boolean;
  maskPii?: boolean;
  clientName?: string;
}) {
  const { recordDocumentDecision, requestReplacement, simulateReplacementReceived, retryFailedDocument } = useStore();
  const toast = useToast();
  const [notes, setNotes] = useState('');
  const [showReplacementForm, setShowReplacementForm] = useState(false);
  const [showDocument, setShowDocument] = useState(false);

  const decide = (decision: DocumentDecision) => {
    recordDocumentDecision(caseId, document.id, decision, notes);
    setNotes('');
    toast.show(`${document.documentType} marked ${decision}`);
  };

  const submitReplacementRequest = () => {
    requestReplacement(caseId, [document.id], notes);
    setNotes('');
    setShowReplacementForm(false);
    toast.show('Replacement requested; case marked Needs information');
  };

  const superseded = Boolean(document.supersededBy);
  const displayText = (value: string) => (maskPii ? maskSensitiveText(value, clientName) : value);
  const displayValue = (field: string, value: string) => (maskPii ? maskFieldValue(field, value, clientName) : value);
  const displayFileName = maskPii ? 'redacted-document.pdf' : document.fileName;

  return (
    <div>
      <Card className={clsx('p-4', superseded && 'opacity-60')}>
        <div className="flex flex-wrap items-start justify-between gap-2">
          <div>
            <div className="flex items-center gap-2 flex-wrap">
              <span className="text-sm font-semibold text-ink">{document.documentType}</span>
              <Badge tone="slate" dot={false}>
                v{document.version}
                {document.isReplacement ? ' · replacement' : ''}
              </Badge>
              <DocumentStatusBadge status={document.status} />
            </div>
            <div className="text-xs font-mono tnum text-slate-400 mt-0.5">
              {displayFileName} · submitted {formatDateTime(document.submittedAt)}
            </div>
          </div>
          <Button size="sm" variant="secondary" onClick={() => setShowDocument(true)}>
            <Eye size={13} /> View document
          </Button>
          {document.decision && (
            <Badge tone={document.decision === 'Accepted' ? 'emerald' : document.decision === 'Rejected' ? 'rose' : 'amber'} dot={false}>
              {document.decision}
            </Badge>
          )}
        </div>

        {superseded && <div className="mt-2 text-xs text-slate-500">Superseded by a later version. Preserved for audit.</div>}

        {Object.keys(document.extractedFields).length > 0 && (
          <div className="mt-3 grid grid-cols-2 md:grid-cols-3 gap-3">
            {Object.entries(document.extractedFields).map(([k, v]) => (
              <div key={k}>
                <div className="text-[11px] uppercase tracking-wider text-slate-400">{k}</div>
                <div className="text-sm text-ink mt-0.5 font-mono tnum">{displayValue(k, v)}</div>
              </div>
            ))}
          </div>
        )}

        {document.findings.length > 0 && (
          <div className="mt-3 space-y-2">
            <div className="text-xs font-medium text-slate-500">Verification findings</div>
            {document.findings.map((f) => (
              <div key={f.id} className="rounded-lg border border-slate-200 p-2.5">
                <div className="flex items-center gap-2 flex-wrap">
                  <FindingSeverityBadge severity={f.severity} />
                  <span className="text-xs font-semibold text-slate-600">{f.kind}</span>
                </div>
                <div className="mt-1 text-sm text-ink">{maskPii ? maskSensitiveText(f.message, clientName) : f.message}</div>
                <div className="mt-1 text-xs text-slate-500">
                  Evidence: {maskPii ? 'Hidden until sensitive details are revealed' : f.evidence} · Source: {f.sourceLocation}
                </div>
                {f.limitation && <div className="mt-1 text-xs text-slate-400">Limitation: {f.limitation}</div>}
              </div>
            ))}
          </div>
        )}

        {document.decisionNotes && (
          <div className="mt-3 text-xs text-slate-500">
            {document.decisionBy} recorded: “{displayText(document.decisionNotes)}” (
            {document.decisionAt ? formatDateTime(document.decisionAt) : ''})
          </div>
        )}

        {!superseded && !reviewLocked && document.status === 'Failed' && (
          <div className="mt-3 flex items-center gap-2 rounded-lg border border-[#FECDD3] bg-[#FFF1F2] px-3 py-2 text-xs text-[#E11D48]">
            <FileWarning size={14} className="shrink-0" />
            Processing failure — manual handling required.
            <Button size="sm" variant="secondary" className="ml-auto" onClick={() => retryFailedDocument(caseId, document.id)}>
              <RotateCw size={12} /> Retry processing
            </Button>
          </div>
        )}

        {!superseded && !reviewLocked && document.status === 'Needs replacement' && (
          <div className="mt-3 flex items-center justify-between gap-2 rounded-lg border border-[#FDE68A] bg-[#FFFBEB] px-3 py-2 text-xs text-[#B45309]">
            Awaiting replacement from the client.
            <Button size="sm" variant="secondary" onClick={() => simulateReplacementReceived(caseId, document.id)}>
              Simulate replacement received
            </Button>
          </div>
        )}

        {!superseded && !reviewLocked && !document.decision && !['Failed', 'Needs replacement'].includes(document.status) && (
          <div className="mt-3 border-t border-slate-100 pt-3">
            {showReplacementForm ? (
              <div className="space-y-2">
                <textarea
                  value={notes}
                  onChange={(e) => setNotes(e.target.value)}
                  placeholder="Reason for requesting a replacement"
                  className="w-full rounded-lg border border-slate-200 px-2.5 py-2 text-xs focus:outline-none focus:ring-1 focus:ring-slate-900"
                  rows={2}
                />
                <div className="flex gap-2">
                  <Button size="sm" onClick={submitReplacementRequest} disabled={!notes.trim()}>
                    Confirm request
                  </Button>
                  <Button size="sm" variant="secondary" onClick={() => setShowReplacementForm(false)}>
                    Cancel
                  </Button>
                </div>
              </div>
            ) : (
              <div className="flex flex-wrap gap-2">
                <Button size="sm" onClick={() => decide('Accepted')}>
                  Accept evidence
                </Button>
                <Button size="sm" variant="secondary" onClick={() => setShowReplacementForm(true)}>
                  Request replacement
                </Button>
                <Button size="sm" variant="danger" onClick={() => decide('Rejected')}>
                  Reject document
                </Button>
              </div>
            )}
          </div>
        )}
      </Card>
      {previousVersions.length > 0 && (
        <details className="group mt-2 overflow-hidden rounded-lg border border-slate-200 bg-slate-50">
          <summary className="flex cursor-pointer list-none items-center gap-2 px-3 py-2.5 text-xs font-medium text-slate-600 hover:bg-slate-100 [&::-webkit-details-marker]:hidden">
            <ChevronDown size={14} className="transition-transform group-open:rotate-180" />
            Superseded versions ({previousVersions.length})
            <span className="ml-auto text-[11px] font-normal text-slate-400">Click to view history</span>
          </summary>
          <div className="space-y-2 border-t border-slate-200 p-3">
            {previousVersions.map((version) => (
              <DocumentCard key={version.id} caseId={caseId} document={version} reviewLocked maskPii={maskPii} clientName={clientName} />
            ))}
          </div>
        </details>
      )}
      {showDocument && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-slate-950/50 p-4">
          <button
            type="button"
            aria-label="Close document preview"
            onClick={() => setShowDocument(false)}
            className="absolute inset-0 cursor-default"
          />
          <section
            role="dialog"
            aria-modal="true"
            aria-labelledby={`document-preview-${document.id}`}
            className="relative z-10 w-full max-w-2xl overflow-hidden rounded-lg bg-white shadow-2xl"
          >
            <header className="flex items-center justify-between border-b border-slate-200 px-5 py-4">
              <div>
                <h2 id={`document-preview-${document.id}`} className="text-sm font-semibold text-slate-900">
                  Document preview
                </h2>
                <p className="mt-0.5 text-xs text-slate-500">
                  {displayFileName} · v{document.version}
                </p>
              </div>
              <button
                type="button"
                aria-label="Close document preview"
                onClick={() => setShowDocument(false)}
                className="rounded-md p-1.5 text-slate-500 hover:bg-slate-100"
              >
                <X size={18} />
              </button>
            </header>
            <div className="max-h-[75vh] overflow-auto bg-slate-100 p-5 sm:p-8">
              <DocumentPreviewPage document={document} clientName={clientName} maskPii={maskPii} />
            </div>
          </section>
        </div>
      )}
    </div>
  );
}

export function CaseDetailPage() {
  const { caseId } = useParams<{ caseId: string }>();
  const location = useLocation();
  const {
    getCase,
    getClient,
    currentAgent,
    startReview,
    decideCase,
    recategorise,
    addCaseComment,
    recordSensitiveDataReveal,
    acknowledgeSpecialistHandoff,
  } = useStore();
  const toast = useToast();
  const [reason, setReason] = useState('');
  const [pendingDecision, setPendingDecision] = useState<'Reject' | 'Escalate' | null>(null);
  const [categoryChange, setCategoryChange] = useState<RequestCategory | null>(null);
  const [categoryReason, setCategoryReason] = useState('');
  const [initialDeposit, setInitialDeposit] = useState('0');
  const [branchId, setBranchId] = useState('SG-MAIN');
  const [newComment, setNewComment] = useState('');
  const specialistView = new URLSearchParams(location.search).get('view') === 'specialist';
  const [sensitiveDataReveal, setSensitiveDataReveal] = useState({ locationKey: location.key, visible: false });
  const showSensitiveData = sensitiveDataReveal.locationKey === location.key && sensitiveDataReveal.visible;

  const requestCase = caseId ? getCase(caseId) : undefined;

  if (!requestCase) {
    return (
      <CasePageFrame breadcrumb="Cases / Not found">
        <p className="text-sm text-slate-500">Case not found.</p>
      </CasePageFrame>
    );
  }

  const confirmDecision = () => {
    if (!pendingDecision) return;
    if (!reason.trim()) {
      toast.show('Provide a reason to continue');
      return;
    }
    decideCase(requestCase.id, pendingDecision, reason);
    toast.show(`Case ${pendingDecision.toLowerCase()}d`);
    setReason('');
    setPendingDecision(null);
  };

  const approveRequest = () => {
    const opensAccount = ['Client onboarding', 'Account application'].includes(requestCase.category);
    const accountType: AccountType = /fixed deposit/i.test(requestCase.requestDetails)
      ? 'Fixed deposit'
      : /savings/i.test(requestCase.requestDetails)
        ? 'Savings'
        : /business/i.test(requestCase.requestDetails)
          ? 'Business'
          : 'Checking';
    const deposit = Number(initialDeposit);
    if (opensAccount && (!Number.isFinite(deposit) || deposit < 0 || !branchId.trim())) {
      toast.show('Enter a valid initial deposit and branch ID');
      return;
    }
    decideCase(requestCase.id, 'Approve', '', opensAccount ? { accountType, initialDeposit: deposit, branchId } : undefined);
    toast.show(opensAccount ? 'Approved; client account opened' : 'Approved and sent for processing');
  };

  const confirmCategoryChange = () => {
    if (!categoryChange || !categoryReason.trim()) return;
    recategorise(requestCase.id, categoryChange, categoryReason.trim());
    toast.show(`Category changed to ${categoryChange}`);
    setCategoryChange(null);
    setCategoryReason('');
  };

  const activeDocuments = requestCase.documents.filter((d) => !d.supersededBy);
  const linkedClient = getClient(requestCase.clientRef);
  const maskPii = specialistView && !showSensitiveData;
  const displayPiiText = (value: string) => (maskPii ? maskSensitiveText(value, requestCase.clientName) : value);
  const displayClientRef = maskPii ? 'Client reference hidden' : requestCase.clientRef;
  const toggleSensitiveData = () => {
    if (maskPii) recordSensitiveDataReveal(requestCase.id);
    setSensitiveDataReveal({ locationKey: location.key, visible: !showSensitiveData });
  };
  const submitComment = () => {
    if (!newComment.trim()) return;
    addCaseComment(requestCase.id, newComment, specialistView ? 'Specialist' : 'Agent');
    setNewComment('');
    toast.show('Internal case note added');
  };
  const previousVersionsFor = (document: CaseDocument) => {
    const versions: CaseDocument[] = [];
    let currentId = document.id;
    while (true) {
      const previous = requestCase.documents.find((candidate) => candidate.supersededBy === currentId);
      if (!previous || versions.some((version) => version.id === previous.id)) break;
      versions.push(previous);
      currentId = previous.id;
    }
    return versions;
  };
  const hasUnreviewedWarnings = activeDocuments.some(
    (document) =>
      !document.decision && document.findings.some((finding) => finding.severity === 'Warning' || finding.severity === 'Critical'),
  );
  const hasRejectedEvidence = activeDocuments.some(
    (document) => document.status === 'Rejected' || document.decision === 'Rejected' || document.decision === 'Replacement requested',
  );
  const profileNeeded =
    ['Client onboarding', 'Account application'].includes(requestCase.category) &&
    (linkedClient?.lifecycle !== 'Active' || linkedClient.verificationStatus !== 'Approved');
  const opensAccount = ['Client onboarding', 'Account application'].includes(requestCase.category);
  const canApprove =
    requestCase.missingItems.length === 0 &&
    !activeDocuments.some((d) => ['Failed', 'Needs replacement', 'Rejected'].includes(d.status)) &&
    !hasUnreviewedWarnings &&
    !hasRejectedEvidence &&
    !profileNeeded;
  const reviewLocked = ['Escalated', 'Approved', 'Rejected', 'Completed'].includes(requestCase.status);
  const latestExecution = [...requestCase.timeline].reverse().find((event) => event.type === 'Execution');

  return (
    <CasePageFrame breadcrumb={`Cases / ${requestCase.id}`}>
      <Eyebrow>{specialistView ? 'Specialist case review' : `${requestCase.externalRequestId} · Client Request Management`}</Eyebrow>
      <div className="mt-1 flex flex-wrap items-center gap-3">
        <h1 className="text-2xl font-semibold tracking-[-0.035em] text-ink">{requestCase.id}</h1>
        <CaseStatusBadge status={requestCase.status} />
        {specialistView && <Badge tone="slate">Specialist view</Badge>}
        {specialistView && (
          <Button size="sm" variant="secondary" className="ml-auto" onClick={toggleSensitiveData}>
            {maskPii ? <Eye size={13} /> : <EyeOff size={13} />}
            {maskPii ? 'Reveal sensitive details' : 'Hide sensitive details'}
          </Button>
        )}
      </div>

      <Card className="mt-5 p-5">
        <div className="flex flex-wrap items-start justify-between gap-4">
          <div>
            <div className="text-sm font-semibold text-ink">{maskPii ? 'Client identity hidden' : requestCase.clientName}</div>
            <div className="text-xs font-mono tnum text-slate-400 mt-0.5">{displayClientRef}</div>
          </div>
          <div className="text-right">
            <div className="text-[11px] uppercase tracking-wider text-slate-400">Category</div>
            {specialistView ? (
              <div className="mt-1 text-sm text-ink">{requestCase.category}</div>
            ) : (
              <select
                value={requestCase.category}
                onChange={(e) => {
                  const nextCategory = e.target.value as RequestCategory;
                  if (nextCategory !== requestCase.category) setCategoryChange(nextCategory);
                }}
                className="mt-1 h-8 rounded-lg border border-slate-200 px-2.5 text-sm text-ink focus:outline-none focus:ring-1 focus:ring-slate-900"
              >
                {CATEGORIES.map((c) => (
                  <option key={c} value={c}>
                    {c}
                  </option>
                ))}
              </select>
            )}
          </div>
        </div>
        <div className="mt-4">
          <div className="text-[11px] uppercase tracking-wider text-slate-400">Request details</div>
          <div className="text-sm text-ink mt-1">
            {maskPii ? 'Hidden until sensitive details are revealed.' : requestCase.requestDetails}
          </div>
        </div>
        {requestCase.category === 'Client onboarding' && !specialistView && (
          <div className="mt-4 flex flex-wrap items-center justify-between gap-3 border-t border-slate-100 pt-3">
            <div>
              <div className="text-[11px] uppercase tracking-wider text-slate-400">Client profile</div>
              {linkedClient ? (
                <Link to="/app/clients" className="mt-1 inline-flex items-center gap-2 text-sm font-medium text-indigo-700 hover:underline">
                  {linkedClient.firstName} {linkedClient.lastName} · {linkedClient.clientRef}
                  <Badge tone={linkedClient.verificationStatus === 'Approved' ? 'emerald' : 'amber'}>
                    {linkedClient.verificationStatus}
                  </Badge>
                </Link>
              ) : (
                <p className="mt-1 text-sm text-slate-500">No client profile has been created for this onboarding request.</p>
              )}
            </div>
            {!linkedClient && requestCase.assignedAgent === currentAgent.id && (
              <Link to="/app/clients">
                <Button size="sm" variant="secondary">
                  Create client profile
                </Button>
              </Link>
            )}
          </div>
        )}
      </Card>

      {requestCase.checklist.length > 0 && (
        <Card className="mt-4 p-5">
          <div className="text-xs font-medium text-slate-500">Document checklist</div>
          <div className="mt-2 flex flex-wrap gap-2">
            {requestCase.checklist.map((item) => {
              const conditional = item.requirement === 'Conditional';
              const notApplicable = conditional && item.applicability === 'Not applicable';
              const unresolved = conditional && item.applicability === 'To be determined';
              const tone = item.satisfied
                ? 'bg-[#ECFDF5] text-[#047857] border-[#A7F3D0]'
                : notApplicable
                  ? 'bg-slate-50 text-slate-600 border-slate-200'
                  : unresolved
                    ? 'bg-[#FFFBEB] text-[#B45309] border-[#FDE68A]'
                    : 'bg-[#FFF1F2] text-[#E11D48] border-[#FECDD3]';
              const label = conditional
                ? `${item.documentType} · ${item.applicability ?? 'To be determined'}${item.applicability === 'Applicable' ? (item.satisfied ? ' · provided' : ' · missing') : ''}`
                : `${item.documentType} (${item.requirement})`;
              return (
                <span
                  key={item.documentType}
                  title={item.applicabilityReason ?? item.condition}
                  className={clsx('inline-flex items-center gap-1.5 rounded-full border px-2.5 py-1 text-xs', tone)}
                >
                  {item.satisfied ? (
                    <CheckCircle2 size={12} />
                  ) : notApplicable || unresolved ? (
                    <CircleHelp size={12} />
                  ) : (
                    <AlertTriangle size={12} />
                  )}
                  {label}
                </span>
              );
            })}
          </div>
          {requestCase.checklist.some((item) => item.requirement === 'Conditional' && (item.applicabilityReason || item.condition)) && (
            <div className="mt-2 space-y-1 text-xs text-slate-500">
              {requestCase.checklist
                .filter((item) => item.requirement === 'Conditional' && (item.applicabilityReason || item.condition))
                .map((item) => (
                  <p key={item.documentType}>{item.applicabilityReason ?? item.condition}</p>
                ))}
            </div>
          )}
        </Card>
      )}

      {activeDocuments.length > 0 && (
        <div className="mt-6">
          <h2 className="text-sm font-semibold text-ink mb-3">Documents & verification findings</h2>
          <div className="space-y-3">
            {activeDocuments.map((d) => (
              <DocumentCard
                key={d.id}
                caseId={requestCase.id}
                document={d}
                previousVersions={previousVersionsFor(d)}
                reviewLocked={reviewLocked || specialistView}
                maskPii={maskPii}
                clientName={requestCase.clientName}
              />
            ))}
          </div>
        </div>
      )}

      {requestCase.documents.length === 0 && (
        <Card className="mt-6 p-5 text-sm text-slate-500">No supporting documents required for this request type.</Card>
      )}

      <Card className="mt-6 p-5">
        <div className="text-xs font-medium text-slate-500">Decision & processing</div>
        {requestCase.status === 'Approved' && (
          <div className="mt-2 space-y-1">
            <Badge tone="amber">Execution pending</Badge>
            <p className="text-sm text-slate-600">
              Approved and sent to the owning service. The case will become Completed when that service confirms success.
            </p>
          </div>
        )}
        {requestCase.status === 'Completed' && (
          <div className="mt-2 space-y-1">
            <Badge tone="emerald">Completed</Badge>
            <p className="text-sm text-slate-600">
              {displayPiiText(latestExecution?.description ?? 'The approved action completed successfully.')}
            </p>
          </div>
        )}
        {requestCase.status === 'Rejected' && (
          <div className="mt-2 space-y-1">
            <Badge tone="rose">Rejected</Badge>
            <p className="text-sm text-slate-600">
              {requestCase.decisionReason ? `Reason: ${displayPiiText(requestCase.decisionReason)}` : 'The request was rejected.'}
            </p>
          </div>
        )}
        {requestCase.status === 'Escalated' && (
          <div className="mt-2 space-y-1">
            <Badge tone="rose">Sent to specialist review</Badge>
            <p className="text-sm font-medium text-slate-700">Escalated to: {requestCase.escalatedTo ?? 'Specialist Review Queue'}</p>
            <p className="text-sm text-slate-600">{displayPiiText(requestCase.decisionReason ?? 'A specialist review is required.')}</p>
          </div>
        )}
        {requestCase.status === 'New' && (
          <div className="mt-2">
            <p className="mb-3 text-sm text-slate-600">Received and waiting for an agent to begin review.</p>
            {!specialistView && (
              <Button
                size="sm"
                onClick={() => {
                  startReview(requestCase.id);
                  toast.show('Review started');
                }}
              >
                Start review
              </Button>
            )}
          </div>
        )}
        {!specialistView && ['In review', 'Needs information'].includes(requestCase.status) && (
          <div className="mt-2">
            {requestCase.status === 'Needs information' && (
              <p className="mb-3 text-sm text-amber-700">
                Waiting for:{' '}
                {requestCase.missingItems.length ? requestCase.missingItems.join(', ') : 'additional information or a replacement document'}
                . Approval is unavailable until applicable required evidence is received.
              </p>
            )}
            {pendingDecision ? (
              <div className="space-y-2">
                <textarea
                  value={reason}
                  onChange={(e) => setReason(e.target.value)}
                  placeholder={`Reason for ${pendingDecision.toLowerCase()} (required)`}
                  className="w-full rounded-lg border border-slate-200 px-2.5 py-2 text-xs focus:outline-none focus:ring-1 focus:ring-slate-900"
                  rows={2}
                />
                <div className="flex gap-2">
                  <Button size="sm" onClick={confirmDecision} disabled={!reason.trim()}>
                    Confirm {pendingDecision.toLowerCase()}
                  </Button>
                  <Button
                    size="sm"
                    variant="secondary"
                    onClick={() => {
                      setPendingDecision(null);
                      setReason('');
                    }}
                  >
                    Cancel
                  </Button>
                </div>
              </div>
            ) : (
              <div className="flex flex-wrap gap-2">
                {canApprove && (
                  <Button size="sm" onClick={approveRequest}>
                    {opensAccount ? 'Approve and open account' : 'Approve and send for processing'}
                  </Button>
                )}
                <Button size="sm" variant="secondary" onClick={() => setPendingDecision('Escalate')}>
                  <ShieldAlert size={12} /> Escalate to specialist
                </Button>
                <Button size="sm" variant="danger" onClick={() => setPendingDecision('Reject')}>
                  Reject request
                </Button>
              </div>
            )}
            {hasUnreviewedWarnings && !specialistView && (
              <p className="mt-2 text-xs text-slate-500">
                A flag is a review signal. Escalating sends this case to the specialist queue; you can also review the evidence or request
                more information.
              </p>
            )}
            {opensAccount && (
              <div className="mt-3 grid gap-3 rounded-lg border border-slate-200 bg-slate-50 p-3 sm:grid-cols-2">
                <label className="text-xs text-slate-600">
                  Account type
                  <input
                    readOnly
                    value={
                      /fixed deposit/i.test(requestCase.requestDetails)
                        ? 'Fixed deposit'
                        : /savings/i.test(requestCase.requestDetails)
                          ? 'Savings'
                          : /business/i.test(requestCase.requestDetails)
                            ? 'Business'
                            : 'Checking'
                    }
                    className="mt-1 h-8 w-full rounded-lg border border-slate-200 bg-white px-2 text-sm"
                  />
                </label>
                <label className="text-xs text-slate-600">
                  Initial deposit (SGD)
                  <input
                    type="number"
                    min="0"
                    step="0.01"
                    value={initialDeposit}
                    onChange={(event) => setInitialDeposit(event.target.value)}
                    className="mt-1 h-8 w-full rounded-lg border border-slate-200 bg-white px-2 text-sm"
                  />
                </label>
                <label className="text-xs text-slate-600 sm:col-span-2">
                  Branch ID
                  <input
                    value={branchId}
                    onChange={(event) => setBranchId(event.target.value)}
                    maxLength={40}
                    pattern="[A-Za-z0-9_-]+"
                    className="mt-1 h-8 w-full rounded-lg border border-slate-200 bg-white px-2 text-sm"
                  />
                </label>
              </div>
            )}
            {requestCase.status !== 'Needs information' && !canApprove && !pendingDecision && (
              <p className="mt-2 text-xs text-rose-600">
                {profileNeeded
                  ? 'Create or verify the client profile before approving this request.'
                  : hasRejectedEvidence
                    ? 'This document was rejected. Obtain acceptable evidence before approval.'
                    : hasUnreviewedWarnings
                      ? 'Resolve the document warning or request an updated document before approval.'
                      : 'Approval is unavailable while required evidence or document processing remains outstanding.'}
              </p>
            )}
          </div>
        )}
        {requestCase.decisionReason && !['Rejected', 'Escalated'].includes(requestCase.status) && (
          <p className="mt-2 text-xs text-slate-500">Agent notes: {displayPiiText(requestCase.decisionReason)}</p>
        )}
      </Card>

      {requestCase.specialistReviewOutcome && (
        <Card className="mt-4 border-indigo-100 bg-indigo-50/50 p-5">
          <div className="flex flex-wrap items-center gap-2">
            <h2 className="text-sm font-semibold text-indigo-950">Specialist handoff for the owning agent</h2>
            <Badge tone="amber">{requestCase.specialistReviewDisposition ?? 'Reviewed'}</Badge>
            {requestCase.specialistReviewBy && <span className="text-xs text-indigo-700">By {requestCase.specialistReviewBy}</span>}
          </div>
          <p className="mt-2 whitespace-pre-wrap text-sm leading-5 text-slate-700">{displayPiiText(requestCase.specialistReviewOutcome)}</p>
          <p className="mt-2 text-xs text-indigo-700">
            This assessment is attached to the case timeline and internal notes so the assigned agent can continue the request.
          </p>
          {!specialistView && requestCase.specialistReviewStatus === 'Acknowledged' && (
            <p className="mt-2 text-xs font-medium text-emerald-700">Owning agent reviewed this handoff.</p>
          )}
        </Card>
      )}

      <Card className="mt-4 p-5">
        <div className="flex items-center gap-2">
          <MessageSquare size={15} className="text-slate-500" />
          <h2 className="text-sm font-semibold text-slate-900">Internal case notes</h2>
          <Badge tone="slate">Shared with owning agent and specialists</Badge>
          {!specialistView && requestCase.specialistUpdatePending && <Badge tone="amber">New specialist update</Badge>}
          {!specialistView && requestCase.assignedAgent === currentAgent.id && requestCase.specialistUpdatePending && (
            <Button
              size="sm"
              variant="secondary"
              className="ml-auto"
              onClick={() => {
                acknowledgeSpecialistHandoff(requestCase.id);
                toast.show('Specialist update marked reviewed');
              }}
            >
              Mark reviewed
            </Button>
          )}
        </div>
        <div className="mt-3 space-y-2">
          {(requestCase.comments ?? []).map((comment) => (
            <article key={comment.id} className="rounded-lg border border-slate-200 bg-slate-50 p-3">
              <div className="flex flex-wrap items-center gap-2">
                <span className="text-xs font-semibold text-slate-800">{comment.author}</span>
                <Badge tone={comment.authorRole === 'Specialist' ? 'amber' : 'slate'} dot={false}>
                  {comment.authorRole}
                </Badge>
                <time className="ml-auto text-[11px] text-slate-400">{formatDateTime(comment.createdAt)}</time>
              </div>
              <p className="mt-1 whitespace-pre-wrap text-sm leading-5 text-slate-700">{displayPiiText(comment.body)}</p>
            </article>
          ))}
          {(requestCase.comments ?? []).length === 0 && (
            <p className="text-sm text-slate-400">No internal notes yet. Use a note for a durable handoff or question.</p>
          )}
        </div>
        <div className="mt-3 space-y-2 border-t border-slate-100 pt-3">
          <label htmlFor="case-comment" className="text-xs font-medium text-slate-600">
            Add a note for the case team
          </label>
          <textarea
            id="case-comment"
            value={newComment}
            onChange={(event) => setNewComment(event.target.value)}
            maxLength={2000}
            rows={3}
            placeholder={
              specialistView
                ? 'Share a finding or ask the owning agent for follow-up'
                : 'Leave a handoff or question for the specialist and case team'
            }
            className="w-full rounded-lg border border-slate-200 px-3 py-2 text-sm focus:outline-none focus:ring-1 focus:ring-slate-900"
          />
          <div className="flex items-center justify-between gap-3">
            <span className="text-[11px] text-slate-400">Internal only · recorded on the case timeline</span>
            <Button size="sm" onClick={submitComment} disabled={!newComment.trim()}>
              Add internal note
            </Button>
          </div>
        </div>
      </Card>

      <div className="mt-6">
        <h2 className="text-sm font-semibold text-ink mb-3">Case timeline</h2>
        <div className="relative pl-6">
          <div className="absolute left-[7px] top-1 bottom-1 w-px bg-slate-200" />
          <div className="space-y-3">
            {[...requestCase.timeline]
              .sort((a, b) => new Date(a.timestamp).getTime() - new Date(b.timestamp).getTime())
              .map((e) => (
                <div key={e.id} className="relative">
                  <div className="absolute -left-[22px] top-1.5 w-2.5 h-2.5 rounded-full bg-white border-2 border-slate-300" />
                  <Card className="p-3.5">
                    <div className="flex items-center gap-2 flex-wrap">
                      <Badge tone="slate" dot={false}>
                        {e.type}
                      </Badge>
                      <span className="text-xs text-slate-400 font-mono tnum ml-auto">{formatDateTime(e.timestamp)}</span>
                    </div>
                    <div className="mt-1.5 text-sm text-slate-600">{displayPiiText(e.description)}</div>
                    <div className="mt-1 text-xs text-slate-400">{e.actor}</div>
                  </Card>
                </div>
              ))}
          </div>
        </div>
      </div>

      {categoryChange && (
        <div className="fixed inset-0 z-40 flex items-center justify-center bg-slate-900/30 p-4">
          <div
            role="dialog"
            aria-modal="true"
            aria-labelledby="category-change-title"
            className="w-full max-w-md rounded-lg border border-slate-200 bg-white p-5 shadow-lg"
          >
            <h2 id="category-change-title" className="text-sm font-semibold text-ink">
              Confirm category correction
            </h2>
            <p className="mt-2 text-sm text-slate-600">
              Change <strong>{requestCase.category}</strong> to <strong>{categoryChange}</strong>? The document checklist and missing items
              will be recalculated and this correction will be recorded in the timeline.
            </p>
            <label className="mt-4 block text-xs font-medium text-slate-600" htmlFor="category-change-reason">
              Reason for correction
            </label>
            <textarea
              id="category-change-reason"
              value={categoryReason}
              onChange={(e) => setCategoryReason(e.target.value)}
              placeholder="Explain why the submitted category was incorrect"
              className="mt-1 w-full rounded-lg border border-slate-200 px-2.5 py-2 text-sm focus:outline-none focus:ring-1 focus:ring-slate-900"
              rows={3}
            />
            <div className="mt-4 flex justify-end gap-2">
              <Button
                size="sm"
                variant="secondary"
                onClick={() => {
                  setCategoryChange(null);
                  setCategoryReason('');
                }}
              >
                Cancel
              </Button>
              <Button size="sm" onClick={confirmCategoryChange} disabled={!categoryReason.trim()}>
                Confirm correction
              </Button>
            </div>
          </div>
        </div>
      )}
    </CasePageFrame>
  );
}
