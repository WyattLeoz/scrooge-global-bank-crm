import type { ClientNoteResponse, ReminderStateResponse, TransactionResponse } from '@/api/schema';
import type {
  Account,
  AuditEvent,
  Client,
  ClientAuditRecord,
  ClientDocumentResponse,
  CrmUser,
  ImportRejection,
  ImportRun,
  ImportRunFailure,
  ImportRunFile,
} from '@/api/types';
import { maskNric, nricCheckLetter } from '@/lib/nric';
import { clientIdRecord, updateRecord } from './auditRecords';

export interface MockAccount extends Account {
  deleted: boolean;
  hasTransactionReferences: boolean;
}

export interface MockImportRun extends ImportRun {
  rejections: ImportRejection[];
}

export interface MockDb {
  users: CrmUser[];
  clients: Client[];
  accounts: MockAccount[];
  transactions: TransactionResponse[];
  audit: AuditEvent[];
  auditRecords: Record<string, ClientAuditRecord>;
  sessions: Record<string, string>;
  idempotency: Record<string, { fingerprint: string; status: number; body: unknown }>;
  promotions: Record<string, { userId: string; status: string }>;
  emailChanges: Record<string, { userId: string; email: string; code: string; expiresAt: string; status: string }>;
  /**
   * The mock's stand-in for Client Management's NRIC/FIN index: a fingerprint of each client's number,
   * deleted clients included, keyed to the client. Never returned; responses carry only `nricMasked`.
   */
  nricIndex?: Record<string, string>;
  clientDocuments?: Record<string, ClientDocumentResponse[]>;
  clientNotes?: Record<string, ClientNoteResponse[]>;
  /** Done or snoozed reminders, keyed by "clientId|key". */
  reminderStates?: Record<string, ReminderStateResponse & { agentId: string }>;
  /** The Gmail address each user has connected; absent means not connected. */
  gmail?: Record<string, string>;
  verificationTokens?: Record<string, { clientId: string; expiresAt: string; usedAt?: string }>;
  /** Each Agent's answer to a debrief prompt, keyed by "agentId|eventId|clientId". */
  meetingDebriefs?: Record<string, 'DEBRIEFED' | 'DISMISSED'>;
  /** Each AI notetaker an Agent sent, keyed by "agentId|eventId"; its live status follows from when it was sent. */
  meetingNotetakers?: Record<
    string,
    { id: string; clientId: string; sentAt: string; status: 'SENT' | 'FAILED' | 'STOPPED'; deleted?: boolean }
  >;
}

export const LEGAL_ENTITY = 'SG';

const ids = {
  root: '0b8e1c52-6a1d-4c8f-9d3e-2f7a1b4c9e01',
  alex: '1a41f0c2-3b5d-4e6f-8a9b-0c1d2e3f4a82',
  maya: '8f12a7d3-5c4b-4a2e-9f10-6d7e8a9b049e',
  wei: '5d77b2e1-9c8a-4f3b-a2d1-e0f9c8b7a34c',
  sofia: '2a90c4d5-6e7f-4a8b-9c0d-1e2f3a4b5118',
  hannah: '7e04d9c8-b7a6-4f5e-8d4c-3b2a1f0e955a',
  farid: '3c92e1f0-a9b8-4c7d-b6e5-f4d3c2b1a17e',
};

export const MOCK_USER_IDS = ids;

function iso(daysAgo: number, hour = 9, minute = 0) {
  const d = new Date();
  d.setDate(d.getDate() - daysAgo);
  d.setHours(hour, minute, 0, 0);
  if (d.getTime() > Date.now()) d.setDate(d.getDate() - 1);
  return d.toISOString();
}

function date(daysAgo: number) {
  return iso(daysAgo).slice(0, 10);
}

