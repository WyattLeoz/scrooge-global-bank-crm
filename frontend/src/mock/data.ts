import type {
  Agent,
  Client,
  ClientAccount,
  CaseDocument,
  ChecklistItem,
  Finding,
  RequestCase,
  RequestCategory,
  TimelineEvent,
} from '../types';

export const NOW = '2026-09-28T09:30:00+08:00';

export const AGENTS: Agent[] = [
  { id: 'agent-1', name: 'Priya Nair', role: 'Customer Service Agent' },
  { id: 'agent-2', name: 'Marcus Tan', role: 'Customer Service Agent' },
];

export const CURRENT_AGENT_ID = 'agent-1';

export const INITIAL_CLIENTS: Client[] = [
  {
    clientId: '92841000-0000-4000-8000-000000000001',
    clientRef: 'CLI-SG-92841',
    firstName: 'Wei Lin',
    lastName: 'Koh',
    dateOfBirth: '1989-03-12',
    gender: 'Female',
    email: 'wei.koh@example.com',
    phoneNumber: '+6591234567',
    address: '77 Tanjong Pagar Road, #12-03',
    city: 'Singapore',
    state: 'Singapore',
    country: 'Singapore',
    postalCode: '088465',
    lifecycle: 'Active',
    verificationStatus: 'Approved',
    assignedAgent: 'agent-1',
    createdAt: '2026-08-18T09:00:00+08:00',
  },
  {
    clientId: '77120000-0000-4000-8000-000000000002',
    clientRef: 'CLI-SG-77120',
    firstName: 'Rajesh',
    lastName: 'Kumar',
    dateOfBirth: '1978-07-24',
    gender: 'Male',
    email: 'rajesh.kumar@example.com',
    phoneNumber: '+6592345678',
    address: '18 Clementi Avenue 3',
    city: 'Singapore',
    state: 'Singapore',
    country: 'Singapore',
    postalCode: '120018',
    lifecycle: 'Active',
    verificationStatus: 'Approved',
    assignedAgent: 'agent-1',
    createdAt: '2026-08-22T10:30:00+08:00',
  },
  {
    clientId: '65310000-0000-4000-8000-000000000003',
    clientRef: 'CLI-SG-65310',
    firstName: 'Grace',
    lastName: 'Ng',
    dateOfBirth: '1991-11-05',
    gender: 'Female',
    email: 'grace.ng@example.com',
    phoneNumber: '+6593456789',
    address: '9 Bishan Street 11',
    city: 'Singapore',
    state: 'Singapore',
    country: 'Singapore',
    postalCode: '570009',
    lifecycle: 'Active',
    verificationStatus: 'Approved',
    assignedAgent: CURRENT_AGENT_ID,
    createdAt: '2026-07-14T13:20:00+08:00',
  },
  {
    clientId: '40218000-0000-4000-8000-000000000004',
    clientRef: 'CLI-SG-40218',
    firstName: 'Daniel',
    lastName: 'Ong',
    dateOfBirth: '1986-02-16',
    gender: 'Male',
    email: 'daniel.ong@example.com',
    phoneNumber: '+6594567890',
    address: '32 Bedok South Avenue 2',
    city: 'Singapore',
    state: 'Singapore',
    country: 'Singapore',
    postalCode: '460032',
    lifecycle: 'Active',
    verificationStatus: 'Approved',
    assignedAgent: 'agent-2',
    createdAt: '2026-06-03T11:10:00+08:00',
  },
  {
    clientId: '51309000-0000-4000-8000-000000000005',
    clientRef: 'CLI-SG-51309',
    firstName: 'Serena',
    lastName: 'Lim',
    dateOfBirth: '1994-09-22',
    gender: 'Female',
    email: 'serena.lim@example.com',
    phoneNumber: '+6595678901',
    address: '51 Jurong West Street 42',
    city: 'Singapore',
    state: 'Singapore',
    country: 'Singapore',
    postalCode: '640051',
    lifecycle: 'Active',
    verificationStatus: 'Approved',
    assignedAgent: 'agent-1',
    createdAt: '2026-09-02T15:45:00+08:00',
  },
];

