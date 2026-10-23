import { useEffect, useRef, useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { outreach } from '@/api/outreach';
import { ApiError, API_MODE } from '@/api/http';
import type { CampaignAdmin, CampaignDefinition, CampaignKind, Product } from '@/api/outreachTypes';
import { useIdempotencyKey } from '@/lib/useIdempotencyKey';
import { criteriaPointer, newCondition, sgtInput } from '@/lib/outreachForm';
import { label, options, products } from '@/lib/outreachLabels';
import { formatDateTime } from '@/lib/format';
import { Button, ButtonLink } from '@/components/ui/Button';
import { SelectField, TextField } from '@/components/ui/Field';
import { Dialog } from '@/components/ui/Dialog';
import { Notice, EmptyState } from '@/components/ui/misc';
import { Frame, OutreachError, QueryView, Section, Status } from '@/components/outreach/shared';
import { CriteriaBuilder, ConditionEditor } from '@/components/outreach/CriteriaBuilder';
import { StatsPanel } from '@/components/outreach/StatsPanel';
export function CampaignAdminListPage() {
  const query = useQuery({ queryKey: ['outreach', 'admin', 'campaigns'], queryFn: outreach.adminCampaigns });
  return (
    <Frame
      title="Campaign admin"
      description="Manage targeting, campaign lifecycle and outreach results."
      actions={
        <ButtonLink variant="primary" to="/app/outreach/admin/campaigns/new">
          New campaign
        </ButtonLink>
      }
    >
      <QueryView query={query}>
        {(rows) => (
          <div className="outreach-table">
            <table>
              <caption className="sr-only">Campaign administration</caption>
              <thead>
                <tr>
                  <th scope="col">Campaign</th>
                  <th scope="col">Status</th>
                  <th scope="col">Memberships</th>
                  <th scope="col">Updated</th>
                </tr>
              </thead>
              <tbody>
                {rows.map((c) => (
                  <tr key={c.campaignId}>
                    <td data-label="Campaign">
                      <Link className="font-semibold hover:underline" to={`/app/outreach/admin/campaigns/${c.campaignId}`}>
                        {c.name}
                      </Link>
                      <p>
                        {label(c.kind)} · {label(c.product)} · Cap {c.attemptCap}
                      </p>
                      <p className="font-mono text-xs">
                        {c.startDate} – {c.endDate ?? '—'}
                      </p>
                    </td>
                    <td data-label="Status">
                      <Status value={c.status} />
                    </td>
                    <td data-label="Memberships">
                      {Object.entries(c.membershipCounts).map(([k, v]) => (
                        <p key={k}>
                          {label(k)}: {v}
                        </p>
                      ))}
                    </td>
                    <td data-label="Updated" className="font-mono text-xs">
                      {formatDateTime(c.updatedAt)}
                      <p className="mt-1 break-all text-[11px] text-ink-muted">Created by {c.createdBy}</p>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
            {!rows.length && <EmptyState title="No campaigns yet" message="Create a campaign to define targeting and begin outreach." />}
          </div>
        )}
      </QueryView>
    </Frame>
  );
}
const blank = (): CampaignDefinition => ({
  name: '',
  description: '',
  kind: 'SALES',
  product: 'FIXED_DEPOSIT',
  startDate: sgtInput().slice(0, 10),
  endDate: null,
  attemptCap: 3,
  criteria: { all: [newCondition()] },
  productFit: [],
  controlShare: null,
});
function definition(c: CampaignAdmin): CampaignDefinition {
  return {
    name: c.name,
    description: c.description,
    kind: c.kind,
    product: c.product,
    startDate: c.startDate,
    endDate: c.endDate,
    attemptCap: c.attemptCap,
    criteria: c.criteria,
    productFit: c.productFit,
    controlShare: null,
    recordVersion: c.recordVersion,
  };
}
export function CampaignEditorPage() {
  const { campaignId } = useParams();
  const query = useQuery({
    queryKey: ['outreach', 'admin', campaignId],
    queryFn: () => outreach.adminCampaign(campaignId!),
    enabled: !!campaignId,
  });
  return (
    <Frame
      title={campaignId ? 'Edit campaign' : 'New campaign'}
      description="Define the campaign, review targeting and manage its lifecycle."
    >
      {campaignId ? (
        <QueryView query={query}>{(c) => <Editor key={`${c.campaignId}-${c.recordVersion}`} initial={c} />}</QueryView>
      ) : (
        <Editor />
      )}
    </Frame>
  );
}
function Editor({ initial }: { initial?: CampaignAdmin }) {
  const [form, setForm] = useState<CampaignDefinition>(() => (initial ? definition(initial) : blank())),
    [previewBody, setPreviewBody] = useState(form),
    [error, setError] = useState<unknown>(),
    [saved, setSaved] = useState(false),
    [pending, setPending] = useState(false),
    [confirm, setConfirm] = useState<'activate' | 'end' | null>(null);
  const cache = useQueryClient(),
    navigate = useNavigate(),
    key = useIdempotencyKey(),
    lock = useRef(false);
  useEffect(() => {
    const timer = setTimeout(() => setPreviewBody(form), 600);
    return () => clearTimeout(timer);
  }, [form]);
  const preview = useQuery({
    queryKey: ['outreach', 'admin', 'preview', previewBody.kind, previewBody.product, previewBody.criteria, previewBody.productFit],
    queryFn: () =>
      outreach.preview({
        kind: previewBody.kind,
        product: previewBody.product,
        criteria: previewBody.criteria,
        productFit: previewBody.productFit,
      }),
    retry: false,
  });
  const change = useMutation({
    mutationFn: (action: 'activate' | 'pause' | 'end') => outreach[action](initial!.campaignId),
    onSuccess: async () => {
      setConfirm(null);
      await cache.invalidateQueries({ queryKey: ['outreach'] });
    },
  });
  const set = (patch: Partial<CampaignDefinition>) => {
    setForm({ ...form, ...patch });
    setError(undefined);
    setSaved(false);
  };
  const problem = error instanceof ApiError ? error : preview.error instanceof ApiError ? preview.error : null,
    pointer = criteriaPointer(problem?.pointer);
  const fieldError = (name: string) => problem?.fieldErrors.find((f) => f.field === name)?.message;
  async function save() {
    if (lock.current) return;
    lock.current = true;
    setPending(true);
    setError(undefined);
    try {
      const result = initial
        ? await outreach.updateCampaign(initial.campaignId, form)
        : await outreach.createCampaign(form, key.current(form));
      key.settle();
      setSaved(true);
      await cache.invalidateQueries({ queryKey: ['outreach'] });
      if (!initial) navigate(`/app/outreach/admin/campaigns/${result.campaignId}`);
    } catch (e) {
      key.settle(e);
      setError(e);
    } finally {
      lock.current = false;
      setPending(false);
    }
  }
  return (
    <div className="grid items-start gap-5 xl:grid-cols-3">
      <form
        className="space-y-5 xl:col-span-2"
        onSubmit={(e) => {
          e.preventDefault();
          void save();
        }}
      >
        <Section title="Campaign definition">
          {initial && <Status value={initial.status} />}
          <fieldset disabled={pending || (error instanceof ApiError && error.isUncertain)} className="grid gap-4 sm:grid-cols-2">
            <TextField
              label="Name"
              required
              minLength={1}
              maxLength={120}
              error={fieldError('name')}
              value={form.name}
              onChange={(e) => set({ name: e.target.value })}
            />
            <TextField
              label="Description"
              error={fieldError('description')}
              maxLength={500}
              value={form.description ?? ''}
              onChange={(e) => set({ description: e.target.value })}
            />
            <SelectField
              label="Kind"
              error={fieldError('kind')}
              value={form.kind}
              options={options(['SALES', 'LIFECYCLE'])}
              onChange={(e) => set({ kind: e.target.value as CampaignKind, product: e.target.value === 'SALES' ? 'FIXED_DEPOSIT' : null })}
            />
            {form.kind === 'SALES' && (
              <SelectField
                label="Product"
                error={fieldError('product')}
                value={form.product ?? ''}
                options={options(products)}
                onChange={(e) => set({ product: e.target.value as Product })}
              />
            )}
            <TextField
              label="Start date"
              error={fieldError('startDate')}
              type="date"
              required
              value={form.startDate}
              onChange={(e) => set({ startDate: e.target.value })}
            />
            <TextField
              label="End date"
              required={form.kind === 'SALES'}
              hint={form.kind === 'SALES' ? 'Required for sales campaigns' : 'Optional for lifecycle campaigns'}
              error={fieldError('endDate')}
              type="date"
              min={form.startDate}
              value={form.endDate ?? ''}
              onChange={(e) => set({ endDate: e.target.value || null })}
            />
            <TextField
              label="Attempt cap"
              error={fieldError('attemptCap')}
              type="number"
              min={1}
              max={10}
              required
              value={form.attemptCap}
              onChange={(e) => set({ attemptCap: Number(e.target.value) })}
            />
          </fieldset>
        </Section>
        <fieldset disabled={pending || (error instanceof ApiError && error.isUncertain)} className="space-y-5">
          <Section title="Eligibility criteria">
            <CriteriaBuilder
              conditions={form.criteria.all}
              onChange={(all) => set({ criteria: { all } })}
              errorIndex={pointer && !pointer.productFit ? pointer.index : undefined}
              errorControl={pointer?.control}
              error={problem?.detail}
            />
          </Section>
          <Section title="Product fit">
            <p className="text-sm text-ink-secondary">Each matching rule adds 10 priority points. Maximum two rules.</p>
            {form.productFit?.map((fit, i) => (
              <div key={i} className="space-y-3 border-b border-line pb-4">
                <TextField
                  label={`Fit ${i + 1} label`}
                  required
                  minLength={1}
                  maxLength={80}
                  value={fit.label}
                  onChange={(e) => set({ productFit: form.productFit?.map((f, n) => (n === i ? { ...f, label: e.target.value } : f)) })}
                />
                <ConditionEditor
                  prefix={`Fit ${i + 1}`}
                  value={fit.condition}
                  error={pointer?.productFit && pointer.index === i ? problem?.detail : undefined}
                  errorControl={pointer?.control}
                  onChange={(condition) => set({ productFit: form.productFit?.map((f, n) => (n === i ? { ...f, condition } : f)) })}
                />
                <Button onClick={() => set({ productFit: form.productFit?.filter((_, n) => n !== i) })}>Remove fit {i + 1}</Button>
              </div>
            ))}
            <Button
              disabled={(form.productFit?.length ?? 0) >= 2}
              onClick={() => set({ productFit: [...(form.productFit ?? []), { label: '', condition: newCondition() }] })}
            >
              Add product fit
            </Button>
          </Section>
        </fieldset>
        {error != null && <OutreachError error={error} />}{' '}
        {error instanceof ApiError && error.code === 'stale-version' && (
          <Button onClick={() => void cache.invalidateQueries({ queryKey: ['outreach', 'admin', initial?.campaignId] })}>Reload</Button>
        )}
        {saved && <Notice tone="emerald">Campaign saved.</Notice>}
        <Button type="submit" variant="primary" loading={pending}>
          {error instanceof ApiError && error.isUncertain ? 'Retry same request' : initial ? 'Save campaign' : 'Create draft'}
        </Button>
      </form>
      <aside className="space-y-5">
        <Section title="Live preview">
          {API_MODE === 'mock' && (
            <p className="text-xs text-ink-legal">Sample preview counts are fixed. Connected mode evaluates your targeting edits.</p>
          )}
          {JSON.stringify(form) !== JSON.stringify(previewBody) && <p role="status">Updating preview…</p>}
          <QueryView query={preview}>
            {(p) => (
              <>
                <p className="font-mono text-lg">
                  {p.matching} of {p.evaluated} clients match
                </p>
                {[
                  ['By state', p.byState],
                  ['By agent', p.byAgent],
                  ['By tier', p.byTier],
                ].map(([title, counts]) => (
                  <div key={String(title)}>
                    <h3 className="mb-2 text-xs font-semibold">{String(title)}</h3>
                    {Object.entries(counts).map(([k, v]) => (
                      <p className="flex justify-between gap-2 text-xs" key={k}>
                        <span className="break-all">{label(k)}</span>
                        <span className="font-mono">{v}</span>
                      </p>
                    ))}
                  </div>
                ))}
                {p.topExcludingCondition && (
                  <p className="text-xs">
                    Most restrictive: '{p.topExcludingCondition.condition}' excludes {p.topExcludingCondition.excluded}
                  </p>
                )}
              </>
            )}
          </QueryView>
        </Section>
        {initial && (
          <Section title="Campaign lifecycle">
            <ButtonLink to={`/app/outreach/admin/campaigns/${initial.campaignId}/stats`}>View statistics</ButtonLink>
            <div className="flex flex-wrap gap-2">
              {['DRAFT', 'PAUSED'].includes(initial.status) && (
                <Button disabled={change.isPending} onClick={() => setConfirm('activate')}>
                  Activate
                </Button>
              )}
              {initial.status === 'ACTIVE' && (
                <Button loading={change.isPending} onClick={() => change.mutate('pause')}>
                  Pause
                </Button>
              )}
              {['ACTIVE', 'PAUSED'].includes(initial.status) && (
                <Button disabled={change.isPending} variant="danger" onClick={() => setConfirm('end')}>
                  End
                </Button>
              )}
            </div>
            {Object.entries(initial.membershipCounts).map(([k, v]) => (
              <p key={k} className="flex items-center justify-between gap-3 text-xs text-ink-secondary">
                <span>{label(k)}</span>
                <span className="font-mono tnum">{v}</span>
              </p>
            ))}
            {change.error && <OutreachError error={change.error} />}
          </Section>
        )}
      </aside>
      <Dialog
        open={!!confirm}
        title={confirm === 'activate' ? 'Activate campaign?' : 'End campaign?'}
        description={
          confirm === 'activate'
            ? 'The backend will evaluate memberships for this campaign.'
            : 'This campaign will stop accepting new campaign contacts.'
        }
        onClose={() => {
          if (!change.isPending) setConfirm(null);
        }}
        footer={
          <>
            <Button disabled={change.isPending} onClick={() => setConfirm(null)}>
              Cancel
            </Button>
            <Button variant="primary" loading={change.isPending} onClick={() => confirm && change.mutate(confirm)}>
              Confirm
            </Button>
          </>
        }
      />
    </div>
  );
}
export function CampaignStatsPage() {
  const { campaignId = '' } = useParams();
  return (
    <Frame title="Campaign statistics" description="Campaign performance, conversion rates and contact compliance.">
      <StatsPanel campaignId={campaignId} />
    </Frame>
  );
}
