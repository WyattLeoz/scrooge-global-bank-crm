import { useMemo } from 'react';
import { useCurrentUser } from '../auth/session';
import { createCasesApi, createMailboxApi, createMeetingSourcesApi } from './clientRequests';

/** Case service client bound to the signed-in agent. */
export function useCasesApi() {
  const { id } = useCurrentUser();
  return useMemo(() => createCasesApi(id), [id]);
}

/** The signed-in agent's own Gmail connection. */
export function useMailboxApi() {
  const { id } = useCurrentUser();
  return useMemo(() => createMailboxApi(id), [id]);
}

/** The signed-in agent's own Fireflies key and Calendar state. */
export function useMeetingSourcesApi() {
  const { id } = useCurrentUser();
  return useMemo(() => createMeetingSourcesApi(id), [id]);
}

export function formatCaseDate(iso: string) {
  return new Date(iso).toLocaleString('en-SG', { day: '2-digit', month: 'short', year: 'numeric', hour: '2-digit', minute: '2-digit' });
}