function uuid(seed: number) {
  const hex = (n: number, len: number) => (n >>> 0).toString(16).padStart(len, '0').slice(-len);
  const a = Math.imul(seed + 1, 2654435761);
  const b = Math.imul(seed + 7, 1597334677);
  const c = Math.imul(seed + 13, 3812015801);
  return `${hex(a, 8)}-${hex(b, 4)}-4${hex(b >>> 16, 3)}-a${hex(c, 3)}-${hex(c >>> 8, 4)}${hex(a ^ c, 8)}`;
}

const users: CrmUser[] = [
  {
    id: ids.root,
    firstName: 'Daniel',
    lastName: 'Ong',
    email: 'daniel.ong@precisionledger.sg',
    role: 'ROOT_ADMIN',
    status: 'ACTIVE',
    createdAt: iso(400),
    onboardingCompletedAt: iso(400, 10),
  },
  {
    id: ids.alex,
    firstName: 'Alex',
    lastName: 'Lee',
    email: 'alex.lee@precisionledger.sg',
    role: 'ADMIN',
    status: 'ACTIVE',
    createdAt: iso(320),
    onboardingCompletedAt: iso(319),
  },
  {
    id: ids.maya,
    firstName: 'Maya',
    lastName: 'Lim',
    email: 'maya.lim@precisionledger.sg',
    role: 'AGENT',
    status: 'ACTIVE',
    createdAt: iso(280),
    onboardingCompletedAt: iso(279),
  },
  {
    id: ids.wei,
    firstName: 'Wei Jie',
    lastName: 'Koh',
    email: 'weijie.koh@precisionledger.sg',
    role: 'AGENT',
    status: 'ACTIVE',
    createdAt: iso(150),
    onboardingCompletedAt: iso(149),
  },
  {
    id: ids.sofia,
    firstName: 'Sofia',
    lastName: 'Rahman',
    email: 'sofia.rahman@precisionledger.sg',
    role: 'AGENT',
    status: 'PENDING',
    createdAt: iso(2),
    onboardingCompletedAt: null,
  },
  {
    id: ids.hannah,
    firstName: 'Hannah',
    lastName: 'Goh',
    email: 'hannah.goh@precisionledger.sg',
    role: 'AGENT',
    status: 'DISABLED',
    createdAt: iso(210),
    onboardingCompletedAt: iso(209),
  },
  {
    id: ids.farid,
    firstName: 'Farid',
    lastName: 'Ismail',
    email: 'farid.ismail@precisionledger.sg',
    role: 'ADMIN',
    status: 'ACTIVE',
    createdAt: iso(90),
    onboardingCompletedAt: iso(89),
  },
];

const namedClients: Array<[string, string, string, 'ACTIVE' | 'INACTIVE', string]> = [
  ['Amelia', 'Tan', 'Female', 'ACTIVE', '10 Marina Boulevard, Tower 2'],
  ['Charlotte', 'Lee', 'Female', 'ACTIVE', '1 Raffles Place, #44-01'],
  ['Rahul', 'Krishnan', 'Male', 'INACTIVE', '8 Tampines Central 1'],
  ['Nadia', 'Salleh', 'Female', 'ACTIVE', '80 Robinson Road, #10-02'],
  ['Marcus', 'Tan', 'Male', 'ACTIVE', '3 Woodlands Square'],
  ['Benjamin', 'Chua', 'Male', 'INACTIVE', '21 Bukit Timah Road'],
  ['Aisha', 'Binte Omar', 'Female', 'ACTIVE', '5 Jurong East Street 32'],
  ['Kenji', 'Watanabe', 'Male', 'ACTIVE', '12 Orchard Boulevard'],
  ['Priya', 'Nair', 'Female', 'INACTIVE', '9 Serangoon Central'],
  ['Ethan', 'Wong', 'Male', 'ACTIVE', '77 Tanjong Pagar Road'],
  ['Grace', 'Lim', 'Female', 'ACTIVE', '15 Holland Village Way'],
  ['Arjun', 'Menon', 'Male', 'ACTIVE', '4 Ang Mo Kio Avenue 6'],
  ['Chloe', 'Ng', 'Non-binary', 'INACTIVE', '30 Pasir Ris Drive 1'],
  ['Hafiz', 'Rahim', 'Male', 'ACTIVE', '18 Bedok North Avenue 3'],
  ['Isabelle', 'Teo', 'Female', 'ACTIVE', '6 Sentosa Gateway'],
  ['Joshua', 'Yeo', 'Male', 'ACTIVE', '22 Clementi Avenue 2'],
  ['Mei Ling', 'Chan', 'Female', 'INACTIVE', '40 Toa Payoh Lorong 4'],
  ['Nathan', 'Lau', 'Male', 'ACTIVE', '11 Punggol Field'],
  ['Olivia', 'Sim', 'Female', 'ACTIVE', '2 Kallang Avenue'],
  ['Ravi', 'Chandran', 'Male', 'ACTIVE', '14 Yishun Ring Road'],
  ['Siti', 'Aminah', 'Female', 'INACTIVE', '27 Hougang Street 21'],
  ['Timothy', 'Ho', 'Male', 'ACTIVE', '19 Bishan Street 13'],
  ['Valerie', 'Quek', 'prefer not to say', 'ACTIVE', '33 Sengkang East Way'],
  ['William', 'Foo', 'Male', 'ACTIVE', '8 Queenstown Road'],
];

