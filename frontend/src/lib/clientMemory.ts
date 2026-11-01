import type { MemoryMoment, MemoryPromise, MemorySource, ProposedCase, ProposedIssue } from '@/api/clientRequests';
import type { AddClientNoteRequest } from '@/api/schema';
import { MAX_NOTE_LENGTH } from '@/lib/clientNotes';

/** The case service's limit. */
export const MAX_MEMORY_TEXT = 200_000;
export const TRANSCRIPT_FILE_TYPES = '.vtt,.srt,.txt,text/vtt,text/plain';

const CUE_TIME = /^\s*(?:\d{1,2}:)?\d{1,2}:\d{2}[.,]\d{1,3}\s*-->/;
const VOICE = /^<v(?:\.[^\s>]*)?\s+([^>]+)>/;
const TIME = String.raw`\[?\(?(\d{1,2}:\d{2}(?::\d{2})?)\)?\]?`;
const LABELLED = new RegExp(String.raw`^(?:${TIME}\s*[-–]?\s*)?([^:\[\]()]{1,60}?)\s*(?:${TIME})?\s*:\s+(.+)$`);
const NAME_THEN_TIME = new RegExp(String.raw`^([^:\[\]()]{1,60}?)\s*[-–]?\s*${TIME}$`);
const TIME_THEN_NAME = new RegExp(String.raw`^${TIME}\s*[-–]?\s*([^:\[\]()]{1,60})$`);
const NAME = /^\p{L}[\p{L} .'’-]*$/u;
const NOT_NAMES = new Set([
  'note',
  'notes',
  'summary',
  'action items',
  'action item',
  're',
  'subject',
  'date',
  'time',
  'agenda',
  'attendees',
  'participants',
  'transcript',
  'webvtt',
  'next steps',
  'todo',
  'to do',
  'p.s',
  'ps',
]);

function isName(candidate: string | undefined): candidate is string {
  const name = candidate?.trim() ?? '';
  return name !== '' && NAME.test(name) && name.split(/\s+/).length <= 5 && !NOT_NAMES.has(name.toLowerCase());
}

const tidy = (name: string) => name.replace(/\s+/g, ' ').trim();

/**
 * The transcript's speakers in order of first appearance, found the way the case service finds them
 * (TranscriptText), so the Agent can say which one they are. Empty when nothing names a speaker.
 */
export function speakersOf(text: string): string[] {
  const lines = text.replace(/﻿/g, '').split(/\r\n|\r|\n/);
  const cues = lines.some((l) => CUE_TIME.test(l));
  const found: string[] = [];
  const add = (name: string) => {
    const clean = tidy(name);
    if (!found.some((f) => f.toLowerCase() === clean.toLowerCase())) found.push(clean);
  };
  for (let i = 0; i < lines.length; i++) {
    const line = lines[i].trim();
    if (cues) {
      if (!CUE_TIME.test(line)) continue;
      const cue: string[] = [];
      while (i + 1 < lines.length && lines[i + 1].trim() !== '' && !CUE_TIME.test(lines[i + 1])) cue.push(lines[++i].trim());
      const text = cue.join(' ');
      const voice = VOICE.exec(text);
      const labelled = LABELLED.exec(text);
      if (voice) add(voice[1]);
      else if (labelled && isName(labelled[2])) add(labelled[2]);
      continue;
    }
    if (!line) continue;
    const labelled = LABELLED.exec(line);
    if (labelled && isName(labelled[2])) {
      add(labelled[2]);
      continue;
    }
    const nameThenTime = NAME_THEN_TIME.exec(line);
    if (nameThenTime && isName(nameThenTime[1])) {
      add(nameThenTime[1]);
      continue;
    }
    const timeThenName = TIME_THEN_NAME.exec(line);
    if (timeThenName && isName(timeThenName[2])) add(timeThenName[2]);
  }
  return found;
}

/** The speaker whose name best matches the signed-in Agent: full name, then first name; else none. */
export function guessAgentSpeaker(speakers: string[], me: { firstName: string; lastName: string }): string | null {
  const full = `${me.firstName} ${me.lastName}`.toLowerCase();
  const first = me.firstName.toLowerCase();
  return speakers.find((s) => s.toLowerCase() === full) ?? speakers.find((s) => s.toLowerCase().split(' ').includes(first)) ?? null;
}

const MONTHS = ['January', 'February', 'March', 'April', 'May', 'June', 'July', 'August', 'September', 'October', 'November', 'December'];

/** "12 Dec 2026", or "March 2027" for a moment known only to the month. */
export function whenLabel(on: string, precision: 'DAY' | 'MONTH' | null): string {
  const [y, m, d] = on.split('-').map(Number);
  if (precision === 'MONTH') return `${MONTHS[m - 1]} ${y}`;
  return `${d} ${MONTHS[m - 1].slice(0, 3)} ${y}`;
}

/** "[mm:ss]" where it was said in a recording, or empty. */
export function atLabel(seconds: number | null): string {
  if (seconds === null) return '';
  const m = Math.floor(seconds / 60);
  return `${String(m).padStart(2, '0')}:${String(seconds % 60).padStart(2, '0')}`;
}

function clip(text: string) {
  return text.length <= MAX_NOTE_LENGTH ? text : `${text.slice(0, MAX_NOTE_LENGTH - 1).trimEnd()}…`;
}

/** The client note a kept moment becomes; the Agent's own remind-me date wins over the suggested one. */
export function momentNote(moment: MemoryMoment, meetingDate: string, remindOn: string | null): AddClientNoteRequest {
  const when = moment.happensOn ? ` (${whenLabel(moment.happensOn, moment.precision)})` : '';
  return {
    body: clip(`${moment.about}${when}. From our conversation on ${whenLabel(meetingDate, 'DAY')}: “${moment.quote}”`),
    kind: moment.kind,
    pinned: false,
    remindOn,
  };
}

/** The case a proposed problem becomes, linked to the client and saying where it was raised, in the client's words. */
export function issueCase(
  issue: ProposedIssue,
  source: MemorySource,
  meetingDate: string,
  client: { clientId: string; name: string },
): ProposedCase {
  const on = whenLabel(meetingDate, 'DAY');
  const at = atLabel(issue.atSeconds);
  const where =
    source === 'TRANSCRIPT' ? `Raised in a meeting on ${on}${at ? ` at ${at}` : ''}` : `From the agent's notes after talking on ${on}`;
  return {
    category: issue.category,
    clientName: client.name,
    clientRef: client.clientId,
    details: `${issue.about.replace(/[.!?]+$/, '')}.\n\n${where}: “${issue.quote}”`,
    proposedFrom: source,
  };
}

/** A kept promise becomes a follow-up note, brought up on the day it is due. */
export function promiseNote(promise: MemoryPromise, meetingDate: string, remindOn: string | null): AddClientNoteRequest {
  const due = promise.dueOn ? ` by ${whenLabel(promise.dueOn, 'DAY')}` : '';
  return {
    body: clip(`I promised: ${promise.what}${due}. Said on ${whenLabel(meetingDate, 'DAY')}: “${promise.quote}”`),
    kind: 'FOLLOW_UP',
    pinned: false,
    remindOn,
  };
}
