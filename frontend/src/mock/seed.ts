import type { TransactionResponse } from '@/api/schema';
import type { Account, AuditEvent, Client, ClientAuditRecord, ConnectorId, CrmUser, SourceDetail } from '@/api/types';
import { clientRecord, updateRecord } from './auditRecords';

export interface MockAccount extends Account {
  deleted: boolean;
  hasTransactionReferences: boolean;
}

export interface MockContextItem {
  id: string;
  sourceKind: string;
  sourceRef: string;
  occurredAt: string;
  content: string;
  ordinal: number;
  title: string | null;
  // Only Calendar/live-Gmail have a real deep link in production - CRM and bank sources never
  // do, so their mock fixtures stay null too, rather than fabricating a link (spec point 4).
  // The external tools' fixtures link to a real page of that product (a day view, a search, My Drive,
  // Recordings) so "Open in ..." works in the prototype, never to a made-up record id.
  sourceUrl: string | null;
  detail?: SourceDetail;
}

export interface MockMeeting {
  id: string;
  agentId: string;
  clientId: string;
  title: string;
  scheduledStart: string;
  scheduledEnd: string;
  origin: 'CRM' | 'CALENDAR';
  contextItems: MockContextItem[];
  snapshotBuiltAt: string | null;
  /** A prep workspace started without a scheduled meeting; it has no real start time to show. */
  prepOnly?: boolean;
  // Client-specific lines the brief and follow-up draw on; older saved data lacks them and gets them backfilled.
  talkingPoints?: string[];
  suggestedQuestions?: string[];
  followUp?: string;
}

export interface MockMessage {
  id: string;
  role: 'AGENT' | 'ASSISTANT';
  content: string;
  createdAt: string;
  sources: MockContextItem[];
}

/** One conversation in a client's prep. A meeting accumulates many of these, like a chat history. */
export interface MockChat {
  id: string;
  meetingId: string;
  title: string;
  createdAt: string;
  updatedAt: string;
  /** Soft delete: an archived chat leaves the history but is kept. */
  archived: boolean;
  messages: MockMessage[];
}

export const NEW_CHAT_TITLE = 'New chat';

export interface MockGeneratedDocument {
  id: string;
  meetingId: string;
  packId: string;
  kind: string;
  status: string;
  version: number;
  body: string;
  createdAt: string;
  updatedAt: string;
  edited: boolean;
  sources: MockContextItem[];
}

export interface MockConnector {
  id: ConnectorId;
  connected: boolean;
  account: string | null;
  connectedAt: string | null;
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
  copilotEvents: Array<{ action: string; actorId: string; meetingId: string; occurredAt: string; correlationId: string }>;
  meetings: MockMeeting[];
  chats: MockChat[];
  generatedDocuments: MockGeneratedDocument[];
  connectors: MockConnector[];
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
    verificationStatus: lifecycle === 'ACTIVE' ? 'APPROVED' : firstName === 'Priya' ? 'REJECTED' : 'UNVERIFIED',
    verificationFailureReason: firstName === 'Priya' ? 'NRIC_BIRTH_YEAR_MISMATCH' : null,
    nricMasked: lifecycle === 'ACTIVE' || firstName === 'Priya' ? `S****${String(100 + i * 37).slice(-3)}${'ABCDEFGHIJ'[i % 10]}` : null,
    recordVersion: lifecycle === 'ACTIVE' ? 3 : 1,
    createdAt: iso(4 + i * 3, 10, i),
    updatedAt: iso(i, 15, i),
  };
});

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

  return events.sort((a, b) => b.occurredAt.localeCompare(a.occurredAt));
}