/**
 * A one-way fingerprint of a normalised NRIC/FIN for the mock's uniqueness index (cyrb53), standing in
 * for Client Management's keyed HMAC so the mock never keeps a full number either.
 */
export function nricFingerprint(nric: string, legalEntityId: string): string {
  const text = `${legalEntityId}:${nric}`;
  let h1 = 0xdeadbeef;
  let h2 = 0x41c6ce57;
  for (let i = 0; i < text.length; i++) {
    const c = text.charCodeAt(i);
    h1 = Math.imul(h1 ^ c, 2654435761);
    h2 = Math.imul(h2 ^ c, 1597334677);
  }
  h1 = Math.imul(h1 ^ (h1 >>> 16), 2246822507) ^ Math.imul(h2 ^ (h2 >>> 13), 3266489909);
  h2 = Math.imul(h2 ^ (h2 >>> 16), 2246822507) ^ Math.imul(h1 ^ (h1 >>> 13), 3266489909);
  return (4294967296 * (2097151 & h2) + (h1 >>> 0)).toString(16);
}

/** A fictional, well-formed NRIC for the i-th seeded client: S, seven distinct digits, the right check letter. */
export function seedNric(i: number): string {
  const body = `S${String(1000000 + i * 104729).slice(-7)}`;
  return `${body}${nricCheckLetter(body)}`;
}

const clients: Client[] = namedClients.map(([firstName, lastName, gender, lifecycle, address], i) => {
  const owner = i % 6 === 5 ? ids.wei : ids.maya;
  const slug = `${firstName}.${lastName}`.toLowerCase().replace(/\s+/g, '');
  return {
    clientId: uuid(100 + i),
    legalEntityId: LEGAL_ENTITY,
    owningAgentId: owner,
    firstName,
    lastName,
    dateOfBirth: `${1960 + ((i * 7) % 40)}-${String((i % 12) + 1).padStart(2, '0')}-${String((i % 27) + 1).padStart(2, '0')}`,
    gender,
    email: `${slug}@example.sg`,
    phoneNumber: `+659${String(1000000 + i * 37291).slice(-7)}`,
    address,
    city: 'Singapore',
    state: 'Singapore',
    country: 'Singapore',
    postalCode: String(18983 + i * 4127)
      .padStart(6, '0')
      .slice(-6),
    lifecycle,
    verificationStatus:
      lifecycle === 'ACTIVE'
        ? 'APPROVED'
        : firstName === 'Rahul'
          ? 'PENDING_SUBMISSION'
          : firstName === 'Benjamin'
            ? 'PROCESSING'
            : firstName === 'Chloe'
              ? 'MANUAL_REVIEW_REQUIRED'
              : 'UNVERIFIED',
    nricMasked: maskNric(seedNric(i)),
    recordVersion: lifecycle === 'ACTIVE' ? 3 : 1,
    createdAt: iso(4 + i * 3, 10, i),
    updatedAt: iso(i, 15, i),
  };
});

