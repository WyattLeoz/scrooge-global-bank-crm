import { useEffect, useRef, useState, type FormEvent } from 'react';
import { useNavigate, useParams } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { GitCompareArrows } from 'lucide-react';
import { clientManagement } from '@/api/clientManagement';
import type { Client, ClientProfile, ClientProfileInput } from '@/api/types';
import { TopBar } from '@/components/layout/TopBarSlot';
import { Button } from '@/components/ui/Button';
import { Card, PageHeader } from '@/components/ui/Card';
import { SelectField, TextField } from '@/components/ui/Field';
import { ErrorPanel, Notice, PageSkeleton } from '@/components/ui/misc';
import { useToast } from '@/components/ui/Toast';
import { fieldErrorMap, isCode } from '@/lib/errors';
import { normalizeNric, nricProblem } from '@/lib/nric';
import { postalCodeProblem } from '@/lib/postalCodes';
import { GENDERS } from './shared';

const EMPTY: ClientProfile = {
  firstName: '',
  lastName: '',
  dateOfBirth: '',
  gender: '',
  email: '',
  phoneNumber: '+65',
  address: '',
  city: 'Singapore',
  state: 'Singapore',
  country: 'Singapore',
  postalCode: '',
};

const FIELD_LABELS: Record<keyof ClientProfile, string> = {
  firstName: 'First name',
  lastName: 'Last name',
  dateOfBirth: 'Date of birth',
  gender: 'Gender',
  email: 'Email',
  phoneNumber: 'Phone number',
  address: 'Address',
  city: 'City',
  state: 'State',
  country: 'Country',
  postalCode: 'Postal code',
};

// Same rule as Client Management's PersonName: letters (any script) separated by single spaces.
const NAME = /^[\p{L}\p{M}]+(?: [\p{L}\p{M}]+)*$/u;

function toProfile(c: Client): ClientProfile {
  const { firstName, lastName, dateOfBirth, gender, email, phoneNumber, address, city, state, country, postalCode } = c;
  return { firstName, lastName, dateOfBirth, gender, email, phoneNumber, address, city, state, country, postalCode };
}

function validate(p: ClientProfile): Record<string, string> {
  const e: Record<string, string> = {};
  const len = (k: keyof ClientProfile, min: number, max: number) => {
    const n = p[k].trim().length;
    if (n < min || n > max) e[k] = `${FIELD_LABELS[k]} must be ${min}–${max} characters.`;
  };
  len('firstName', 2, 50);
  len('lastName', 2, 50);
  for (const k of ['firstName', 'lastName'] as const) {
    if (!e[k] && !NAME.test(p[k].trim())) e[k] = `${FIELD_LABELS[k]} may contain only letters and single spaces.`;
  }
  len('address', 5, 100);
  len('city', 2, 50);
  if (!p.dateOfBirth) e.dateOfBirth = 'Date of birth is required.';
  else {
    const years = (Date.now() - new Date(p.dateOfBirth).getTime()) / (365.25 * 86400000);
    if (years < 18 || years > 100) e.dateOfBirth = 'Client must be between 18 and 100 years old.';
  }
  if (!p.gender) e.gender = 'Select a gender option.';
  if (!/^[^@\s]+@[^@\s]+\.[^@\s]+$/.test(p.email.trim())) e.email = 'Enter a valid email address.';
  if (!/^\+\d{10,15}$/.test(p.phoneNumber.replace(/\s+/g, '')))
    e.phoneNumber = 'Use country-code form with 10–15 digits, e.g. +6581234567.';
  if (p.state.trim() !== 'Singapore') e.state = 'State must be Singapore for this deployment.';
  if (p.country.trim() !== 'Singapore') e.country = 'Country must be Singapore for this deployment.';
  const postalCode = postalCodeProblem(p.country, p.postalCode);
  if (postalCode) e.postalCode = postalCode;
  return e;
}

export function ClientFormPage() {
  const { clientId } = useParams();
  const editing = Boolean(clientId);
  const existing = useQuery({
    queryKey: ['clients', clientId],
    queryFn: () => clientManagement.get(clientId!),
    enabled: editing,
  });

  if (editing && existing.isPending) return <PageSkeleton />;
  if (editing && existing.isError) return <ErrorPanel error={existing.error} onRetry={() => void existing.refetch()} />;
  return <ClientForm key={existing.data?.clientId ?? 'new'} client={existing.data} />;
}