function seedAuditRecords(events: AuditEvent[]): Record<string, ClientAuditRecord> {
  const records: Record<string, ClientAuditRecord> = {};
  for (const e of events) {
    const client = clients.find((c) => c.clientId === e.clientId);
    if (e.sourceService !== 'CLIENT_MANAGEMENT' || !client || e.outcome !== 'SUCCEEDED') continue;
    if (e.action === 'CLIENT_CREATED') records[e.eventId] = clientRecord('CREATE', client.clientId, e.actorId, e.occurredAt);
    if (e.action === 'CLIENT_VERIFIED')
      records[e.eventId] = updateRecord(
        [
          { attribute: 'Verification Status', before: 'UNVERIFIED', after: 'APPROVED' },
          { attribute: 'Lifecycle', before: 'INACTIVE', after: 'ACTIVE' },
          { attribute: 'NRIC', before: '', after: client.nricMasked ?? '' },
        ],
        client.clientId,
        e.actorId,
        e.occurredAt,
      );
  }
  return records;
}

/** `iso()` collapses a future date back to today (see its guard), so upcoming meetings need their own helper. */
function futureIso(daysAhead: number, hour: number, minute = 0) {
  const d = new Date();
  d.setDate(d.getDate() + daysAhead);
  d.setHours(hour, minute, 0, 0);
  return d.toISOString();
}

/** What the copilot knows about one client ahead of a meeting; every meeting in the seed is built from one of these. */
interface ClientPrepSpec {
  clientIndex: number;
  label: string;
  daysAhead: number;
  hour: number;
  minute?: number;
  note: string;
  docStatus: string;
  transaction: string;
  agenda: string;
  email: string;
  talkingPoints: [string, string];
  suggestedQuestions: [string, string];
  followUp: string;
}