/** A Singapore calendar day relative to today, YYYY-MM-DD. */
function sgDay(offset: number) {
  const d = new Date();
  d.setDate(d.getDate() + offset);
  return new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Singapore', year: 'numeric', month: '2-digit', day: '2-digit' }).format(d);
}

// So the reminders on Overview have something to show whenever the demo runs: Charlotte's birthday is
// in two days and Nadia turns 55 in ten.
{
  const soon = sgDay(2);
  clients[1].dateOfBirth = `${clients[1].dateOfBirth.slice(0, 4)}${soon.slice(4)}`;
  const milestone = sgDay(10);
  clients[3].dateOfBirth = `${Number(milestone.slice(0, 4)) - 55}${milestone.slice(4)}`;
}

const accountPlan: Array<[number, string, string, number, number, boolean?]> = [
  [0, 'Savings', 'SG-CBD-01', 25000, 620],
  [0, 'Checking', 'SG-CBD-01', 80000, 620],
  [0, 'Business', 'SG-CBD-01', 150000, 572, true],
  [1, 'Checking', 'SG-CBD-01', 12000, 400],
  [1, 'Savings', 'SG-CBD-01', 5000, 380],
  [3, 'Savings', 'SG-CBD-01', 3200, 300],
  [3, 'Checking', 'SG-CBD-01', 18000, 290],
  [3, 'Savings', 'SG-CBD-01', 60000, 250],
  [3, 'Business', 'SG-CBD-01', 42000, 200],
  [4, 'Savings', 'SG-WLD-03', 1500, 120],
  [6, 'Savings', 'SG-JUR-04', 900, 80],
  [7, 'Checking', 'SG-ORC-02', 7600, 60],
];

const accounts: MockAccount[] = accountPlan.map(([clientIndex, accountType, branchId, initialDeposit, daysAgo, tx], i) => ({
  accountId: uuid(500 + i),
  clientId: clients[clientIndex].clientId,
  accountType,
  accountStatus: 'Active',
  openingDate: date(daysAgo),
  initialDeposit,
  currency: 'SGD',
  branchId,
  createdAt: iso(daysAgo, 11),
  recordVersion: 1,
  deleted: false,
  hasTransactionReferences: Boolean(tx),
}));

/** Fictional imported history, linked to existing accounts with stable identifiers. */
function seedTransactions(): TransactionResponse[] {
  return accounts.flatMap((account, accountIndex) =>
    Array.from({ length: 12 }, (_, index): TransactionResponse => {
      const occurredAt = iso(index * 2 + 1, 9 + (accountIndex % 5), index * 3);
      return {
        transactionId: uuid(10000 + accountIndex * 12 + index),
        sourceSystem: 'DEMO_CORE_BANKING',
        bankTransactionId: `DEMO-${account.accountId}-${String(index + 1).padStart(3, '0')}`,
        clientId: account.clientId,
        accountId: account.accountId,
        type: index % 6 < 3 ? 'DEPOSIT' : 'WITHDRAWAL',
        amount: Math.round((200 + (accountIndex + 1) * 43.25 + index * 118.5) * 100) / 100,
        currency: account.currency,
        occurredAt,
        status: (['COMPLETED', 'PENDING', 'FAILED'] as const)[index % 3],
        sourceUpdatedAt: new Date(Date.parse(occurredAt) + 60_000).toISOString(),
        importedAt: new Date(Date.parse(occurredAt) + 120_000).toISOString(),
      };
    }),
  );
}

