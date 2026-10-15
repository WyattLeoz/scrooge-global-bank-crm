import { createContext, useContext, useState, type ReactNode } from 'react';
import type {
  AccountType,
  CaseDocument,
  CaseStatus,
  ChecklistItem,
  Client,
  ClientAccount,
  ClientActivity,
  CaseComment,
  DocumentDecision,
  RequestCase,
  SpecialistDisposition,
  SubmitRequestInput,
  TimelineEvent,
} from '../types';
import { AGENTS, CHECKLISTS, CURRENT_AGENT_ID, INITIAL_ACCOUNTS, INITIAL_CASES, INITIAL_CLIENTS, NOW } from '../mock/data';

const ESCALATION_QUEUE = 'Specialist Review Queue';

let counter = 2000;
function nextId(prefix: string): string {
  counter += 1;
  return `${prefix}-${counter}`;
}

function nowIso(): string {
  return new Date().toISOString();
}

export interface SubmitResult {
  caseId: string;
  status: CaseStatus;
  duplicate: boolean;
}

export interface AccountOpeningDetails {
  accountType: AccountType;
  initialDeposit: number;
  branchId: string;
}

interface StoreValue {
  cases: RequestCase[];
  clients: Client[];
  accounts: ClientAccount[];
  clientActivities: ClientActivity[];
  agents: typeof AGENTS;
  currentAgent: (typeof AGENTS)[number];
  getCase: (id: string) => RequestCase | undefined;
  getClient: (idOrRef: string) => Client | undefined;
  getOpenCaseCount: () => number;
  startReview: (caseId: string) => void;
  submitRequest: (input: SubmitRequestInput) => SubmitResult;
  recordDocumentDecision: (caseId: string, documentId: string, decision: DocumentDecision, notes: string) => void;
  requestReplacement: (caseId: string, documentIds: string[], notes: string) => void;
  simulateReplacementReceived: (caseId: string, documentId: string) => void;
  retryFailedDocument: (caseId: string, documentId: string) => void;
  decideCase: (caseId: string, decision: 'Approve' | 'Reject' | 'Escalate', reason: string, accountDetails?: AccountOpeningDetails) => void;
  takeSpecialistReview: (caseId: string) => void;
  completeSpecialistReview: (caseId: string, disposition: SpecialistDisposition, outcome: string) => void;
  acknowledgeSpecialistHandoff: (caseId: string) => void;
  addCaseComment: (caseId: string, body: string, authorRole: CaseComment['authorRole']) => void;
  recordSensitiveDataReveal: (caseId: string) => void;
  createClient: (
    input: Omit<Client, 'clientId' | 'clientRef' | 'lifecycle' | 'verificationStatus' | 'assignedAgent' | 'createdAt'>,
  ) => Client;
  linkClientToCase: (caseId: string, client: Client) => void;
  verifyClient: (clientId: string) => void;
  createAccount: (input: Omit<ClientAccount, 'accountId' | 'accountStatus'>) => ClientAccount | undefined;
  deleteAccount: (accountId: string) => void;
  recategorise: (caseId: string, category: RequestCase['category'], reason: string) => void;
}

const StoreContext = createContext<StoreValue | null>(null);

function buildChecklist(
  category: RequestCase['category'],
  satisfiedTypes: string[],
  previousChecklist: ChecklistItem[] = [],
): ChecklistItem[] {
  return CHECKLISTS[category].map((item) => {
    const previous = previousChecklist.find((existing) => existing.documentType === item.documentType);
    return {
      ...item,
      satisfied: satisfiedTypes.includes(item.documentType),
      ...(item.requirement === 'Conditional'
        ? {
            applicability: previous?.applicability ?? 'To be determined',
            applicabilityReason: previous?.applicabilityReason,
          }
        : {}),
    };
  });
}

function getMissingItems(checklist: ChecklistItem[]): string[] {
  return checklist
    .filter(
      (item) =>
        (item.requirement === 'Required' || (item.requirement === 'Conditional' && item.applicability === 'Applicable')) && !item.satisfied,
    )
    .map((item) => item.documentType);
}