function ClientForm({ client }: { client?: Client }) {
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const toast = useToast();
  const formRef = useRef<HTMLFormElement>(null);
  const [values, setValues] = useState<ClientProfile>(client ? toProfile(client) : EMPTY);
  const [version, setVersion] = useState(client?.recordVersion ?? 0);
  const [localErrors, setLocalErrors] = useState<Record<string, string>>({});
  const [latest, setLatest] = useState<Client | null>(null);
  // The full NRIC/FIN is never returned, so an edit cannot prefill it: it is typed afresh, and only to change it.
  const [nric, setNric] = useState('');
  const [changingNric, setChangingNric] = useState(!client);

  const save = useMutation({
    mutationFn: (profile: ClientProfileInput) =>
      client ? clientManagement.update(client.clientId, profile, version) : clientManagement.create(profile),
    onSuccess: (saved) => {
      queryClient.setQueryData(['clients', saved.clientId], saved);
      void queryClient.invalidateQueries({ queryKey: ['clients'] });
      toast(client ? 'Client profile saved.' : `${saved.firstName} ${saved.lastName} created. Verify them to activate the profile.`);
      navigate(`/app/clients/${saved.clientId}`);
    },
    onError: async (error) => {
      if (client && isCode(error, 'stale-version')) {
        setLatest(await clientManagement.get(client.clientId));
      }
    },
  });

  const errors = { ...fieldErrorMap(save.error), ...localErrors };

  // biome-ignore lint/correctness/useExhaustiveDependencies: re-run whenever a new set of errors is shown, to focus the first invalid field
  useEffect(() => {
    const first = formRef.current?.querySelector<HTMLElement>('[aria-invalid="true"]');
    first?.focus();
  }, [save.error, localErrors]);

  const set = (key: keyof ClientProfile) => (e: { target: { value: string } }) => {
    setValues((v) => ({ ...v, [key]: e.target.value }));
    if (localErrors[key]) setLocalErrors(({ [key]: _, ...rest }) => rest);
  };

  const onNricChange = (e: { target: { value: string } }) => {
    setNric(e.target.value);
    if (localErrors.nric) setLocalErrors(({ nric: _, ...rest }) => rest);
  };

  function onSubmit(e: FormEvent) {
    e.preventDefault();
    const found = validate(values);
    const problem = changingNric ? nricProblem(nric) : null;
    if (problem) found.nric = problem;
    setLocalErrors(found);
    if (Object.keys(found).length) return;
    save.mutate({
      ...values,
      email: values.email.trim(),
      phoneNumber: values.phoneNumber.replace(/\s+/g, ''),
      ...(changingNric ? { nric: normalizeNric(nric) } : {}),
    });
  }

  const name = client ? `${client.firstName} ${client.lastName}` : 'New client';
  const changedFields = latest ? (Object.keys(FIELD_LABELS) as Array<keyof ClientProfile>).filter((k) => latest[k] !== values[k]) : [];

  return (
    <>
      <TopBar
        crumbs={[
          { label: 'Clients', to: '/app/clients' },
          ...(client ? [{ label: name, to: `/app/clients/${client.clientId}` }] : []),
          { label: client ? 'Edit' : 'Create' },
        ]}
      />
      <PageHeader
        title={client ? `Edit ${name}` : 'Create client'}
        description={
          client
            ? 'Edits keep the current verification status. Saving uses the version you loaded, so concurrent changes are never overwritten.'
            : 'The record is assigned to you and the Singapore legal entity. New clients start inactive until verified.'
        }
      />

      <form ref={formRef} onSubmit={onSubmit} noValidate className="max-w-4xl space-y-6">
        {latest && (
          <Notice tone="amber" icon={<GitCompareArrows className="size-4" />}>
            <p className="font-semibold">Another request changed this profile (now v{latest.recordVersion}).</p>
            {changedFields.length ? (
              <ul className="mt-2 space-y-1">
                {changedFields.map((k) => (
                  <li key={k} className="text-[12px]">
                    <span className="font-semibold">{FIELD_LABELS[k]}:</span> saved “{latest[k]}”, yours “{values[k]}”
                  </li>
                ))}
              </ul>
            ) : (
              <p className="mt-1">Your values already match the latest saved profile.</p>
            )}
            <div className="mt-3 flex flex-wrap gap-2">
              <Button
                size="sm"
                onClick={() => {
                  setValues(toProfile(latest));
                  setVersion(latest.recordVersion);
                  setLatest(null);
                  save.reset();
                }}
              >
                Discard mine, load latest
              </Button>
              <Button
                size="sm"
                variant="primary"
                onClick={() => {
                  setVersion(latest.recordVersion);
                  setLatest(null);
                  save.reset();
                }}
              >
                Keep my edits on v{latest.recordVersion}
              </Button>
            </div>
          </Notice>
        )}
        {save.error != null && !latest && <ErrorPanel error={save.error} />}

        <Card className="p-6">
          <h2 className="eyebrow mb-4">Identity</h2>
          <div className="grid gap-4 sm:grid-cols-2">
            <TextField
              label="First name"
              autoComplete="off"
              value={values.firstName}
              onChange={set('firstName')}
              error={errors.firstName}
              maxLength={50}
            />
            <TextField
              label="Last name"
              autoComplete="off"
              value={values.lastName}
              onChange={set('lastName')}
              error={errors.lastName}
              maxLength={50}
            />
            <TextField
              label="Date of birth"
              type="date"
              value={values.dateOfBirth}
              onChange={set('dateOfBirth')}
              error={errors.dateOfBirth}
              hint="Client must be 18–100 years old."
              mono
            />
            <SelectField
              label="Gender"
              value={values.gender}
              onChange={set('gender')}
              error={errors.gender}
              placeholder="Select…"
              options={GENDERS}
            />
            {changingNric ? (
              <div className="sm:col-span-2">
                <TextField
                  label="NRIC/FIN"
                  autoComplete="off"
                  inputMode="text"
                  autoCapitalize="characters"
                  spellCheck={false}
                  value={nric}
                  onChange={onNricChange}
                  onBlur={() => {
                    const problem = nric ? nricProblem(nric) : null;
                    if (problem) setLocalErrors((current) => ({ ...current, nric: problem }));
                  }}
                  error={errors.nric}
                  hint={
                    client
                      ? 'Enter the new number in full. Unique within the legal entity; only the last four characters are shown afterwards.'
                      : 'S, T, F, G or M, seven digits and a check letter. Unique within the legal entity; only the last four characters are shown afterwards.'
                  }
                  maxLength={20}
                  mono
                />
                {client && (
                  <Button
                    size="sm"
                    className="mt-2"
                    onClick={() => {
                      setChangingNric(false);
                      setNric('');
                      setLocalErrors(({ nric: _, ...rest }) => rest);
                    }}
                  >
                    Keep {client.nricMasked ? 'the current number' : 'it unrecorded'}
                  </Button>
                )}
              </div>
            ) : (
              <div className="sm:col-span-2">
                <p className="mb-1.5 text-xs font-medium text-ink-secondary">NRIC/FIN</p>
                <div className="flex flex-wrap items-center gap-3">
                  <span className="font-mono text-sm">{client?.nricMasked ?? 'Not recorded'}</span>
                  <Button size="sm" onClick={() => setChangingNric(true)}>
                    {client?.nricMasked ? 'Change NRIC/FIN' : 'Record NRIC/FIN'}
                  </Button>
                </div>
              </div>
            )}
          </div>
        </Card>

        <Card className="p-6">
          <h2 className="eyebrow mb-4">Contact</h2>
          <div className="grid gap-4 sm:grid-cols-2">
            <TextField
              label="Email"
              type="email"
              autoComplete="off"
              value={values.email}
              onChange={set('email')}
              error={errors.email}
              hint="Unique within the legal entity."
            />
            <TextField
              label="Phone number"
              type="tel"
              autoComplete="off"
              value={values.phoneNumber}
              onChange={set('phoneNumber')}
              error={errors.phoneNumber}
              hint="Country-code form, unique within the legal entity."
              mono
            />
          </div>
        </Card>

        <Card className="p-6">
          <h2 className="eyebrow mb-4">Residential address</h2>
          <div className="grid gap-4 sm:grid-cols-2">
            <TextField
              className="sm:col-span-2"
              label="Address"
              value={values.address}
              onChange={set('address')}
              error={errors.address}
              maxLength={100}
            />
            <TextField label="City" value={values.city} onChange={set('city')} error={errors.city} />
            <TextField
              label="Postal code"
              inputMode="numeric"
              value={values.postalCode}
              onChange={set('postalCode')}
              error={errors.postalCode}
              maxLength={6}
              mono
            />
            <TextField label="State" value={values.state} readOnly error={errors.state} hint="Fixed for the Singapore deployment." />
            <TextField label="Country" value={values.country} readOnly error={errors.country} hint="Fixed for the Singapore deployment." />
          </div>
        </Card>

        <div className="flex justify-end gap-2">
          <Button onClick={() => navigate(client ? `/app/clients/${client.clientId}` : '/app/clients')}>Cancel</Button>
          <Button type="submit" variant="primary" loading={save.isPending} disabled={Boolean(latest)}>
            {client ? 'Save changes' : 'Create client'}
          </Button>
        </div>
      </form>
    </>
  );
}
