import type { ClientNoteKind, ClientNoteResponse } from '@/api/schema';

/** Client Management's limits: a pinned fact is short, and a client has only a few. */
export const MAX_NOTE_LENGTH = 2000;
export const MAX_PINNED_LENGTH = 160;
export const MAX_PINNED = 8;

export const NOTE_KINDS: ClientNoteKind[] = ['PERSONAL', 'FAMILY', 'PREFERENCE', 'FOLLOW_UP'];
export const NOTE_KIND_LABEL: Record<ClientNoteKind, string> = {
  PERSONAL: 'Personal',
  FAMILY: 'Family',
  PREFERENCE: 'Preference',
  FOLLOW_UP: 'Follow-up',
};

/** Pinned facts keep the service's order; every note lists newest first, pinned or not. */
export function splitNotes(items: ClientNoteResponse[]) {
  return {
    pinned: items.filter((n) => n.pinned),
    notes: [...items].sort((a, b) => b.createdAt.localeCompare(a.createdAt)),
  };
}

/** Why a note cannot be pinned, or null when it can. */
export function pinBlocker(note: Pick<ClientNoteResponse, 'body' | 'pinned'>, pinnedCount: number): string | null {
  if (note.pinned) return null;
  if (note.body.length > MAX_PINNED_LENGTH) return `Only notes of ${MAX_PINNED_LENGTH} characters or fewer can be pinned`;
  if (pinnedCount >= MAX_PINNED) return `A client can have ${MAX_PINNED} pinned facts. Unpin one first`;
  return null;
}