export const INITIAL_ACCOUNTS: ClientAccount[] = [
  {
    accountId: 'ACCT-3001',
    clientId: INITIAL_CLIENTS[0].clientId,
    accountType: 'Checking',
    accountStatus: 'Active',
    openingDate: '2024-05-19',
    initialDeposit: 1200,
    currency: 'SGD',
    branchId: 'SG-MARINA',
  },
  {
    accountId: 'ACCT-3002',
    clientId: INITIAL_CLIENTS[1].clientId,
    accountType: 'Savings',
    accountStatus: 'Active',
    openingDate: '2023-11-06',
    initialDeposit: 500,
    currency: 'SGD',
    branchId: 'SG-CLEMENTI',
  },
  {
    accountId: 'ACCT-3003',
    clientId: INITIAL_CLIENTS[2].clientId,
    accountType: 'Checking',
    accountStatus: 'Active',
    openingDate: '2022-03-12',
    initialDeposit: 1800,
    currency: 'SGD',
    branchId: 'SG-BISHAN',
  },
  {
    accountId: 'ACCT-3004',
    clientId: INITIAL_CLIENTS[3].clientId,
    accountType: 'Savings',
    accountStatus: 'Active',
    openingDate: '2025-01-21',
    initialDeposit: 800,
    currency: 'SGD',
    branchId: 'SG-BEDOK',
  },
  {
    accountId: 'ACCT-3005',
    clientId: INITIAL_CLIENTS[4].clientId,
    accountType: 'Checking',
    accountStatus: 'Active',
    openingDate: '2024-09-04',
    initialDeposit: 950,
    currency: 'SGD',
    branchId: 'SG-JURONG',
  },
];

export const CHECKLISTS: Record<RequestCategory, Omit<ChecklistItem, 'satisfied'>[]> = {
  'Client onboarding': [
    { documentType: 'Identity document', requirement: 'Required' },
    { documentType: 'Proof of address', requirement: 'Required' },
    { documentType: 'Declarations', requirement: 'Required' },
  ],
  'Personal details change': [{ documentType: 'Proof of address or name-change document', requirement: 'Required' }],
  'Account application': [
    { documentType: 'Application form', requirement: 'Required' },
    {
      documentType: 'Account-specific evidence',
      requirement: 'Conditional',
      condition: 'Required for fixed-deposit applications or when enhanced due diligence is triggered.',
    },
  ],
  'Transaction dispute': [
    { documentType: 'Dispute declaration', requirement: 'Required' },
    { documentType: 'Receipt or merchant email', requirement: 'Optional' },
  ],
  'General enquiry': [],
};

let seq = 0;
function id(prefix: string): string {
  seq += 1;
  return `${prefix}-${String(seq).padStart(4, '0')}`;
}

function finding(f: Omit<Finding, 'id'>): Finding {
  return { ...f, id: id('FND') };
}

function doc(
  partial: Omit<CaseDocument, 'id' | 'caseId' | 'version' | 'isReplacement'> & {
    caseId: string;
    version?: number;
    isReplacement?: boolean;
  },
): CaseDocument {
  return {
    id: id('DOC'),
    version: 1,
    isReplacement: false,
    ...partial,
  };
}

function event(caseId: string, partial: Omit<TimelineEvent, 'id' | 'caseId'>): TimelineEvent {
  return { id: id('EVT'), caseId, ...partial };
}

function checklistFor(
  category: RequestCategory,
  satisfiedTypes: string[],
  conditionalStates: Record<string, { applicability: 'Applicable' | 'Not applicable'; reason: string }> = {},
): ChecklistItem[] {
  return CHECKLISTS[category].map((item) => ({
    ...item,
    satisfied: satisfiedTypes.includes(item.documentType),
    ...(item.requirement === 'Conditional' ? (conditionalStates[item.documentType] ?? { applicability: 'To be determined' as const }) : {}),
  }));
}

const cases: RequestCase[] = [];