export function StoreProvider({ children }: { children: ReactNode }) {
  const [cases, setCases] = useState<RequestCase[]>(INITIAL_CASES);
  const [clients, setClients] = useState<Client[]>(INITIAL_CLIENTS);
  const [accounts, setAccounts] = useState<ClientAccount[]>(INITIAL_ACCOUNTS);
  const [clientActivities, setClientActivities] = useState<ClientActivity[]>([]);

  const getCase = (id: string) => cases.find((c) => c.id === id);
  const getClient = (idOrRef: string) =>
    clients.find(
      (client) =>
        client.assignedAgent === CURRENT_AGENT_ID &&
        client.lifecycle !== 'Deleted' &&
        (client.clientId === idOrRef || client.clientRef === idOrRef),
    );
  const getOpenCaseCount = () =>
    cases.filter((c) => c.assignedAgent === CURRENT_AGENT_ID && !['Completed', 'Rejected'].includes(c.status)).length;

  const logClientActivity = (activity: Omit<ClientActivity, 'id' | 'actor' | 'timestamp'>) => {
    setClientActivities((prev) => [
      {
        ...activity,
        id: nextId('AUDIT'),
        actor: AGENTS.find((agent) => agent.id === CURRENT_AGENT_ID)?.name ?? 'Agent',
        timestamp: nowIso(),
      },
      ...prev,
    ]);
  };

  const createClient = (
    input: Omit<Client, 'clientId' | 'clientRef' | 'lifecycle' | 'verificationStatus' | 'assignedAgent' | 'createdAt'>,
  ): Client => {
    const timestamp = nowIso();
    const client: Client = {
      ...input,
      clientId: nextId('CLT'),
      clientRef: nextId('CLI-SG'),
      lifecycle: 'Inactive',
      verificationStatus: 'Unverified',
      assignedAgent: CURRENT_AGENT_ID,
      createdAt: timestamp,
    };
    setClients((prev) => [client, ...prev]);
    logClientActivity({ clientId: client.clientId, action: 'CREATE' });
    return client;
  };

  const linkClientToCase = (caseId: string, client: Client) => {
    const requestCase = getCase(caseId);
    if (!requestCase || requestCase.assignedAgent !== CURRENT_AGENT_ID || requestCase.category !== 'Client onboarding') return;
    const timestamp = nowIso();
    setCases((prev) =>
      prev.map((item) =>
        item.id === caseId
          ? { ...item, clientRef: client.clientRef, clientName: `${client.firstName} ${client.lastName}`, updatedAt: timestamp }
          : item,
      ),
    );
    appendEvent(caseId, {
      timestamp,
      type: 'Case decision',
      description: `Client profile ${client.clientRef} created and linked to this onboarding request.`,
      actor: AGENTS.find((agent) => agent.id === CURRENT_AGENT_ID)?.name ?? 'Agent',
    });
  };

  const verifyClient = (clientId: string) => {
    const client = clients.find(
      (item) => item.clientId === clientId && item.assignedAgent === CURRENT_AGENT_ID && item.lifecycle !== 'Deleted',
    );
    if (!client) return;
    setClients((prev) =>
      prev.map((item) => (item.clientId === clientId ? { ...item, lifecycle: 'Active', verificationStatus: 'Approved' } : item)),
    );
    logClientActivity({
      clientId,
      action: 'VERIFY',
      attributeName: 'verificationStatus',
      beforeValue: client.verificationStatus,
      afterValue: 'Approved',
    });
  };

  const createAccount = (input: Omit<ClientAccount, 'accountId' | 'accountStatus'>): ClientAccount | undefined => {
    const client = clients.find(
      (item) =>
        item.clientId === input.clientId &&
        item.assignedAgent === CURRENT_AGENT_ID &&
        item.lifecycle === 'Active' &&
        item.verificationStatus === 'Approved',
    );
    if (!client) return undefined;
    const account: ClientAccount = { ...input, accountId: nextId('ACCT'), accountStatus: 'Active' };
    setAccounts((prev) => [account, ...prev]);
    logClientActivity({ clientId: client.clientId, action: 'ACCOUNT_CREATE', attributeName: 'Account ID', afterValue: account.accountId });
    return account;
  };

  const deleteAccount = (accountId: string) => {
    const account = accounts.find((item) => item.accountId === accountId);
    const client = account
      ? clients.find((item) => item.clientId === account.clientId && item.assignedAgent === CURRENT_AGENT_ID)
      : undefined;
    if (!account || !client) return;
    setAccounts((prev) => prev.filter((item) => item.accountId !== accountId));
    logClientActivity({ clientId: client.clientId, action: 'ACCOUNT_DELETE', attributeName: 'Account ID', beforeValue: accountId });
  };

  const startReview = (caseId: string) => {
    const requestCase = getCase(caseId);
    if (requestCase?.status !== 'New') return;
    const timestamp = nowIso();
    setCases((prev) => prev.map((c) => (c.id === caseId ? { ...c, status: 'In review', updatedAt: timestamp } : c)));
    appendEvent(caseId, {
      timestamp,
      type: 'Review started',
      description: 'Agent started reviewing the case.',
      actor: AGENTS.find((a) => a.id === CURRENT_AGENT_ID)?.name ?? 'Agent',
    });
  };

  const appendEvent = (caseId: string, event: Omit<TimelineEvent, 'id' | 'caseId'>) => {
    setCases((prev) =>
      prev.map((c) =>
        c.id === caseId ? { ...c, timeline: [...c.timeline, { ...event, id: nextId('EVT'), caseId }], updatedAt: event.timestamp } : c,
      ),
    );
  };

  const submitRequest = (input: SubmitRequestInput): SubmitResult => {
    const existing = cases.find((c) => c.externalRequestId === input.externalRequestId);
    if (existing) {
      return { caseId: existing.id, status: existing.status, duplicate: true };
    }
    const timestamp = nowIso();
    const caseId = nextId('CASE-2026');
    const documents: CaseDocument[] = input.documents.map((d) => ({
      id: nextId('DOC'),
      caseId,
      documentType: d.documentType,
      fileName: d.fileName,
      version: 1,
      isReplacement: false,
      submittedAt: timestamp,
      status: d.status,
      extractedFields: d.extractedFields ?? {},
      findings: (d.findings ?? []).map((f) => ({ ...f, id: nextId('FND') })),
    }));
    const satisfiedTypes = documents.filter((d) => d.status !== 'Failed').map((d) => d.documentType);
    const checklist = buildChecklist(input.category, satisfiedTypes);
    const missingItems = getMissingItems(checklist);
    const hasFailedDocs = documents.some((d) => d.status === 'Failed');
    const status: CaseStatus = input.initialStatus ?? (missingItems.length > 0 ? 'Needs information' : 'New');

    const newCase: RequestCase = {
      id: caseId,
      externalRequestId: input.externalRequestId,
      category: input.category,
      clientRef: input.clientRef,
      clientName: input.clientName,
      requestDetails: input.requestDetails,
      status,
      createdAt: timestamp,
      updatedAt: timestamp,
      assignedAgent: CURRENT_AGENT_ID,
      checklist,
      documents,
      missingItems,
      timeline: [
        {
          id: nextId('EVT'),
          caseId,
          timestamp,
          type: 'Submission',
          description: `External request ${input.externalRequestId} received and case created.`,
          actor: 'External system',
        },
        ...(documents.length > 0
          ? [
              {
                id: nextId('EVT'),
                caseId,
                timestamp,
                type: 'Processing' as const,
                description: `${documents.length} document(s) linked, stored privately, and queued for verification.`,
                actor: 'Document Management',
              },
            ]
          : []),
        ...(hasFailedDocs
          ? [
              {
                id: nextId('EVT'),
                caseId,
                timestamp,
                type: 'Verification' as const,
                description: 'One or more documents failed validity checks and require manual handling.',
                actor: 'Document Verification',
              },
            ]
          : documents.length > 0
            ? [
                {
                  id: nextId('EVT'),
                  caseId,
                  timestamp,
                  type: 'Verification' as const,
                  description: 'Extraction and verification completed for submitted documents.',
                  actor: 'Document Verification',
                },
              ]
            : []),
        ...(missingItems.length > 0
          ? [
              {
                id: nextId('EVT'),
                caseId,
                timestamp,
                type: 'Follow-up requested' as const,
                description: `Missing required item(s): ${missingItems.join(', ')}.`,
                actor: 'Case Management',
              },
              {
                id: nextId('EVT'),
                caseId,
                timestamp,
                type: 'Notification' as const,
                description: 'Notification event sent to the external communication system.',
                actor: 'Case Management',
              },
            ]
          : []),
      ],
    };
    setCases((prev) => [newCase, ...prev]);
    return { caseId, status, duplicate: false };
  };

  const recordDocumentDecision = (caseId: string, documentId: string, decision: DocumentDecision, notes: string) => {
    const timestamp = nowIso();
    setCases((prev) =>
      prev.map((c) => {
        if (c.id !== caseId) return c;
        const documents = c.documents.map((d) =>
          d.id === documentId
            ? {
                ...d,
                decision,
                decisionNotes: notes || undefined,
                decisionBy: AGENTS.find((a) => a.id === c.assignedAgent)?.name ?? c.assignedAgent,
                decisionAt: timestamp,
              }
            : d,
        );
        return { ...c, documents, updatedAt: timestamp };
      }),
    );
    const doc = getCase(caseId)?.documents.find((d) => d.id === documentId);
    appendEvent(caseId, {
      timestamp,
      type: 'Document decision',
      description: `${doc?.documentType ?? 'Document'} decision recorded: ${decision}.`,
      actor: AGENTS.find((a) => a.id === CURRENT_AGENT_ID)?.name ?? 'Agent',
    });
  };

  const requestReplacement = (caseId: string, documentIds: string[], notes: string) => {
    const timestamp = nowIso();
    setCases((prev) =>
      prev.map((c) => {
        if (c.id !== caseId) return c;
        const documents = c.documents.map((d) =>
          documentIds.includes(d.id)
            ? {
                ...d,
                status: 'Needs replacement' as const,
                decision: 'Replacement requested' as const,
                decisionNotes: notes || undefined,
                decisionBy: AGENTS.find((a) => a.id === c.assignedAgent)?.name,
                decisionAt: timestamp,
              }
            : d,
        );
        const requestedTypes = documents.filter((d) => documentIds.includes(d.id)).map((d) => d.documentType);
        const missingItems = Array.from(new Set([...c.missingItems, ...requestedTypes]));
        const checklist = c.checklist.map((item) => (requestedTypes.includes(item.documentType) ? { ...item, satisfied: false } : item));
        return { ...c, documents, checklist, status: 'Needs information' as const, missingItems, updatedAt: timestamp };
      }),
    );
    appendEvent(caseId, {
      timestamp,
      type: 'Follow-up requested',
      description: `Replacement requested for ${documentIds.length} document(s).${notes ? ` Notes: ${notes}` : ''}`,
      actor: AGENTS.find((a) => a.id === CURRENT_AGENT_ID)?.name ?? 'Agent',
    });
    appendEvent(caseId, {
      timestamp,
      type: 'Notification',
      description: 'Notification event sent to the external communication system.',
      actor: 'Case Management',
    });
  };

  const simulateReplacementReceived = (caseId: string, documentId: string) => {
    const timestamp = nowIso();
    const current = getCase(caseId);
    const original = current?.documents.find((d) => d.id === documentId);
    if (!current || !original) return;
    const requestedAddress = original.findings
      .find((finding) => finding.kind === 'Consistency' && finding.severity === 'Warning')
      ?.evidence.match(/Requested:\s*"([^"]+)"/)?.[1];
    const replacementId = nextId('DOC');
    setCases((prev) =>
      prev.map((c) => {
        if (c.id !== caseId) return c;
        const documents = c.documents.map((d) => (d.id === documentId ? { ...d, supersededBy: replacementId } : d));
        const replacement: CaseDocument = {
          id: replacementId,
          caseId,
          documentType: original.documentType,
          fileName: original.fileName.replace(/(\.[a-z0-9]+)?$/i, '-v2$1'),
          version: original.version + 1,
          isReplacement: true,
          submittedAt: timestamp,
          status: 'Verified',
          extractedFields: { ...original.extractedFields, ...(requestedAddress ? { Address: requestedAddress } : {}) },
          findings: [
            {
              id: nextId('FND'),
              kind: 'Completeness',
              severity: 'Info',
              message: 'Replacement document extracted successfully and is consistent with the request.',
              evidence: 'Page 1',
              sourceLocation: 'Page 1',
            },
          ],
        };
        const checklist = c.checklist.map((item) => (item.documentType === original.documentType ? { ...item, satisfied: true } : item));
        const updatedMissingItems = getMissingItems(checklist);
        return {
          ...c,
          documents: [...documents, replacement],
          checklist,
          missingItems: updatedMissingItems,
          status: updatedMissingItems.length > 0 ? c.status : ('In review' as const),
          updatedAt: timestamp,
        };
      }),
    );
    appendEvent(caseId, {
      timestamp,
      type: 'Replacement received',
      description: `Replacement received for ${original.documentType} (version ${original.version + 1}). Earlier evidence and decisions preserved.`,
      actor: 'Document Management',
    });
  };

  const retryFailedDocument = (caseId: string, documentId: string) => {
    const timestamp = nowIso();
    setCases((prev) =>
      prev.map((c) => {
        if (c.id !== caseId) return c;
        const documents = c.documents.map((d) =>
          d.id === documentId
            ? {
                ...d,
                status: 'Verified' as const,
                findings: [
                  ...d.findings,
                  {
                    id: nextId('FND'),
                    kind: 'Completeness' as const,
                    severity: 'Info' as const,
                    message: 'Reprocessed successfully after manual retry.',
                    evidence: 'Retry job output',
                    sourceLocation: 'Background worker',
                  },
                ],
              }
            : d,
        );
        return { ...c, documents, updatedAt: timestamp };
      }),
    );
    appendEvent(caseId, {
      timestamp,
      type: 'Processing',
      description: 'Failed document retried and processed successfully.',
      actor: 'Document Management',
    });
  };

  const decideCase = (
    caseId: string,
    decision: 'Approve' | 'Reject' | 'Escalate',
    reason: string,
    accountDetails?: AccountOpeningDetails,
  ) => {
    const timestamp = nowIso();
    const existingCase = getCase(caseId);
    let approvalOutcome: string | undefined;
    let approvalCompleted = false;
    if (decision === 'Approve' && existingCase && ['Client onboarding', 'Account application'].includes(existingCase.category)) {
      const client = clients.find(
        (item) =>
          item.clientRef === existingCase.clientRef &&
          item.assignedAgent === existingCase.assignedAgent &&
          item.lifecycle === 'Active' &&
          item.verificationStatus === 'Approved',
      );
      if (!client || !accountDetails?.branchId.trim() || accountDetails.initialDeposit < 0) return;
      const account = createAccount({
        clientId: client.clientId,
        accountType: accountDetails.accountType,
        openingDate: timestamp.slice(0, 10),
        initialDeposit: accountDetails.initialDeposit,
        currency: 'SGD',
        branchId: accountDetails.branchId.trim(),
      });
      if (!account) return;
      approvalOutcome = `${account.accountType} account ${account.accountId} created for client ${client.clientRef}.`;
      approvalCompleted = true;
    } else if (decision === 'Approve' && existingCase?.category === 'Personal details change') {
      const client = clients.find((item) => item.clientRef === existingCase.clientRef && item.assignedAgent === existingCase.assignedAgent);
      const requestedAddress = existingCase.requestDetails.match(/(?:address to|change to)\s+(.+?)(?:\.|$)/i)?.[1];
      if (client && requestedAddress) {
        const previousAddress = client.address;
        setClients((prev) => prev.map((item) => (item.clientId === client.clientId ? { ...item, address: requestedAddress } : item)));
        logClientActivity({
          clientId: client.clientId,
          action: 'UPDATE',
          attributeName: 'Address',
          beforeValue: previousAddress,
          afterValue: requestedAddress,
        });
        approvalOutcome = `Client address updated for ${client.clientRef}.`;
        approvalCompleted = true;
      }
    }
    const status: CaseStatus =
      decision === 'Approve' ? (approvalCompleted ? 'Completed' : 'Approved') : decision === 'Reject' ? 'Rejected' : 'Escalated';
    setCases((prev) =>
      prev.map((c) =>
        c.id === caseId
          ? {
              ...c,
              status,
              decisionReason: reason || undefined,
              escalatedTo: decision === 'Escalate' ? ESCALATION_QUEUE : undefined,
              specialistReviewStatus:
                decision === 'Escalate'
                  ? 'Queued'
                  : c.specialistReviewStatus === 'Returned to agent'
                    ? 'Acknowledged'
                    : c.specialistReviewStatus,
              specialistUpdatePending: false,
              specialistReviewBy: decision === 'Escalate' ? undefined : c.specialistReviewBy,
              specialistReviewOutcome: decision === 'Escalate' ? undefined : c.specialistReviewOutcome,
              specialistReviewDisposition: decision === 'Escalate' ? undefined : c.specialistReviewDisposition,
              statusBeforeEscalation: decision === 'Escalate' ? existingCase?.status : undefined,
              updatedAt: timestamp,
              executionStatus: decision === 'Approve' ? (approvalCompleted ? 'Simulated success' : 'Pending') : c.executionStatus,
            }
          : c,
      ),
    );
    appendEvent(caseId, {
      timestamp,
      type: 'Case decision',
      description:
        decision === 'Approve'
          ? (approvalOutcome ?? 'Case approved and action sent to the owning service for processing.')
          : decision === 'Escalate'
            ? `Case escalated to ${ESCALATION_QUEUE}.${reason ? ` Reason: ${reason}` : ''}`
            : `Case ${decision.toLowerCase()}d.${reason ? ` Reason: ${reason}` : ''}`,
      actor: AGENTS.find((a) => a.id === CURRENT_AGENT_ID)?.name ?? 'Agent',
    });
    if (decision === 'Approve') {
      appendEvent(caseId, {
        timestamp,
        type: 'Execution',
        description: approvalOutcome ?? 'Approved action is pending execution by the owning service.',
        actor: 'Case Management',
      });
    }
  };

  const takeSpecialistReview = (caseId: string) => {
    const requestCase = getCase(caseId);
    if (requestCase?.status !== 'Escalated' || requestCase.specialistReviewStatus === 'In review') return;
    const timestamp = nowIso();
    const reviewer = 'Alex Chen';
    setCases((prev) =>
      prev.map((c) =>
        c.id === caseId ? { ...c, specialistReviewStatus: 'In review', specialistReviewBy: reviewer, updatedAt: timestamp } : c,
      ),
    );
    appendEvent(caseId, {
      timestamp,
      type: 'Specialist review',
      description: 'Specialist review started.',
      actor: reviewer,
    });
  };

  const completeSpecialistReview = (caseId: string, disposition: SpecialistDisposition, outcome: string) => {
    const requestCase = getCase(caseId);
    if (requestCase?.status !== 'Escalated' || requestCase.specialistReviewStatus !== 'In review' || !outcome.trim()) return;
    const timestamp = nowIso();
    const returnedStatus: CaseStatus = requestCase.statusBeforeEscalation === 'Needs information' ? 'Needs information' : 'In review';
    const handoffComment: CaseComment = {
      id: nextId('COMMENT'),
      caseId,
      author: requestCase.specialistReviewBy ?? 'Specialist reviewer',
      authorRole: 'Specialist',
      body: `${disposition}: ${outcome.trim()}`,
      createdAt: timestamp,
    };
    setCases((prev) =>
      prev.map((c) =>
        c.id === caseId
          ? {
              ...c,
              status: returnedStatus,
              specialistReviewStatus: 'Returned to agent',
              specialistReviewOutcome: outcome.trim(),
              specialistReviewDisposition: disposition,
              specialistUpdatePending: true,
              comments: [...(c.comments ?? []), handoffComment],
              statusBeforeEscalation: undefined,
              updatedAt: timestamp,
            }
          : c,
      ),
    );
    appendEvent(caseId, {
      timestamp,
      type: 'Specialist review',
      description: `Specialist review returned to the owning agent. Assessment: ${disposition}. ${outcome.trim()}`,
      actor: requestCase.specialistReviewBy ?? 'Specialist reviewer',
    });
  };

  const acknowledgeSpecialistHandoff = (caseId: string) => {
    const requestCase = getCase(caseId);
    if (
      !requestCase ||
      requestCase.assignedAgent !== CURRENT_AGENT_ID ||
      (!requestCase.specialistUpdatePending && requestCase.specialistReviewStatus !== 'Returned to agent')
    )
      return;
    const timestamp = nowIso();
    setCases((prev) =>
      prev.map((item) =>
        item.id === caseId
          ? {
              ...item,
              specialistReviewStatus: item.specialistReviewStatus === 'Returned to agent' ? 'Acknowledged' : item.specialistReviewStatus,
              specialistUpdatePending: false,
              updatedAt: timestamp,
            }
          : item,
      ),
    );
    appendEvent(caseId, {
      timestamp,
      type: 'Specialist review',
      description: 'Owning agent acknowledged the specialist handoff.',
      actor: AGENTS.find((agent) => agent.id === CURRENT_AGENT_ID)?.name ?? 'Agent',
    });
  };

  const addCaseComment = (caseId: string, body: string, authorRole: CaseComment['authorRole']) => {
    const requestCase = getCase(caseId);
    if (!requestCase || !body.trim()) return;
    const timestamp = nowIso();
    const author =
      authorRole === 'Specialist'
        ? (requestCase.specialistReviewBy ?? 'Alex Chen')
        : (AGENTS.find((agent) => agent.id === requestCase.assignedAgent)?.name ?? 'Agent');
    const comment: CaseComment = { id: nextId('COMMENT'), caseId, author, authorRole, body: body.trim(), createdAt: timestamp };
    setCases((prev) =>
      prev.map((item) =>
        item.id === caseId
          ? {
              ...item,
              comments: [...(item.comments ?? []), comment],
              specialistUpdatePending: authorRole === 'Specialist' ? true : item.specialistUpdatePending,
              updatedAt: timestamp,
            }
          : item,
      ),
    );
    appendEvent(caseId, {
      timestamp,
      type: 'Internal note',
      description: `${authorRole} added an internal case note.`,
      actor: author,
    });
  };

  const recordSensitiveDataReveal = (caseId: string) => {
    if (!getCase(caseId)) return;
    appendEvent(caseId, {
      timestamp: nowIso(),
      type: 'Specialist review',
      description: 'Specialist revealed masked personal details for this review.',
      actor: 'Alex Chen',
    });
  };

  const recategorise = (caseId: string, category: RequestCase['category'], reason: string) => {
    const existingCase = getCase(caseId);
    if (!existingCase || existingCase.category === category) return;
    const timestamp = nowIso();
    setCases((prev) =>
      prev.map((c) => {
        if (c.id !== caseId) return c;
        const satisfiedTypes = c.documents.filter((d) => d.status !== 'Failed').map((d) => d.documentType);
        const checklist = buildChecklist(category, satisfiedTypes, c.checklist);
        const missingItems = getMissingItems(checklist);
        const status = missingItems.length > 0 ? 'Needs information' : c.status === 'Needs information' ? 'In review' : c.status;
        return { ...c, category, checklist, missingItems, status, updatedAt: timestamp };
      }),
    );
    appendEvent(caseId, {
      timestamp,
      type: 'Category correction',
      description: `Request category changed from ${existingCase.category} to ${category}. Reason: ${reason}`,
      actor: AGENTS.find((a) => a.id === CURRENT_AGENT_ID)?.name ?? 'Agent',
    });
  };

  const currentAgent = AGENTS.find((a) => a.id === CURRENT_AGENT_ID) ?? AGENTS[0];

  return (
    <StoreContext.Provider
      value={{
        cases,
        clients,
        accounts,
        clientActivities,
        agents: AGENTS,
        currentAgent,
        getCase,
        getClient,
        getOpenCaseCount,
        startReview,
        submitRequest,
        recordDocumentDecision,
        requestReplacement,
        simulateReplacementReceived,
        retryFailedDocument,
        decideCase,
        takeSpecialistReview,
        completeSpecialistReview,
        acknowledgeSpecialistHandoff,
        addCaseComment,
        recordSensitiveDataReveal,
        createClient,
        linkClientToCase,
        verifyClient,
        createAccount,
        deleteAccount,
        recategorise,
      }}
    >
      {children}
    </StoreContext.Provider>
  );
}

export function useStore() {
  const store = useContext(StoreContext);
  if (!store) throw new Error('StoreProvider missing');
  return store;
}

export const DEMO_NOW = NOW;

export function formatDateTime(iso: string): string {
  return new Date(iso).toLocaleString('en-SG', {
    timeZone: 'Asia/Singapore',
    day: 'numeric',
    month: 'short',
    year: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
    hour12: false,
  });
}

export function formatDate(iso: string): string {
  return new Date(iso).toLocaleDateString('en-SG', { timeZone: 'Asia/Singapore', year: 'numeric', month: 'short', day: 'numeric' });
}