// All six are Maya's active clients. The first is the worked example in the source spec:
// a recent large transfer plus an outstanding document.
const PREP_SPECS: ClientPrepSpec[] = [
  {
    clientIndex: 0, // Amelia Tan
    label: 'Quarterly review',
    daysAhead: 1,
    hour: 14,
    note: 'Client has been asking about increasing their investment allocation.',
    docStatus: 'Outstanding document: proof of address not yet received.',
    transaction: 'Large outbound transfer of S$15,000.00 (SGD).',
    agenda:
      'Quarterly portfolio review with Amelia Tan and Maya Lim. Location: video call. Agenda: investment allocation and outstanding documents.',
    email: 'Amelia confirmed the review meeting by email and asked which proof-of-address documents are accepted.',
    talkingPoints: ['Increasing their investment allocation', 'Getting the outstanding document submitted'],
    suggestedQuestions: [
      'Would you like to proceed with increasing your allocation this quarter?',
      'Can we help get the proof of address submitted before month end?',
    ],
    followUp: 'your request to review your investment allocation. Please provide the outstanding proof of address when convenient.',
  },
  {
    clientIndex: 1, // Charlotte Lee
    label: 'Portfolio rebalancing',
    daysAhead: 2,
    hour: 10,
    minute: 30,
    note: 'Charlotte wants to move part of her savings into a short-term fixed deposit.',
    docStatus: 'Outstanding document: signed fixed deposit application.',
    transaction: 'Salary credit of S$8,400.00 (SGD) received on the 25th for three months running.',
    agenda:
      'Portfolio rebalancing with Charlotte Lee and Maya Lim. Location: Raffles Place office. Agenda: fixed deposit options and recent deposits.',
    email: 'Charlotte asked for current fixed deposit rates and the minimum placement amount.',
    talkingPoints: ['Fixed deposit tenures and rates', 'Collecting the signed application'],
    suggestedQuestions: [
      'How much would you like to place, and for how long?',
      'Do you need the funds accessible before the deposit matures?',
    ],
    followUp: 'the fixed deposit options we discussed. Please return the signed application when convenient.',
  },
  {
    clientIndex: 3, // Nadia Salleh
    label: 'Account review',
    daysAhead: 3,
    hour: 15,
    note: 'Nadia is considering consolidating her four accounts and asked about fees.',
    docStatus: 'All required documents are on file and verified.',
    transaction: 'Transfer of S$42,000.00 (SGD) between her savings and business accounts last week.',
    agenda:
      'Account review with Nadia Salleh and Maya Lim. Location: video call. Agenda: account consolidation and business account limits.',
    email: 'Nadia asked whether closing the dormant savings account affects her business account limits.',
    talkingPoints: ['Consolidating accounts and the fee impact', 'Business account limits after closing the dormant account'],
    suggestedQuestions: ['Which accounts do you use day to day?', 'Is the business account still your main account for incoming payments?'],
    followUp: 'consolidating your accounts. I will confirm how closing the dormant account affects your business limits.',
  },
  {
    clientIndex: 4, // Marcus Tan
    label: 'Onboarding follow-up',
    daysAhead: 4,
    hour: 11,
    note: 'Marcus opened his first savings account last quarter and has not yet set up a standing order.',
    docStatus: 'Outstanding document: address verification letter for the new Woodlands address.',
    transaction: 'No large transactions in the last 30 days; one standing order enquiry.',
    agenda:
      'Onboarding follow-up with Marcus Tan and Maya Lim. Location: Woodlands branch. Agenda: standing order setup and address verification.',
    email: 'Marcus asked how to set up a recurring transfer to his savings account.',
    talkingPoints: ['Setting up a recurring transfer', 'Submitting the address verification letter'],
    suggestedQuestions: ['How much would you like to set aside each month?', 'Can you bring the address letter to the meeting?'],
    followUp: 'setting up your recurring transfer. Please send the address verification letter when you have it.',
  },
  {
    clientIndex: 6, // Aisha Binte Omar
    label: 'Goals check-in',
    daysAhead: 5,
    hour: 16,
    note: 'Aisha is saving for a property down payment and wants a realistic timeline.',
    docStatus: 'All required documents are on file and verified.',
    transaction: 'Monthly transfer of S$1,200.00 (SGD) to her savings account, six months in a row.',
    agenda:
      'Goals check-in with Aisha Binte Omar and Maya Lim. Location: video call. Agenda: property down payment plan and monthly savings.',
    email: 'Aisha shared a property listing and asked how much she could set aside each month.',
    talkingPoints: ['A realistic timeline for the down payment', 'Whether to raise the monthly transfer'],
    suggestedQuestions: ['What price range and timeline are you aiming for?', 'Would you like to automate a higher monthly transfer?'],
    followUp: 'your property savings plan. I will prepare a few timeline scenarios based on your monthly transfer.',
  },
  {
    clientIndex: 7, // Kenji Watanabe
    label: 'Annual review',
    daysAhead: 7,
    hour: 9,
    minute: 30,
    note: 'Kenji travels frequently and wants to review overseas card and transfer limits.',
    docStatus: 'Outstanding document: updated passport copy (expires in 4 months).',
    transaction: 'Two overseas card payments totalling S$3,750.00 (SGD) this month.',
    agenda:
      'Annual review with Kenji Watanabe and Maya Lim. Location: Orchard Boulevard office. Agenda: overseas limits and updated documents.',
    email: 'Kenji asked to raise his daily overseas transfer limit before a trip next month.',
    talkingPoints: ['Raising the overseas transfer limit', 'Renewing the passport copy on file'],
    suggestedQuestions: ['When do you travel, and which limits do you need raised?', 'Can you send the renewed passport once it arrives?'],
    followUp: 'your overseas limits. Please send the updated passport copy when you have it.',
  },
];

/** The parts of a client's Calendar, Gmail, Zoom and Drive sources that their previews show, keyed by client index. */
interface SourceExtras {
  eventTitle: string;
  where: string;
  emailSubject: string;
  zoom: { topic: string; note: string };
  drive: { name: string; note: string; meta: string };
}

