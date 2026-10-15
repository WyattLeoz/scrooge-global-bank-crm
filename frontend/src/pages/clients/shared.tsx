import { useQuery } from '@tanstack/react-query';
import { accountManagement } from '@/api/accountManagement';

/** Account totals come from each client's AccountPage metadata; there is no global account list. */
export function useAccountCount(clientId: string) {
  return useQuery({
    queryKey: ['accounts', clientId, 'count'],
    queryFn: () => accountManagement.listForClient(clientId, 0, 1),
    select: (p) => p.totalElements,
  });
}

export function AccountCount({ clientId }: { clientId: string }) {
  const { data, isError } = useAccountCount(clientId);
  if (isError) return <span className="text-ink-muted">—</span>;
  if (data === undefined)
    return <span className="inline-block h-3 w-8 animate-pulse rounded bg-slate-100" role="status" aria-label="Loading" />;
  return (
    <span className="font-mono text-xs whitespace-nowrap text-ink-secondary tnum">
      {data} {data === 1 ? 'Account' : 'Accounts'}
    </span>
  );
}

// Values are the exact Appendix 2 strings Client Management accepts; labels are display-only.
export const GENDERS = [
  { value: 'Female', label: 'Female' },
  { value: 'Male', label: 'Male' },
  { value: 'Non-binary', label: 'Non-binary' },
  { value: 'prefer not to say', label: 'Prefer not to say' },
];

export function genderLabel(value: string): string {
  return GENDERS.find((g) => g.value === value)?.label ?? value;
}
