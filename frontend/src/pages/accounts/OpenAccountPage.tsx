import { useState, type FormEvent } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Info } from 'lucide-react';
import { accountManagement } from '@/api/accountManagement';
import { ApiError } from '@/api/http';
import { clientManagement } from '@/api/clientManagement';
import type { CreateAccountRequest } from '@/api/types';
import { TopBar } from '@/components/layout/TopBarSlot';
import { VerificationPill } from '@/components/ui/Badge';
import { Button, ButtonLink } from '@/components/ui/Button';
import { Card, PageHeader } from '@/components/ui/Card';
import { SelectField, TextField } from '@/components/ui/Field';
import { ErrorPanel, Notice, PageSkeleton } from '@/components/ui/misc';
import { useToast } from '@/components/ui/Toast';
import { fieldErrorMap, isCode } from '@/lib/errors';
import { useIdempotencyKey } from '@/lib/useIdempotencyKey';

const ACCOUNT_TYPES = ['Savings', 'Checking', 'Business'];
const ACCOUNT_STATUSES = ['Active', 'Inactive', 'Pending'];
const BRANCHES = ['SG-CBD-01', 'SG-TAM-02', 'SG-WLD-03', 'SG-JUR-04', 'SG-ORC-02'];

function today() {
  return new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Singapore' }).format(new Date());
}

export function OpenAccountPage() {
  const { clientId = '' } = useParams();
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const toast = useToast();
  const idempotency = useIdempotencyKey();
  const client = useQuery({ queryKey: ['clients', clientId], queryFn: () => clientManagement.get(clientId) });

  const [form, setForm] = useState({
    accountType: '',
    accountStatus: 'Active',
    openingDate: today(),
    initialDeposit: '0.00',
    branchId: '',
  });
  const [localErrors, setLocalErrors] = useState<Record<string, string>>({});

  const open = useMutation({
    mutationFn: (body: CreateAccountRequest) => accountManagement.open(body, idempotency.current(body)),
    onSuccess: (account) => {
      idempotency.settle();
      void queryClient.invalidateQueries({ queryKey: ['accounts', clientId] });
      toast(`${account.accountType} record opened.`);
      navigate(`/app/accounts/${account.accountId}`);
    },
    onError: (error) => idempotency.settle(error),
  });

  if (client.isPending) return <PageSkeleton />;
  if (client.isError) return <ErrorPanel error={client.error} onRetry={() => void client.refetch()} />;
  const c = client.data;
  const name = `${c.firstName} ${c.lastName}`;
  const eligible = c.lifecycle === 'ACTIVE' && c.verificationStatus === 'APPROVED';
  const errors = { ...fieldErrorMap(open.error), ...localErrors };

  const set = (key: keyof typeof form) => (e: { target: { value: string } }) => {
    setForm((f) => ({ ...f, [key]: e.target.value }));
    setLocalErrors(({ [key]: _, ...rest }) => rest);
  };

  function onSubmit(e: FormEvent) {
    e.preventDefault();
    const found: Record<string, string> = {};
    if (!ACCOUNT_TYPES.includes(form.accountType)) found.accountType = 'Select an account type.';
    if (!ACCOUNT_STATUSES.includes(form.accountStatus)) found.accountStatus = 'Select an account status.';
    if (!form.openingDate) found.openingDate = 'Opening date is required.';
    if (!/^\d{1,15}(\.\d{1,4})?$/.test(form.initialDeposit.trim())) found.initialDeposit = 'Zero or more, with at most 4 decimal places.';
    if (!/^[A-Za-z0-9_-]{1,40}$/.test(form.branchId)) found.branchId = 'Letters, digits, underscores or hyphens (max 40).';
    setLocalErrors(found);
    if (Object.keys(found).length) return;
    open.mutate({
      clientId,
      accountType: form.accountType,
      accountStatus: form.accountStatus,
      openingDate: form.openingDate,
      initialDeposit: Number(form.initialDeposit),
      currency: 'SGD',
      branchId: form.branchId.trim(),
    });
  }

  return (
    <>
      <TopBar
        crumbs={[{ label: 'Clients', to: '/app/clients' }, { label: name, to: `/app/clients/${clientId}` }, { label: 'Open account' }]}
      />
      <PageHeader
        title="Open account"
        description={
          <>
            For{' '}
            <Link to={`/app/clients/${clientId}`} className="font-medium text-ink hover:underline">
              {name}
            </Link>
          </>
        }
        badges={<VerificationPill status={c.verificationStatus} />}
      />

      {!eligible ? (
        <div className="max-w-2xl space-y-4">
          <Notice tone="amber">Accounts can only be opened for active, verified clients. Verify {name} first.</Notice>
          <ButtonLink to={`/app/clients/${clientId}`}>Back to client</ButtonLink>
        </div>
      ) : (
        <form onSubmit={onSubmit} noValidate className="max-w-3xl space-y-6">
          <Notice icon={<Info className="size-4" />}>
            This records the account and its opening data only. The initial deposit is captured for reference; no funds move and no
            transaction is created.
          </Notice>
          {open.error != null && <ErrorPanel error={open.error} />}
          {isCode(open.error, 'client-lifecycle-conflict') && (
            <Button size="sm" onClick={() => void queryClient.invalidateQueries({ queryKey: ['clients', clientId] })}>
              Reload client state
            </Button>
          )}

          <Card className="p-6">
            <div className="grid gap-4 sm:grid-cols-2">
              <SelectField
                label="Account type"
                value={form.accountType}
                onChange={set('accountType')}
                error={errors.accountType}
                placeholder="Select…"
                options={ACCOUNT_TYPES.map((t) => ({ value: t, label: t }))}
              />
              <SelectField
                label="Account status"
                value={form.accountStatus}
                onChange={set('accountStatus')}
                error={errors.accountStatus}
                options={ACCOUNT_STATUSES.map((t) => ({ value: t, label: t }))}
              />
              <TextField
                label="Opening date"
                type="date"
                value={form.openingDate}
                onChange={set('openingDate')}
                error={errors.openingDate}
                mono
              />
              <TextField
                label="Initial deposit (SGD)"
                inputMode="decimal"
                value={form.initialDeposit}
                onChange={set('initialDeposit')}
                error={errors.initialDeposit}
                hint="Enter up to 4 decimal places."
                mono
              />
              <TextField
                label="Branch ID"
                list="branches"
                value={form.branchId}
                onChange={set('branchId')}
                error={errors.branchId}
                maxLength={40}
                placeholder="e.g. SG-CBD-01"
                mono
              />
              <TextField label="Currency" value="SGD" readOnly hint="Accounts are held in Singapore dollars." mono />
            </div>
            <datalist id="branches">
              {BRANCHES.map((t) => (
                <option key={t} value={t} />
              ))}
            </datalist>
          </Card>

          <div className="flex justify-end gap-2">
            <Button onClick={() => navigate(`/app/clients/${clientId}`)}>Cancel</Button>
            <Button type="submit" variant="primary" loading={open.isPending}>
              {open.error instanceof ApiError && open.error.isUncertain ? 'Retry opening' : 'Open account'}
            </Button>
          </div>
        </form>
      )}
    </>
  );
}