// 1. Client onboarding — complete submission, verified, ready for approval.
{
  const caseId = 'CASE-2026-1001';
  const documents: CaseDocument[] = [
    doc({
      caseId,
      documentType: 'Identity document',
      fileName: 'amelia-tan-nric.pdf',
      submittedAt: '2026-09-28T08:42:00+08:00',
      status: 'Verified',
      extractedFields: { Name: 'Amelia Tan', 'ID Number': 'S9012345A', 'Date of Birth': '1992-04-11' },
      findings: [
        finding({
          kind: 'Completeness',
          severity: 'Info',
          message: 'All required fields extracted.',
          evidence: 'Page 1, full frame',
          sourceLocation: 'Page 1',
        }),
        finding({
          kind: 'Trusted-source match',
          severity: 'Info',
          message: 'Name and ID number match the national registry sample record.',
          evidence: 'Registry lookup S9012345A',
          sourceLocation: 'Trusted record',
        }),
      ],
    }),
    doc({
      caseId,
      documentType: 'Proof of address',
      fileName: 'amelia-tan-utility-bill.pdf',
      submittedAt: '2026-09-28T08:43:00+08:00',
      status: 'Verified',
      extractedFields: { Name: 'Amelia Tan', Address: '12 Marina View, #08-01, Singapore 018960' },
      findings: [
        finding({
          kind: 'Consistency',
          severity: 'Info',
          message: 'Address matches the address declared in the request.',
          evidence: 'Bill header',
          sourceLocation: 'Page 1',
        }),
      ],
    }),
    doc({
      caseId,
      documentType: 'Declarations',
      fileName: 'amelia-tan-declaration.pdf',
      submittedAt: '2026-09-28T08:44:00+08:00',
      status: 'Verified',
      extractedFields: { 'Signed by': 'Amelia Tan', 'Signed on': '2026-09-25' },
      findings: [
        finding({
          kind: 'Digital signature',
          severity: 'Info',
          message: 'Signature is valid and chains to a trusted certificate.',
          evidence: 'PDF signature block',
          sourceLocation: 'Page 2',
        }),
      ],
    }),
  ];
  cases.push({
    id: caseId,
    externalRequestId: 'EXT-REQ-88231',
    category: 'Client onboarding',
    clientRef: 'APP-SG-40021',
    clientName: 'Amelia Tan',
    requestDetails: 'Register as a new client — individual banking, SGD current account.',
    status: 'New',
    createdAt: '2026-09-28T08:41:00+08:00',
    updatedAt: '2026-09-28T08:50:00+08:00',
    assignedAgent: CURRENT_AGENT_ID,
    checklist: checklistFor('Client onboarding', ['Identity document', 'Proof of address', 'Declarations']),
    documents,
    missingItems: [],
    timeline: [
      event(caseId, {
        timestamp: '2026-09-28T08:41:00+08:00',
        type: 'Submission',
        description: 'External request EXT-REQ-88231 received and case created.',
        actor: 'External system',
      }),
      event(caseId, {
        timestamp: '2026-09-28T08:50:00+08:00',
        type: 'Verification',
        description: 'Extraction and verification completed for all 3 documents. No inconsistencies found. Awaiting agent review.',
        actor: 'Document Verification',
      }),
    ],
  });
}

// 2. Personal details change — address mismatch found, awaiting agent review (spec example).
{
  const caseId = 'CASE-2026-1002';
  const documents: CaseDocument[] = [
    doc({
      caseId,
      documentType: 'Proof of address or name-change document',
      fileName: 'wei-lin-address-proof.pdf',
      submittedAt: '2026-09-27T14:02:00+08:00',
      status: 'Verified',
      extractedFields: { Name: 'Wei Lin Koh', Address: '77 Tanjong Pagar Road, #12-03, Singapore 088465' },
      findings: [
        finding({
          kind: 'Consistency',
          severity: 'Warning',
          message: 'Extracted address differs from the address requested by the client.',
          evidence: 'Requested: "78 Tanjong Pagar Road, #12-03" · Document: "77 Tanjong Pagar Road, #12-03"',
          sourceLocation: 'Page 1, address block',
          limitation: 'OCR confidence is high; discrepancy is not confirmed as fraud.',
        }),
      ],
    }),
  ];
  cases.push({
    id: caseId,
    externalRequestId: 'EXT-REQ-88254',
    category: 'Personal details change',
    clientRef: 'CLI-SG-92841',
    clientName: 'Wei Lin Koh',
    requestDetails: 'Change registered address to 78 Tanjong Pagar Road, #12-03, Singapore 088465.',
    status: 'In review',
    createdAt: '2026-09-27T14:01:00+08:00',
    updatedAt: '2026-09-27T14:10:00+08:00',
    assignedAgent: CURRENT_AGENT_ID,
    checklist: checklistFor('Personal details change', ['Proof of address or name-change document']),
    documents,
    missingItems: [],
    timeline: [
      event(caseId, {
        timestamp: '2026-09-27T14:01:00+08:00',
        type: 'Submission',
        description: 'External request EXT-REQ-88254 received and case created.',
        actor: 'External system',
      }),
      event(caseId, {
        timestamp: '2026-09-27T14:10:00+08:00',
        type: 'Verification',
        description: 'Address mismatch identified between the request and the submitted document.',
        actor: 'Document Verification',
      }),
    ],
  });
}