function seedAudit(): AuditEvent[] {
  const events: AuditEvent[] = [];
  let n = 0;
  const push = (e: Omit<AuditEvent, 'eventId' | 'legalEntityId' | 'correlationId'>) =>
    events.push({ ...e, eventId: uuid(900 + n), correlationId: uuid(1900 + n++), legalEntityId: LEGAL_ENTITY });

  users.forEach((u, i) => {
    if (u.role === 'ROOT_ADMIN') return;
    push({
      sourceService: 'USER_MANAGEMENT',
      actorId: ids.root,
      userId: u.id,
      clientId: null,
      accountId: null,
      action: 'USER_INVITED',
      outcome: 'SUCCEEDED',
      reasonCode: null,
      occurredAt: u.createdAt,
    });
    if (u.onboardingCompletedAt)
      push({
        sourceService: 'USER_MANAGEMENT',
        actorId: u.id,
        userId: u.id,
        clientId: null,
        accountId: null,
        action: 'ONBOARDING_COMPLETED',
        outcome: 'SUCCEEDED',
        reasonCode: null,
        occurredAt: u.onboardingCompletedAt,
      });
    if (u.status === 'DISABLED')
      push({
        sourceService: 'USER_MANAGEMENT',
        actorId: ids.alex,
        userId: u.id,
        clientId: null,
        accountId: null,
        action: 'USER_DISABLED',
        outcome: 'SUCCEEDED',
        reasonCode: null,
        occurredAt: iso(12 + i),
      });
  });
  clients.forEach((c) => {
    push({
      sourceService: 'CLIENT_MANAGEMENT',
      actorId: c.owningAgentId,
      userId: null,
      clientId: c.clientId,
      accountId: null,
      action: 'CLIENT_CREATED',
      outcome: 'SUCCEEDED',
      reasonCode: null,
      occurredAt: c.createdAt,
    });
    if (c.verificationStatus === 'APPROVED')
      push({
        sourceService: 'CLIENT_MANAGEMENT',
        actorId: c.owningAgentId,
        userId: null,
        clientId: c.clientId,
        accountId: null,
        action: 'CLIENT_VERIFIED',
        outcome: 'SUCCEEDED',
        reasonCode: null,
        occurredAt: c.updatedAt,
      });
  });
  accounts.forEach((a) => {
    const owner = clients.find((c) => c.clientId === a.clientId)!.owningAgentId;
    push({
      sourceService: 'ACCOUNT_MANAGEMENT',
      actorId: owner,
      userId: null,
      clientId: a.clientId,
      accountId: a.accountId,
      action: 'ACCOUNT_CREATED',
      outcome: 'SUCCEEDED',
      reasonCode: null,
      occurredAt: a.createdAt,
    });
  });
  push({
    sourceService: 'ACCOUNT_MANAGEMENT',
    actorId: ids.maya,
    userId: null,
    clientId: clients[0].clientId,
    accountId: accounts[2].accountId,
    action: 'ACCOUNT_DELETE_REJECTED',
    outcome: 'DENIED',
    reasonCode: 'DEPENDENT_TRANSACTIONS',
    occurredAt: iso(1, 14, 2),
  });
  push({
    sourceService: 'USER_MANAGEMENT',
    actorId: ids.hannah,
    userId: ids.hannah,
    clientId: null,
    accountId: null,
    action: 'SESSION_REJECTED',
    outcome: 'DENIED',
    reasonCode: 'ACCOUNT_NOT_ACTIVE',
    occurredAt: iso(1, 9, 14),
  });
  push({
    sourceService: 'CLIENT_MANAGEMENT',
    actorId: ids.wei,
    userId: null,
    clientId: clients[0].clientId,
    accountId: null,
    action: 'CLIENT_READ',
    outcome: 'DENIED',
    reasonCode: 'NOT_OWNER',
    occurredAt: iso(0, 8, 41),
  });
  push({
    sourceService: 'CLIENT_MANAGEMENT',
    actorId: clients[0].owningAgentId,
    userId: null,
    clientId: clients[0].clientId,
    accountId: null,
    action: 'CLIENT_READ',
    outcome: 'SUCCEEDED',
    reasonCode: null,
    occurredAt: iso(0, 8, 37),
  });

  push({
    sourceService: 'LAKE_EXPORTER',
    actorId: ids.root,
    userId: null,
    clientId: null,
    accountId: null,
    action: 'LAKE_QUESTION_ASKED',
    outcome: 'SUCCEEDED',
    reasonCode: 'ANSWERED',
    occurredAt: iso(0, 9, 5),
    details: { answerId: 'lake-0', dataVersion: '2026-10-22T08:00:00Z', tables: 'cases', queries: 1, rows: 6, cached: false },
  });

  return events.sort((a, b) => b.occurredAt.localeCompare(a.occurredAt));
}

