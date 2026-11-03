import { useQueries, useQuery } from '@tanstack/react-query';
import type { ClientCases, OpenClientCase } from '@/api/clientRequests';
import { allMyClients, clientManagement } from '@/api/clientManagement';
import { outreach } from '@/api/outreach';
import type { FollowUpSource } from '@/api/outreachTypes';
import { useCasesApi } from '@/api/useCasesApi';
import { endOfSgDay, sgDate } from '@/lib/clientCalendar';
import { buildFollowUps, type ClientFollowUp, followUpsFromBoard, WEEK_DAYS } from '@/lib/followUps';
import { addDays, reminderWindow } from '@/lib/reminders';

/** The most callbacks asked for in one request; the service allows up to 200. */
const QUEUE_LIMIT = 100;

export interface FollowUps {
  today: string;
  items: ClientFollowUp[];
  cases: ClientCases | undefined;
  error: Error | null;
  loading: boolean;
  casesUnavailable: boolean;
  callbacksUnavailable: boolean;
  /** Client Management sources the board could not read; what they would have added is left out. */
  unavailable: Exclude<FollowUpSource, 'CASES'>[];
  retryCallbacks: () => void;
}

/**
 * The Agent's follow-ups, for the Follow-ups page and the card on Overview, from Engagement & Outreach's merged board
 * (`GET /api/v1/follow-ups`). It sits under ['reminders'], so recording a contact (which refreshes ['outreach'] and
 * ['reminders']) and saving a note update it. If the board can't be had (an Outreach release without it, or Outreach
 * down) the app reads each source itself as it did before, for one release.
 */
export function useFollowUps(): FollowUps {
  const board = useQuery({ queryKey: ['reminders', 'follow-ups'], queryFn: () => outreach.followUps(), retry: false });
  const legacy = useLegacyFollowUps(board.isError);
  if (board.isError) return legacy;
  const data = board.data;
  const unavailable = data?.unavailable ?? [];
  return {
    today: data?.today ?? sgDate(new Date()),
    items: data ? followUpsFromBoard(data) : [],
    cases: data && !unavailable.includes('CASES') ? { open: data.openCases as OpenClientCase[], completed: [] } : undefined,
    error: null,
    loading: board.isPending,
    casesUnavailable: unavailable.includes('CASES'),
    callbacksUnavailable: false,
    // Cases missing only drops check-ins and the open-case warning, which the board never called out.
    unavailable: unavailable.filter((s): s is Exclude<FollowUpSource, 'CASES'> => s !== 'CASES'),
    retryCallbacks: () => void board.refetch(),
  };
}

/** Each source read in the browser and joined here, as before the merged board. Reads nothing until enabled. */
function useLegacyFollowUps(enabled: boolean): FollowUps {
  const today = sgDate(new Date());
  const { from, to } = reminderWindow(today);
  const until = endOfSgDay(addDays(today, WEEK_DAYS));
  const clients = useQuery({ queryKey: ['calendar', 'clients'], queryFn: allMyClients, enabled });
  // Callbacks are one reason among several: if Outreach is down the board still shows the rest, and says so.
  const queue = useQuery({
    queryKey: ['outreach', 'queue', 'follow-ups', until],
    queryFn: () => outreach.queue({ until, limit: QUEUE_LIMIT }),
    enabled,
  });
  const stored = useQuery({ queryKey: ['reminders', from, to], queryFn: () => clientManagement.reminders(from, to), enabled });
  // Open cases warn and completed ones bring a check-in. The board still works without them if the case service is down.
  const casesApi = useCasesApi();
  const cases = useQuery({ queryKey: ['cases', 'by-client'], queryFn: () => casesApi.byClient(), retry: 1, enabled });
  const error = clients.error ?? stored.error;
  const loading = clients.isPending || stored.isPending || queue.isPending;
  const input =
    clients.data && stored.data && !queue.isPending
      ? {
          today,
          clients: clients.data,
          queue: queue.data?.items ?? [],
          notes: stored.data.notes,
          states: stored.data.states,
          cases: cases.data,
        }
      : null;
  const shown = input ? buildFollowUps(input) : [];
  // A check-in is left out for a client who asked not to be contacted. Only clients with one are looked up, and a lookup
  // that fails leaves the check-in in: recording the contact is still refused.
  const checkIns = shown.filter((f) => f.reasons.some((r) => r.kind === 'CASE_FIXED')).map((f) => f.clientId);
  const lookups = useQueries({
    queries: checkIns.map((clientId) => ({
      queryKey: ['outreach', 'client', clientId, 'closed'],
      queryFn: () =>
        outreach.attempts(clientId, { page: 0, size: 1, outcome: 'DO_NOT_CONTACT' }).then((found) => found.page.totalElements > 0),
      retry: false,
      enabled,
    })),
  });
  const closed = new Set(checkIns.filter((_, i) => lookups[i]?.data === true));
  const items = input && closed.size ? buildFollowUps({ ...input, closed }) : shown;
  return {
    today,
    items,
    cases: cases.data,
    error,
    loading,
    casesUnavailable: cases.isError,
    callbacksUnavailable: queue.isError,
    unavailable: [],
    retryCallbacks: () => void queue.refetch(),
  };
}

/**
 * One client's follow-up, for recording a contact from their page: their reasons from the board when they have any, and
 * their open cases either way.
 */
export function useClientFollowUp(clientId: string, clientName: string): { today: string; loading: boolean; followUp: ClientFollowUp } {
  const { today, items, cases, loading } = useFollowUps();
  const followUp = items.find((f) => f.clientId === clientId) ?? {
    clientId,
    clientName,
    column: 'TODAY',
    date: today,
    reasons: [],
    openCases: cases?.open.filter((c) => c.clientRef === clientId) ?? [],
  };
  return { today, loading, followUp };
}
