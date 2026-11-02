import { useQuery } from '@tanstack/react-query';
import { allMyClients, clientManagement } from '@/api/clientManagement';
import { useCasesApi } from '@/api/useCasesApi';
import { outreach } from '@/api/outreach';
import { endOfSgDay, sgDate } from '@/lib/clientCalendar';
import { buildFollowUps, WEEK_DAYS } from '@/lib/followUps';
import { addDays, reminderWindow } from '@/lib/reminders';

/** The most callbacks asked for in one request; the service allows up to 200. */
const QUEUE_LIMIT = 100;

/**
 * The Agent's follow-ups, for the Follow-ups page and the card on Overview. The Outreach queue sits under ['outreach'],
 * so recording a contact (which refreshes ['outreach'] and ['reminders']) updates the board.
 */
export function useFollowUps() {
  const today = sgDate(new Date());
  const { from, to } = reminderWindow(today);
  const until = endOfSgDay(addDays(today, WEEK_DAYS));
  const clients = useQuery({ queryKey: ['calendar', 'clients'], queryFn: allMyClients });
  // Callbacks are one reason among several: if Outreach is down the board still shows the rest, and says so.
  const queue = useQuery({
    queryKey: ['outreach', 'queue', 'follow-ups', until],
    queryFn: () => outreach.queue({ until, limit: QUEUE_LIMIT }),
  });
  const stored = useQuery({ queryKey: ['reminders', from, to], queryFn: () => clientManagement.reminders(from, to) });
  // Open cases warn and completed ones bring a check-in. The board still works without them if the case service is down.
  const casesApi = useCasesApi();
  const cases = useQuery({ queryKey: ['cases', 'by-client'], queryFn: () => casesApi.byClient(), retry: 1 });
  const error = clients.error ?? stored.error;
  const loading = clients.isPending || stored.isPending || queue.isPending;
  const items =
    clients.data && stored.data && !queue.isPending
      ? buildFollowUps({
          today,
          clients: clients.data,
          queue: queue.data?.items ?? [],
          notes: stored.data.notes,
          states: stored.data.states,
          cases: cases.data,
        })
      : [];
  return {
    today,
    items,
    error,
    loading,
    casesUnavailable: cases.isError,
    callbacksUnavailable: queue.isError,
    retryCallbacks: () => void queue.refetch(),
  };
}
