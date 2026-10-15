import { useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { ChevronRight } from 'lucide-react';
import { clientManagement } from '@/api/clientManagement';
import { meetingCopilot } from '@/api/meetingCopilot';
import type { Meeting } from '@/api/types';
import { TopBar } from '@/components/layout/TopBarSlot';
import { Button, ButtonLink } from '@/components/ui/Button';
import { Card, PageHeader } from '@/components/ui/Card';
import { SearchInput } from '@/components/ui/Field';
import { EmptyState, ErrorPanel, Monogram, PageSkeleton } from '@/components/ui/misc';
import { useToast } from '@/components/ui/Toast';
import { formatDateTime, initials } from '@/lib/format';

function clientInitials(name: string) {
  const [first = '', ...rest] = name.split(' ');
  return initials(first, rest.join(' '));
}

/** Prep starts from the client: a scheduled meeting when there is one, otherwise a prep workspace opened on demand. */
export function MeetingListPage() {
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const toast = useToast();
  const [search, setSearch] = useState('');
  const canStartPrep = true;
  const meetings = useQuery({ queryKey: ['meetings', 'list'], queryFn: () => meetingCopilot.listMeetings() });
  const clients = useQuery({
    queryKey: ['clients', 'meeting-prep'],
    queryFn: () => clientManagement.list({ page: 0, size: 100 }),
    enabled: canStartPrep,
  });
  const start = useMutation({
    mutationFn: (clientId: string) => meetingCopilot.startPrep(clientId),
    onSuccess: (meeting) => {
      void queryClient.invalidateQueries({ queryKey: ['meetings', 'list'] });
      navigate(`/app/meetings/${meeting.id}`);
    },
    onError: () => toast('Could not start prep for this client. Try again.'),
  });

  const items: Meeting[] = meetings.data?.items ?? [];
  const upcoming = items.filter((m) => !m.prepOnly);
  const meetingFor = (clientId: string) => items.find((m) => m.clientId === clientId);
  const matches = (clients.data?.items ?? []).filter((c) =>
    `${c.firstName} ${c.lastName}`.toLowerCase().includes(search.trim().toLowerCase()),
  );

  return (
    <>
      <TopBar crumbs={[{ label: 'Meeting Prep' }]} />
      <PageHeader
        title="Meeting prep"
        description="Prepare for any client meeting with the context your copilot has gathered."
        actions={<ButtonLink to="/app/meetings/connectors">Connectors</ButtonLink>}
      />
      <section aria-labelledby="upcoming-heading">
        <h2 id="upcoming-heading" className="mb-3 text-sm font-semibold text-ink">
          Upcoming meetings
        </h2>
        {meetings.isPending ? (
          <PageSkeleton />
        ) : meetings.isError ? (
          <ErrorPanel error={meetings.error} onRetry={() => void meetings.refetch()} />
        ) : upcoming.length === 0 ? (
          <Card>
            <EmptyState title="No upcoming meetings" message="Meetings from the CRM or a connected calendar will appear here." />
          </Card>
        ) : (
          <ul className="grid gap-3 sm:grid-cols-2 xl:grid-cols-3">
            {upcoming.map((m) => (
              <li key={m.id}>
                <Link
                  to={`/app/meetings/${m.id}`}
                  className="flex items-center gap-3 rounded-lg border border-line bg-white p-4 hover:bg-slate-50/70"
                >
                  <Monogram text={clientInitials(m.clientName ?? m.title)} tone="dark" />
                  <span className="min-w-0 flex-1">
                    <span className="block truncate text-[13px] font-semibold text-ink">{m.title}</span>
                    <span className="block font-mono text-[11px] text-ink-muted tnum">{formatDateTime(m.scheduledStart)}</span>
                  </span>
                  <span className="flex items-center gap-0.5 text-[13px] font-medium text-ink-secondary">
                    Prepare
                    <ChevronRight className="size-3.5" aria-hidden />
                  </span>
                </Link>
              </li>
            ))}
          </ul>
        )}
      </section>

      {canStartPrep && (
        <section aria-labelledby="clients-heading" className="mt-8">
          <div className="mb-3 flex flex-wrap items-center justify-between gap-3">
            <h2 id="clients-heading" className="text-sm font-semibold text-ink">
              Your clients
            </h2>
            <SearchInput label="Search clients" placeholder="Search clients" value={search} onChange={setSearch} />
          </div>
          {clients.isPending ? (
            <PageSkeleton />
          ) : clients.isError ? (
            <ErrorPanel error={clients.error} onRetry={() => void clients.refetch()} />
          ) : matches.length === 0 ? (
            <Card>
              <EmptyState title="No clients found" message="Try a different name." />
            </Card>
          ) : (
            <Card>
              <ul className="max-h-[32rem] divide-y divide-line-subtle overflow-y-auto">
                {matches.map((c) => {
                  const name = `${c.firstName} ${c.lastName}`;
                  const existing = meetingFor(c.clientId);
                  return (
                    <li key={c.clientId} className="flex items-center gap-3 px-5 py-3">
                      <Monogram text={initials(c.firstName, c.lastName)} />
                      <span className="min-w-0 flex-1">
                        <span className="block truncate text-[13px] font-semibold text-ink">{name}</span>
                        <span className="block text-xs text-ink-secondary">
                          {existing && !existing.prepOnly
                            ? `Meeting ${formatDateTime(existing.scheduledStart)}`
                            : existing
                              ? 'Prep in progress'
                              : 'No meeting scheduled'}
                        </span>
                      </span>
                      {existing ? (
                        <ButtonLink to={`/app/meetings/${existing.id}`} size="sm" aria-label={`Open prep for ${name}`}>
                          Open prep
                        </ButtonLink>
                      ) : (
                        <Button
                          size="sm"
                          aria-label={`Start prep for ${name}`}
                          loading={start.isPending && start.variables === c.clientId}
                          disabled={start.isPending}
                          onClick={() => start.mutate(c.clientId)}
                        >
                          Start prep
                        </Button>
                      )}
                    </li>
                  );
                })}
              </ul>
            </Card>
          )}
        </section>
      )}
    </>
  );
}