const SOURCE_EXTRAS: Record<number, SourceExtras> = {
  0: {
    eventTitle: 'Quarterly portfolio review',
    where: 'Video call',
    emailSubject: 'Re: Quarterly review - proof of address',
    zoom: {
      topic: 'Portfolio check-in call',
      note: 'On the last call Amelia said she wants to be more growth-oriented and will decide on the allocation after the quarterly review.',
    },
    drive: {
      name: 'Amelia Tan - Investment Policy Statement.pdf',
      note: 'Signed investment policy: balanced profile, reviewed annually.',
      meta: 'PDF · 2.1 MB',
    },
  },
  1: {
    eventTitle: 'Portfolio rebalancing',
    where: 'Raffles Place office',
    emailSubject: 'Fixed deposit rates enquiry',
    zoom: {
      topic: 'Savings planning call',
      note: 'Charlotte prefers short tenures of six to twelve months and wants her salary credits to stay liquid.',
    },
    drive: {
      name: 'Charlotte Lee - FD Application (unsigned).pdf',
      note: 'Fixed deposit application form, prepared but not yet signed.',
      meta: 'PDF · 480 KB',
    },
  },
  3: {
    eventTitle: 'Account review',
    where: 'Video call',
    emailSubject: 'Closing the dormant savings account',
    zoom: {
      topic: 'Account review call',
      note: 'Nadia wants fewer accounts but must keep her business account limits unchanged.',
    },
    drive: {
      name: 'Nadia Salleh - Fee Comparison.xlsx',
      note: 'Comparison of fees across her four accounts, prepared for the review.',
      meta: 'Sheet · 38 KB',
    },
  },
  4: {
    eventTitle: 'Onboarding follow-up',
    where: 'Woodlands branch',
    emailSubject: 'Setting up a recurring transfer',
    zoom: {
      topic: 'Onboarding walkthrough',
      note: 'Marcus was walked through online banking and asked about recurring transfers.',
    },
    drive: {
      name: 'Marcus Tan - Address Change Form.pdf',
      note: 'Address change form for the new Woodlands address, awaiting the verification letter.',
      meta: 'PDF · 210 KB',
    },
  },
  6: {
    eventTitle: 'Goals check-in',
    where: 'Video call',
    emailSubject: 'Property listing and monthly savings',
    zoom: {
      topic: 'Goals planning call',
      note: 'Aisha is targeting a down payment within three years and is comfortable with a higher monthly transfer.',
    },
    drive: {
      name: 'Aisha Binte Omar - Property Savings Plan.pdf',
      note: 'Draft savings plan with three timeline scenarios.',
      meta: 'PDF · 1.4 MB',
    },
  },
  7: {
    eventTitle: 'Annual review',
    where: 'Orchard Boulevard office',
    emailSubject: 'Overseas transfer limit before my trip',
    zoom: {
      topic: 'Annual review prep call',
      note: 'Kenji travels monthly and needs higher overseas limits for his card and transfers.',
    },
    drive: {
      name: 'Kenji Watanabe - Passport Copy.pdf',
      note: 'Passport copy on file; it expires in four months.',
      meta: 'PDF · 1.1 MB',
    },
  },
};

/** "2 Oct 2026 · 2:00 PM" in Singapore time, for a source preview's date line. */
function whenText(isoValue: string) {
  const at = new Date(isoValue);
  const date = new Intl.DateTimeFormat('en-GB', { day: 'numeric', month: 'short', year: 'numeric', timeZone: 'Asia/Singapore' }).format(at);
  const time = new Intl.DateTimeFormat('en-US', { hour: 'numeric', minute: '2-digit', hour12: true, timeZone: 'Asia/Singapore' }).format(
    at,
  );
  return `${date} · ${time}`;
}

/** A real Google Calendar page: the day view for the event's date. */
function calendarDayUrl(isoValue: string) {
  const ymd = new Intl.DateTimeFormat('en-CA', { year: 'numeric', month: '2-digit', day: '2-digit', timeZone: 'Asia/Singapore' }).format(
    new Date(isoValue),
  );
  const [year, month, day] = ymd.split('-').map(Number);
  return `https://calendar.google.com/calendar/u/0/r/day/${year}/${month}/${day}`;
}