// 3. Account application — missing required evidence, needs information.
{
  const caseId = 'CASE-2026-1003';
  const documents: CaseDocument[] = [
    doc({
      caseId,
      documentType: 'Application form',
      fileName: 'kumar-account-application.pdf',
      submittedAt: '2026-09-25T09:40:00+08:00',
      status: 'Verified',
      extractedFields: { Applicant: 'Rajesh Kumar', 'Account type': 'Fixed deposit' },
      findings: [
        finding({
          kind: 'Completeness',
          severity: 'Info',
          message: 'Form fields extracted and readable.',
          evidence: 'Page 1',
          sourceLocation: 'Page 1',
        }),
      ],
    }),
  ];
  cases.push({
    id: caseId,
    externalRequestId: 'EXT-REQ-88190',
    category: 'Account application',
    clientRef: 'CLI-SG-77120',
    clientName: 'Rajesh Kumar',
    requestDetails: 'Apply for an additional fixed deposit account.',
    status: 'Needs information',
    createdAt: '2026-09-25T09:39:00+08:00',
    updatedAt: '2026-09-25T09:50:00+08:00',
    assignedAgent: CURRENT_AGENT_ID,
    checklist: checklistFor('Account application', ['Application form'], {
      'Account-specific evidence': {
        applicability: 'Applicable',
        reason: 'Fixed-deposit applications require account-specific funding evidence under the demo policy.',
      },
    }),
    documents,
    missingItems: ['Account-specific evidence'],
    timeline: [
      event(caseId, {
        timestamp: '2026-09-25T09:39:00+08:00',
        type: 'Submission',
        description: 'External request EXT-REQ-88190 received and case created.',
        actor: 'External system',
      }),
      event(caseId, {
        timestamp: '2026-09-25T09:45:00+08:00',
        type: 'Verification',
        description: 'Application form verified; account-specific evidence not supplied.',
        actor: 'Document Verification',
      }),
      event(caseId, {
        timestamp: '2026-09-25T09:50:00+08:00',
        type: 'Follow-up requested',
        description: 'Case marked Needs information; requested account-specific evidence.',
        actor: 'Priya Nair',
      }),
      event(caseId, {
        timestamp: '2026-09-25T09:50:00+08:00',
        type: 'Notification',
        description: 'Notification event sent to the external communication system.',
        actor: 'Case Management',
      }),
    ],
  });
}

// 4. Transaction dispute — possible alteration flagged near the amount, escalated for review.
{
  const caseId = 'CASE-2026-1004';
  const documents: CaseDocument[] = [
    doc({
      caseId,
      documentType: 'Dispute declaration',
      fileName: 'ng-dispute-declaration.pdf',
      submittedAt: '2026-09-24T16:05:00+08:00',
      status: 'Verified',
      extractedFields: { 'Transaction reference': 'TXN-772019', Amount: 'SGD 4,820.00' },
      findings: [
        finding({
          kind: 'Tampering indicator',
          severity: 'Critical',
          message: 'Visual inspection detector flagged inconsistent compression artefacts around the amount field.',
          evidence: 'Region (x:412,y:220,w:180,h:40)',
          sourceLocation: 'Page 1, amount field',
          limitation: 'Detector is evaluated on a limited sample set; does not confirm tampering occurred before submission.',
        }),
      ],
      decision: undefined,
    }),
    doc({
      caseId,
      documentType: 'Receipt or merchant email',
      fileName: 'ng-merchant-email.pdf',
      submittedAt: '2026-09-24T16:06:00+08:00',
      status: 'Verified',
      extractedFields: { From: 'billing@merchant-example.com', 'Transaction reference': 'TXN-772019' },
      findings: [
        finding({
          kind: 'Consistency',
          severity: 'Info',
          message: 'Transaction reference matches the dispute declaration.',
          evidence: 'Email body',
          sourceLocation: 'Page 1',
        }),
      ],
    }),
  ];
  cases.push({
    id: caseId,
    externalRequestId: 'EXT-REQ-88112',
    category: 'Transaction dispute',
    clientRef: 'CLI-SG-65310',
    clientName: 'Grace Ng',
    requestDetails: 'Report an unauthorised transaction TXN-772019 for SGD 4,820.00.',
    status: 'Escalated',
    createdAt: '2026-09-24T16:04:00+08:00',
    updatedAt: '2026-09-24T16:30:00+08:00',
    assignedAgent: CURRENT_AGENT_ID,
    checklist: checklistFor('Transaction dispute', ['Dispute declaration', 'Receipt or merchant email']),
    documents,
    missingItems: [],
    decisionReason:
      'Escalated for specialist review after a possible alteration was flagged near the transaction amount. The finding is not proof of tampering.',
    escalatedTo: 'Specialist Review Queue',
    specialistReviewStatus: 'Queued',
    timeline: [
      event(caseId, {
        timestamp: '2026-09-24T16:04:00+08:00',
        type: 'Submission',
        description: 'External request EXT-REQ-88112 received and case created.',
        actor: 'External system',
      }),
      event(caseId, {
        timestamp: '2026-09-24T16:20:00+08:00',
        type: 'Verification',
        description: 'A possible alteration was flagged near the amount on the dispute declaration. The signal requires human review.',
        actor: 'Document Verification',
      }),
      event(caseId, {
        timestamp: '2026-09-24T16:30:00+08:00',
        type: 'Case decision',
        description: 'Case escalated to Specialist Review Queue.',
        actor: 'Priya Nair',
      }),
    ],
  });
}