function seedAuditRecords(events: AuditEvent[]): Record<string, ClientAuditRecord> {
  const records: Record<string, ClientAuditRecord> = {};
  for (const e of events) {
    const client = clients.find((c) => c.clientId === e.clientId);
    if (e.sourceService !== 'CLIENT_MANAGEMENT' || !client || e.outcome !== 'SUCCEEDED') continue;
    if (e.action === 'CLIENT_CREATED') records[e.eventId] = clientIdRecord('CREATE', client.clientId, e.actorId, e.occurredAt);
    if (e.action === 'CLIENT_READ') records[e.eventId] = clientIdRecord('READ', client.clientId, e.actorId, e.occurredAt);
    if (e.action === 'CLIENT_DELETED') records[e.eventId] = clientIdRecord('DELETE', client.clientId, e.actorId, e.occurredAt);
    if (e.action === 'CLIENT_VERIFIED')
      records[e.eventId] = updateRecord(
        [
          { attribute: 'Verification Status', before: 'UNVERIFIED', after: 'APPROVED' },
          { attribute: 'Lifecycle', before: 'INACTIVE', after: 'ACTIVE' },
        ],
        client.clientId,
        e.actorId,
        e.occurredAt,
        null,
        'VERIFY',
      );
  }
  return records;
}

/**
 * One run per kind of bank file, newest first. The bank drops a file every 15 minutes, named for the window it covers,
 * so the names move with the clock. Read-only, so built fresh on each load rather than stored.
 */