function seedMeetings(): MockMeeting[] {
  return PREP_SPECS.map((spec, n) => {
    const client = clients[spec.clientIndex];
    const extras = SOURCE_EXTRAS[spec.clientIndex];
    const name = `${client.firstName} ${client.lastName}`;
    const minute = spec.minute ?? 0;
    const start = futureIso(spec.daysAhead, spec.hour, minute);
    const mailAt = iso(1 + (n % 3));
    const zoomAt = iso(3 + n);
    const driveAt = iso(2 + (n % 3));
    // CRM notes and transaction summaries have no page of their own, so no sourceUrl (see MockContextItem).
    const item = (
      k: number,
      sourceKind: string,
      sourceRef: string,
      occurredAt: string,
      content: string,
      title: string,
      more: { sourceUrl?: string; detail?: SourceDetail } = {},
    ): MockContextItem => ({
      id: uuid(710 + n * 10 + k),
      sourceKind,
      sourceRef,
      occurredAt,
      content,
      ordinal: k,
      title,
      sourceUrl: more.sourceUrl ?? null,
      ...(more.detail ? { detail: more.detail } : {}),
    });
    return {
      id: uuid(700 + n),
      agentId: ids.maya,
      clientId: client.clientId,
      title: `${spec.label} - ${client.firstName} ${client.lastName}`,
      scheduledStart: start,
      scheduledEnd: futureIso(spec.daysAhead, spec.hour + 1, minute),
      origin: 'CRM',
      snapshotBuiltAt: null,
      talkingPoints: spec.talkingPoints,
      suggestedQuestions: spec.suggestedQuestions,
      followUp: spec.followUp,
      contextItems: [
        item(0, 'CRM_NOTE', 'note-1', iso(2 + n), spec.note, 'CRM note'),
        item(1, 'CRM_DOCUMENT_STATUS', 'doc-1', iso(1 + (n % 2)), spec.docStatus, 'Document status'),
        item(2, 'BANK_TRANSACTION_SUMMARY', 'tx-1', iso(1 + n), spec.transaction, 'Bank transaction'),
        item(3, 'CALENDAR_EVENT', 'evt-1', start, spec.agenda, 'Calendar event', {
          sourceUrl: calendarDayUrl(start),
          detail: { heading: extras.eventTitle, subheading: `${name} and Maya Lim`, when: whenText(start), where: extras.where },
        }),
        item(4, 'GMAIL_THREAD', 'mail-1', mailAt, spec.email, 'Client email', {
          sourceUrl: `https://mail.google.com/mail/u/0/#search/${encodeURIComponent(client.email)}`,
          detail: { heading: extras.emailSubject, subheading: `From ${name}`, when: whenText(mailAt) },
        }),
        item(5, 'ZOOM_MEETING_NOTE', 'zoom-1', zoomAt, extras.zoom.note, 'Zoom meeting notes', {
          sourceUrl: 'https://zoom.us/recording',
          detail: {
            heading: extras.zoom.topic,
            subheading: 'Hosted by Maya Lim',
            when: whenText(zoomAt),
            where: 'Cloud recording · 42 min',
          },
        }),
        item(6, 'DRIVE_DOCUMENT', 'drive-1', driveAt, extras.drive.note, 'Drive document', {
          sourceUrl: 'https://drive.google.com/drive/my-drive',
          detail: {
            heading: extras.drive.name,
            subheading: 'Owned by Maya Lim',
            when: `Edited ${whenText(driveAt)}`,
            where: extras.drive.meta,
          },
        }),
      ],
    };
  });
}

