import { useMemo } from 'react';
import { useCurrentUser } from '../auth/session';
import { createCasesApi } from './clientRequests';

/** Case service client bound to the signed-in agent. */
export function useCasesApi() {
  const { id } = useCurrentUser();
  return useMemo(() => createCasesApi(id), [id]);
}

export function formatCaseDate(iso: string) {
  return new Date(iso).toLocaleString('en-SG', { day: '2-digit', month: 'short', year: 'numeric', hour: '2-digit', minute: '2-digit' });
}