export function seedImportRuns(): MockImportRun[] {
  const windowMs = 15 * 60_000;
  const now = Date.now();
  const at = (minutesAgo: number, seconds = 0) => new Date(now - minutesAgo * 60_000 + seconds * 1000).toISOString();
  // A file picked up minutesAgo covers the window that closed before it, e.g. transactions_2026-11-02T0900.csv.
  const fileName = (minutesAgo: number, extension = 'csv') => {
    const start = new Date(Math.floor((now - minutesAgo * 60_000) / windowMs) * windowMs - windowMs).toISOString();
    return `transactions_${start.slice(0, 13)}${start.slice(14, 16)}.${extension}`;
  };
  const sha256 = (n: number) => `${uuid(4000 + n)}${uuid(4100 + n)}`.replaceAll('-', '');
  // About 150 bytes a line, plus the header and trailer.
  const csv = (n: number, minutesAgo: number, lines: number): ImportRunFile => ({
    name: fileName(minutesAgo),
    sizeBytes: 140 + lines * 152,
    sha256: sha256(n),
    format: 'CSV_V1',
    expectedRecordCount: lines,
  });
  const failed = (
    stage: ImportRunFailure['stage'],
    category: string,
    detail: string,
    lineNumber: number | null = null,
  ): ImportRunFailure => ({ stage, category, detail, lineNumber, pageIndex: null });
  type Line = [lineNumber: number | null, transactionId: string | null, field: string | null, reason: string, detail: string];
  const run = (
    n: number,
    minutesAgo: number,
    seconds: number | null,
    status: ImportRun['status'],
    [processedCount, acceptedCount, rejectedCount]: [number, number, number],
    file: ImportRunFile | null,
    failure: ImportRunFailure | null = null,
    rejections: Line[] = [],
  ): MockImportRun => ({
    runId: uuid(3000 + n),
    sourceSystem: 'CORE-BANK',
    status,
    startedAt: at(minutesAgo),
    completedAt: seconds === null ? null : at(minutesAgo, seconds),
    processedCount,
    acceptedCount,
    rejectedCount,
    file,
    failure,
    rejections: rejections.map(([lineNumber, sourceRecordKey, fieldName, reasonCode, reasonDetail], i) => ({
      rejectionId: uuid(3100 + n * 10 + i),
      lineNumber,
      fieldName,
      sourceRecordKey,
      reasonCode,
      reasonDetail,
      occurredAt: at(minutesAgo, 1 + i),
    })),
  });

  // Line 1 is the header, so the first transaction is on line 2.
  const someRejected: Line[] = [
    [4, 'SIM-5893472-02', 'amount', 'INVALID_MONEY', 'Amount has more than 4 decimal places'],
    [9, 'SIM-5893472-07', 'account_id', 'UNKNOWN_ACCOUNT', 'No CRM account matches the account ID'],
    [15, null, null, 'MALFORMED_LINE', 'The line has 9 fields; the header has 10'],
    [22, 'SIM-5893472-20', 'occurred_at', 'INVALID_FIELD_FORMAT', 'Not an ISO 8601 UTC instant'],
    [31, 'SIM-5893472-29', 'currency', 'CURRENCY_MISMATCH', "The currency does not match the account's currency"],
    [40, 'SIM-5893472-38', 'type', 'INVALID_ENUM_VALUE', 'Type must be DEPOSIT or WITHDRAWAL'],
    [52, null, 'bank_transaction_id', 'MISSING_REQUIRED_FIELD', 'The record has no transaction ID'],
  ];
  const allRejected: Line[] = [
    [2, 'SIM-5891204-00', 'account_id', 'UNKNOWN_ACCOUNT', 'No CRM account matches the account ID'],
    [3, 'SIM-5891204-01', 'account_id', 'UNKNOWN_ACCOUNT', 'No CRM account matches the account ID'],
    [4, 'SIM-5891204-02', 'amount', 'INVALID_MONEY', 'Amount must be greater than zero'],
    [5, 'SIM-5891204-03', 'amount', 'INVALID_MONEY', 'Amount has more than 4 decimal places'],
    [6, 'SIM-5891204-04', 'client_id', 'CLIENT_ACCOUNT_MISMATCH', 'The client does not own the account'],
    [7, null, 'bank_transaction_id', 'MISSING_REQUIRED_FIELD', 'The record has no transaction ID'],
  ];
  const resent = csv(7, 107, 38);
  return [
    run(0, 2, null, 'RUNNING', [0, 0, 0], { name: fileName(2), sizeBytes: 6_524, sha256: null, format: null, expectedRecordCount: null }),
    run(1, 17, 3, 'SUCCEEDED', [42, 42, 0], csv(1, 17, 42)),
    run(2, 32, 1, 'SKIPPED', [0, 0, 0], resent, failed('VALIDATE', 'DUPLICATE_FILE', 'Identical to a file already imported')),
    run(3, 47, 5, 'PARTIALLY_SUCCESSFUL', [57, 50, 7], csv(3, 47, 57), null, someRejected),
    run(
      4,
      62,
      1,
      'FAILED',
      [0, 0, 0],
      { ...csv(4, 62, 12), sizeBytes: 1_204 },
      failed('VALIDATE', 'RECORD_COUNT_MISMATCH', 'The trailer says 12 records, but the file has 7', 9),
    ),
    run(
      5,
      77,
      1,
      'FAILED',
      [0, 0, 0],
      { name: fileName(77, 'xlsx'), sizeBytes: 18_944, sha256: sha256(5), format: 'XLSX', expectedRecordCount: null },
      failed('VALIDATE', 'UNSUPPORTED_FORMAT', 'Only CSV files are imported; this file is an Excel workbook'),
    ),
    run(
      6,
      92,
      30,
      'FAILED',
      [0, 0, 0],
      null,
      failed('FETCH', 'SOURCE_UNAVAILABLE', 'Listing the bank file bucket failed: 503 Service Unavailable'),
    ),
    run(7, 107, 4, 'SUCCEEDED', [38, 38, 0], resent),
    run(8, 122, 2, 'FAILED', [6, 0, 6], csv(8, 122, 6), null, allRejected),
    run(
      9,
      137,
      9,
      'PARTIALLY_SUCCESSFUL',
      [500, 500, 0],
      csv(9, 137, 1000),
      failed('SAVE', 'INTERNAL_FAILURE', 'DataIntegrityViolationException <- PSQLException at ImportPageProcessor.commitChunk'),
    ),
  ];
}