/** Zoom starts unconnected so both states are visible; Drive starts connected because saving to Google Docs needs it. */
export function seedConnectors(): MockConnector[] {
  const account = 'maya.lim@precisionledger.sg';
  return [
    { id: 'gmail', connected: true, account, connectedAt: iso(21) },
    { id: 'calendar', connected: true, account, connectedAt: iso(21) },
    { id: 'zoom', connected: false, account: null, connectedAt: null },
    { id: 'drive', connected: true, account, connectedAt: iso(14) },
  ];
}

const MINUTE = 60_000;
const DAY = 24 * 60 * MINUTE;

function startOfToday() {
  const d = new Date();
  d.setHours(0, 0, 0, 0);
  return d.getTime();
}

/**
 * Earlier chats for two clients, spread over several days, so the history rail shows every group
 * (Today, Yesterday, Previous 7 days, Older) and one chat is long enough to need paging.
 */
export function seedChats(meetings: MockMeeting[]): MockChat[] {
  const [amelia, charlotte] = meetings;
  const item = (meeting: MockMeeting, kind: string) => meeting.contextItems.find((i) => i.sourceKind === kind) as MockContextItem;
  const message = (id: number, role: MockMessage['role'], content: string, at: number, sources: MockContextItem[] = []): MockMessage => ({
    id: uuid(id),
    role,
    content,
    createdAt: new Date(at).toISOString(),
    sources,
  });
  const chat = (n: number, meeting: MockMeeting, title: string, messages: MockMessage[]): MockChat => ({
    id: uuid(900 + n),
    meetingId: meeting.id,
    title,
    createdAt: messages[0].createdAt,
    updatedAt: messages[messages.length - 1].createdAt,
    archived: false,
    messages,
  });

  const [aNote, aDoc, aTx, aMail] = [
    item(amelia, 'CRM_NOTE'),
    item(amelia, 'CRM_DOCUMENT_STATUS'),
    item(amelia, 'BANK_TRANSACTION_SUMMARY'),
    item(amelia, 'GMAIL_THREAD'),
  ];
  const now = Date.now();
  const yesterday = startOfToday() - 4 * 60 * MINUTE; // yesterday 8pm, so it always groups as Yesterday

  const ameliaToday = chat(0, amelia, 'Quarterly review prep', [
    message(2000, 'AGENT', 'What should I know before this meeting?', now - 52 * MINUTE),
    message(2001, 'ASSISTANT', `Here's what's on file: ${aNote.content} ${aDoc.content} ${aTx.content}`, now - 51 * MINUTE, [
      aNote,
      aDoc,
      aTx,
    ]),
    message(2002, 'AGENT', 'Has she said anything in her latest email?', now - 47 * MINUTE),
    message(2003, 'ASSISTANT', `${aMail.content} Worth confirming which documents you will accept before the meeting.`, now - 46 * MINUTE, [
      aMail,
    ]),
  ]);
  const ameliaYesterday = chat(1, amelia, 'Proof of address options', [
    message(2200, 'AGENT', 'Which proof-of-address documents can I accept from her?', yesterday),
    message(
      2201,
      'ASSISTANT',
      'The outstanding item on her file is proof of address, and Amelia asked about the same thing by email. A recent utility bill or bank statement addressed to her is the usual option to offer.',
      yesterday + MINUTE,
      [aDoc, aMail],
    ),
  ]);
  const ameliaOlder = chat(2, amelia, 'S$15,000 transfer', [
    message(2400, 'AGENT', 'Anything unusual about her recent transfer?', now - 9 * DAY),
    message(
      2401,
      'ASSISTANT',
      `${aTx.content} The CRM has no note explaining the purpose, so it is worth asking her directly.`,
      now - 9 * DAY + MINUTE,
      [aTx, aNote],
    ),
    message(2402, 'AGENT', 'Does that affect her allocation request?', now - 9 * DAY + 4 * MINUTE),
    message(
      2403,
      'ASSISTANT',
      `Possibly. ${aNote.content} A large outflow may change how much she can commit this quarter, so confirm her available balance first.`,
      now - 9 * DAY + 5 * MINUTE,
      [aNote, aTx],
    ),
  ]);

  const [cNote, cDoc, cTx, cEvent, cMail] = [
    item(charlotte, 'CRM_NOTE'),
    item(charlotte, 'CRM_DOCUMENT_STATUS'),
    item(charlotte, 'BANK_TRANSACTION_SUMMARY'),
    item(charlotte, 'CALENDAR_EVENT'),
    item(charlotte, 'GMAIL_THREAD'),
  ];
  const charlotteToday = chat(3, charlotte, 'Fixed deposit options', [
    message(2600, 'AGENT', 'What has Charlotte said about fixed deposits?', now - 120 * MINUTE),
    message(2601, 'ASSISTANT', `${cMail.content} ${cNote.content}`, now - 119 * MINUTE, [cMail, cNote]),
  ]);

  // A long-running chat: the copilot keeps answering from the same client context across days of questions.
  const pairs: Array<[string, string, MockContextItem[]]> = [
    ['Give me a quick overview of Charlotte.', `${cNote.content} ${cDoc.content}`, [cNote, cDoc]],
    ['What has she asked about by email?', cMail.content, [cMail]],
    ['Summarise her recent deposits.', cTx.content, [cTx]],
    ['Is anything outstanding on her file?', cDoc.content, [cDoc]],
    ['What is on the agenda for our meeting?', cEvent.content, [cEvent]],
    [
      'How should I open the conversation?',
      `Start with her email: ${cMail.content} Then move to the agenda: ${cEvent.content}`,
      [cMail, cEvent],
    ],
    [
      'What questions should I ask her?',
      'Ask how much she would like to place, for how long, and whether she needs access to the funds before it matures.',
      [cNote],
    ],
    ['Does anything need a check before we proceed?', `${cDoc.content} Nothing else on her file needs review before the meeting.`, [cDoc]],
    [
      'Draft a short talking point on deposits.',
      `Her recent income has been steady. ${cTx.content} That is a good basis to discuss a short-term placement.`,
      [cTx, cNote],
    ],
    [
      'What should I follow up after the meeting?',
      'Send the fixed deposit options she asked for, and collect the signed application if it is still outstanding.',
      [cNote, cDoc],
    ],
    ['Remind me what she asked about rates.', cMail.content, [cMail]],
    [
      'Anything else I should prepare?',
      'Bring the current fixed deposit rate sheet and the application form so she can decide in the meeting.',
      [cEvent],
    ],
  ];
  const prefixes = ['', 'Quick follow-up: ', 'One more thing on this - ', 'Checking again: ', 'Before the meeting: '];
  const longMessages: MockMessage[] = [];
  for (let i = 0; i < 60; i++) {
    const [question, answer, sources] = pairs[i % pairs.length];
    const prefix = prefixes[Math.floor(i / pairs.length) % prefixes.length];
    const at = now - 4 * DAY + i * 46 * MINUTE;
    longMessages.push(message(2800 + i * 2, 'AGENT', `${prefix}${question}`, at));
    longMessages.push(message(2801 + i * 2, 'ASSISTANT', answer, at + MINUTE, sources));
  }
  const charlotteLong = chat(4, charlotte, 'Savings review', longMessages);

  // Sources have been gathered for these meetings, so their context panel is not empty.
  amelia.snapshotBuiltAt = ameliaToday.updatedAt;
  charlotte.snapshotBuiltAt = charlotteToday.updatedAt;
  return [ameliaToday, ameliaYesterday, ameliaOlder, charlotteToday, charlotteLong];
}

export function createSeed(): MockDb {
  const audit = seedAudit();
  const meetings = seedMeetings();
  const transactions = seedTransactions();
  return {
    users: structuredClone(users),
    clients: structuredClone(clients),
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
    copilotEvents: [],
    meetings,
    chats: seedChats(meetings),
    generatedDocuments: [],
    connectors: seedConnectors(),
  };
}
