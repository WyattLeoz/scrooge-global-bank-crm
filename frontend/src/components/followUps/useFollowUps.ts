import { useQuery } from '@tanstack/react-query';
import { allMyClients, clientManagement } from '@/api/clientManagement';
import { useCasesApi } from '@/api/useCasesApi';
import { outreach } from '@/api/outreach';
import { sgDate } from '@/lib/clientCalendar';
import { buildFollowUps } from '@/lib/followUps';
import { reminderWindow } from '@/lib/reminders';

/**
 * The Agent's follow-ups, for the Follow-ups page and the card on Overview. The Outreach queue sits under ['outreach'],
 * so recording a contact (which refreshes ['outreach'] and ['reminders']) updates the board.
 */
/** The most Engagement & Outreach returns from its queue in one request. */
const QUEUE_LIMIT = 100;

export function useFollowUps() {
  const today = sgDate(new Date());
  const { from, to } = reminderWindow(today);
  const clients = useQuery({ queryKey: ['calendar', 'clients'], queryFn: allMyClients });
  const queue = useQuery({
    queryKey: ['outreach', 'queue', 'follow-ups'],
    queryFn: () => outreach.today({ kind: 'CALLBACK', limit: QUEUE_LIMIT }),
  });
  const stored = useQuery({ queryKey: ['reminders', from, to], queryFn: () => clientManagement.reminders(from, to) });
  // Open cases warn and completed ones bring a check-in. The board still works without them if the case service is down.
  const casesApi = useCasesApi();
  const cases = useQuery({ queryKey: ['cases', 'by-client'], queryFn: () => casesApi.byClient(), retry: 1 });
  const error = clients.error ?? stored.error ?? queue.error;
  const loading = clients.isPending || stored.isPending || queue.isPending;
  const items =
    clients.data && stored.data && queue.data
      ? buildFollowUps({
          today,
          clients: clients.data,
          queue: queue.data.items,
          notes: stored.data.notes,
          states: stored.data.states,
          cases: cases.data,
        })
      : [];
  return { today, items, error, loading, casesUnavailable: cases.isError };
}