export function createSeed(): MockDb {
  const audit = seedAudit();
  const transactions = seedTransactions();
  return {
    users: structuredClone(users),
    clients: structuredClone(clients),
    nricIndex: Object.fromEntries(clients.map((c, i) => [nricFingerprint(seedNric(i), c.legalEntityId), c.clientId])),
    accounts: structuredClone(accounts).map((account) => ({
      ...account,
      hasTransactionReferences: transactions.some((transaction) => transaction.accountId === account.accountId),
    })),
    transactions,
    audit,
    auditRecords: seedAuditRecords(audit),
    sessions: {},
    idempotency: {},
    promotions: {},
    emailChanges: {},
    clientDocuments: {},
    clientNotes: seedNotes(),
    reminderStates: {},
    gmail: { [ids.maya]: 'maya.lim@precisionledger.sg' },
    verificationTokens: {},
  };
}

/** Amelia Tan, Maya's first client, has a few notes so the client page shows them; some carry reminders. */
function seedNotes(): Record<string, ClientNoteResponse[]> {
  const note = (
    clientId: string,
    authorId: string,
    n: number,
    body: string,
    kind: ClientNoteResponse['kind'],
    pinned: boolean,
    daysAgo: number,
    remindOn: string | null = null,
  ): ClientNoteResponse => ({
    noteId: uuid(900 + n),
    clientId,
    authorId,
    body,
    kind,
    pinned,
    remindOn,
    createdAt: iso(daysAgo, 11, n),
    updatedAt: iso(daysAgo, 11, n),
    recordVersion: 0,
  });
  const amelia = clients[0].clientId;
  const marcus = clients[4].clientId;
  const arjun = clients[11].clientId;
  return {
    [amelia]: [
      note(amelia, ids.maya, 1, 'Prefers short, friendly messages', 'PREFERENCE', true, 120),
      note(amelia, ids.maya, 2, 'Best reached after 6pm', 'PREFERENCE', true, 60),
      note(
        amelia,
        ids.maya,
        3,
        'Planning a family trip to Japan in December. Asked about the travel card’s overseas fee waiver.',
        'PERSONAL',
        false,
        47,
      ),
      note(amelia, ids.maya, 4, 'Not keen on investment products. Prefers fixed deposits.', 'PREFERENCE', false, 150),
      note(amelia, ids.maya, 5, 'Promised to send the home loan repricing comparison.', 'FOLLOW_UP', false, 9, sgDay(-2)),
    ],
    [marcus]: [note(marcus, ids.maya, 6, 'Check the new card terminal is working for his shop.', 'FOLLOW_UP', false, 12, sgDay(0))],
    [arjun]: [note(arjun, ids.wei, 7, 'Ask how the move to Punggol went.', 'PERSONAL', false, 20, sgDay(0))],
  };
}