// 5. General enquiry — document-free, quickly completed.
{
  const caseId = 'CASE-2026-1005';
  cases.push({
    id: caseId,
    externalRequestId: 'EXT-REQ-88301',
    category: 'General enquiry',
    clientRef: 'CLI-SG-40218',
    clientName: 'Daniel Ong',
    requestDetails: 'Request a callback to discuss fixed deposit rates.',
    status: 'Completed',
    createdAt: '2026-09-28T08:05:00+08:00',
    updatedAt: '2026-09-28T08:15:00+08:00',
    assignedAgent: 'agent-2',
    checklist: [],
    documents: [],
    missingItems: [],
    executionStatus: 'Simulated success',
    timeline: [
      event(caseId, {
        timestamp: '2026-09-28T08:05:00+08:00',
        type: 'Submission',
        description: 'External request EXT-REQ-88301 received and case created. No documents required.',
        actor: 'External system',
      }),
      event(caseId, {
        timestamp: '2026-09-28T08:10:00+08:00',
        type: 'Case decision',
        description: 'Callback scheduled; request approved.',
        actor: 'Priya Nair',
      }),
      event(caseId, {
        timestamp: '2026-09-28T08:15:00+08:00',
        type: 'Execution',
        description: 'Demo outcome: callback task recorded as successfully created. No external communication system is connected.',
        actor: 'Case Management (simulated)',
      }),
    ],
  });
}

// 6. Account application — approved, awaiting execution.
{
  const caseId = 'CASE-2026-1006';
  const documents: CaseDocument[] = [
    doc({
      caseId,
      documentType: 'Application form',
      fileName: 'lim-account-application.pdf',
      submittedAt: '2026-09-23T11:00:00+08:00',
      status: 'Verified',
      extractedFields: { Applicant: 'Serena Lim', 'Account type': 'Multi-currency savings' },
      findings: [
        finding({ kind: 'Completeness', severity: 'Info', message: 'All fields extracted.', evidence: 'Page 1', sourceLocation: 'Page 1' }),
      ],
      decision: 'Accepted',
      decisionNotes: 'Form complete and consistent with client profile.',
      decisionBy: 'Priya Nair',
      decisionAt: '2026-09-23T11:20:00+08:00',
    }),
  ];
  cases.push({
    id: caseId,
    externalRequestId: 'EXT-REQ-88070',
    category: 'Account application',
    clientRef: 'CLI-SG-51309',
    clientName: 'Serena Lim',
    requestDetails: 'Apply for a multi-currency savings account.',
    status: 'Approved',
    createdAt: '2026-09-23T10:59:00+08:00',
    updatedAt: '2026-09-23T11:20:00+08:00',
    assignedAgent: CURRENT_AGENT_ID,
    checklist: checklistFor('Account application', ['Application form'], {
      'Account-specific evidence': {
        applicability: 'Not applicable',
        reason: 'This multi-currency savings application does not trigger the additional evidence rule.',
      },
    }),
    documents,
    missingItems: [],
    executionStatus: 'Pending',
    timeline: [
      event(caseId, {
        timestamp: '2026-09-23T10:59:00+08:00',
        type: 'Submission',
        description: 'External request EXT-REQ-88070 received and case created.',
        actor: 'External system',
      }),
      event(caseId, {
        timestamp: '2026-09-23T11:15:00+08:00',
        type: 'Verification',
        description: 'Application form verified with no findings.',
        actor: 'Document Verification',
      }),
      event(caseId, {
        timestamp: '2026-09-23T11:20:00+08:00',
        type: 'Case decision',
        description: 'Request approved; awaiting execution by Account service.',
        actor: 'Priya Nair',
      }),
    ],
  });
}

export const INITIAL_CASES: RequestCase[] = cases;

export function nextSeq(prefix: string): string {
  return id(prefix);
}
