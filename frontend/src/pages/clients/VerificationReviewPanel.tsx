import { useState, type FormEvent } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { ShieldCheck } from 'lucide-react';
import { clientManagement } from '@/api/client-management';
import type { ClientResponse, SubmitVerificationReviewRequest, VerificationReviewResponse } from '@/api/schema';
import { Pill } from '@/components/ui/Badge';
import { Button } from '@/components/ui/Button';
import { Card, DataRow } from '@/components/ui/Card';
import { Dialog } from '@/components/ui/Dialog';
import { SelectField, TextField } from '@/components/ui/Field';
import { CopyId, ErrorPanel, Notice } from '@/components/ui/misc';
import { Pagination } from '@/components/ui/Pagination';
import { useToast } from '@/components/ui/Toast';
import { fieldErrorMap, isCode } from '@/lib/errors';
import { formatDate, formatDateTime } from '@/lib/format';
import { useIdempotencyKey } from '@/lib/useIdempotencyKey';
import {
  emptyReview,
  FAILURE_REASONS,
  reasonLabel,
  resultLabel,
  reviewApplies,
  reviewRequest,
  REVIEW_METHODS,
  type ReviewForm,
} from './verification-review';

export function VerificationReviewPanel({ client }: { client: ClientResponse }) {
  const [open, setOpen] = useState(false);
  const [expanded, setExpanded] = useState(false);
  const [page, setPage] = useState(0);
  const latest = useQuery({
    queryKey: ['clients', client.clientId, 'reviews', 'latest'],
    queryFn: () => clientManagement.reviews(client.clientId, 0, 1),
  });
  const history = useQuery({
    queryKey: ['clients', client.clientId, 'reviews', page],
    queryFn: () => clientManagement.reviews(client.clientId, page, 10),
    enabled: expanded,
  });
  const approved = client.verificationStatus === 'APPROVED';
  const review = latest.data?.items[0];

  return (
    <Card className="mb-6 overflow-hidden">
      <div className="flex flex-wrap items-start justify-between gap-4 p-5">
        <div className="max-w-2xl">
          <h2 className="flex items-center gap-2 text-sm font-semibold text-ink">
            <ShieldCheck className="size-4 text-brand" aria-hidden /> Identity review
            <Pill tone={approved ? 'emerald' : 'amber'}>{approved ? 'Approved' : 'Review required'}</Pill>
          </h2>
          <p className="mt-2 text-[13px] text-ink-secondary">
            {approved
              ? 'This client is approved. Editing the profile requires a fresh identity review.'
              : 'Review identity evidence, record your findings and reference the check. A passing review approves this profile and enables account opening.'}
          </p>
          {latest.isPending && (
            <p className="mt-3 text-xs text-ink-muted" role="status">
              Loading review history…
            </p>
          )}
          {latest.isError && <ErrorPanel error={latest.error} onRetry={() => void latest.refetch()} className="mt-3" />}
          {latest.isSuccess && !review && (
            <p className="mt-3 text-xs text-ink-muted">
              {approved ? 'No manual review receipt is recorded for this legacy approval.' : 'No manual reviews recorded yet.'}
            </p>
          )}
          {review && (
            <p className="mt-3 flex flex-wrap items-center gap-1.5 text-xs text-ink-secondary">
              Latest review:
              <Pill tone={review.result === 'FAILED' ? 'rose' : 'emerald'}>{resultLabel(review.result)}</Pill>
              <span className="font-semibold">{reasonLabel(review.reasonCode)}</span>
              {' · '}
              {formatDateTime(review.reviewedAt)}
              {!reviewApplies(client, review) && ' · Historical profile'}
            </p>
          )}
        </div>
        {!approved && (
          <Button variant="primary" onClick={() => setOpen(true)}>
            Review verification
          </Button>
        )}
      </div>
      <div className="border-t border-line-subtle px-5 py-3">
        <Button size="sm" variant="ghost" aria-expanded={expanded} onClick={() => setExpanded((value) => !value)}>
          {expanded ? 'Hide review history' : 'View findings and history'}
        </Button>
        {expanded && (
          <div className="mt-3 space-y-3">
            {history.isPending && (
              <p role="status" className="text-xs text-ink-muted">
                Loading findings…
              </p>
            )}
            {history.isError && <ErrorPanel error={history.error} onRetry={() => void history.refetch()} />}
            {history.data?.items.length === 0 && <p className="text-[13px] text-ink-muted">No manual reviews recorded.</p>}
            {history.data?.items.map((item) => (
              <ReviewReceipt key={item.reviewId} client={client} review={item} />
            ))}
            {history.data && history.data.page.totalPages > 1 && (
              <Pagination
                noun="reviews"
                page={history.data.page.page}
                size={history.data.page.size}
                totalPages={history.data.page.totalPages}
                totalItems={history.data.page.totalElements}
                onPage={setPage}
              />
            )}
          </div>
        )}
      </div>
      {open && <ReviewDialog client={client} onClose={() => setOpen(false)} />}
    </Card>
  );
}

function ReviewReceipt({ client, review }: { client: ClientResponse; review: VerificationReviewResponse }) {
  return (
    <article className="rounded-xl border border-line-subtle bg-canvas p-4">
      <div className="mb-3 flex flex-wrap items-center justify-between gap-2">
        <h3 className="text-[13px] font-semibold text-ink">{reasonLabel(review.reasonCode)}</h3>
        <div className="flex flex-wrap items-center gap-2">
          <Pill tone={review.result === 'FAILED' ? 'rose' : 'emerald'}>{resultLabel(review.result)}</Pill>
          <Pill tone={reviewApplies(client, review) ? 'emerald' : 'slate'}>
            {reviewApplies(client, review) ? 'Current profile' : 'Historical profile'}
          </Pill>
        </div>
      </div>
      <dl>
        <DataRow label="Review method">{REVIEW_METHODS.find((method) => method.value === review.reviewMethod)?.label}</DataRow>
        <DataRow label="Evidence reference">{review.evidenceReference}</DataRow>
        <DataRow label="Reviewed by">
          <CopyId id={review.reviewedBy} prefix="usr_" />
        </DataRow>
        <DataRow label="Reviewed at">{formatDateTime(review.reviewedAt)}</DataRow>
        <DataRow label="Reviewed version">{review.profileVersion}</DataRow>
        <DataRow label="Identity evidence reviewed">{review.identityEvidenceReviewed ? 'Yes' : 'No'}</DataRow>
        <DataRow label="Name matches">{review.nameMatches ? 'Yes' : 'No'}</DataRow>
        <DataRow label="Date of birth matches">{review.dateOfBirthMatches ? 'Yes' : 'No'}</DataRow>
        <DataRow label="Reviewer attestation">{review.attested ? 'Confirmed' : 'Unconfirmed'}</DataRow>
      </dl>
    </article>
  );
}

function ReviewDialog({ client, onClose }: { client: ClientResponse; onClose: () => void }) {
  const queryClient = useQueryClient();
  const toast = useToast();
  // Freeze the reviewed snapshot even when a background fetch updates the parent profile.
  const [snapshot, setSnapshot] = useState(client);
  const [form, setForm] = useState<ReviewForm>(emptyReview);
  const [reloading, setReloading] = useState(false);
  const [reloadError, setReloadError] = useState<unknown>(null);
  const idempotency = useIdempotencyKey();
  const submit = useMutation({
    mutationFn: (body: SubmitVerificationReviewRequest) =>
      clientManagement.submitReview(snapshot.clientId, body, idempotency.current(body)),
    onError: (error) => idempotency.settle(error),
    onSuccess: async (receipt) => {
      idempotency.settle();
      // The receipt records a historical decision, so always read current state from the service.
      await queryClient.invalidateQueries({ queryKey: ['clients'] });
      toast(
        receipt.approvedAtSubmission ? 'Passing review recorded.' : 'Failed review recorded.',
        receipt.approvedAtSubmission ? 'success' : 'info',
      );
      onClose();
    },
  });
  const stale = isCode(submit.error, 'stale-version');
  const body = reviewRequest(form, snapshot.recordVersion);
  const errors = fieldErrorMap(submit.error);
  const close = () => {
    if (!submit.isPending && !reloading) onClose();
  };

  async function reload() {
    setReloading(true);
    setReloadError(null);
    try {
      const fresh = await queryClient.fetchQuery({
        queryKey: ['clients', snapshot.clientId],
        queryFn: () => clientManagement.get(snapshot.clientId),
        staleTime: 0,
      });
      setSnapshot(fresh);
      setForm(emptyReview());
      idempotency.settle();
      submit.reset();
      if (fresh.verificationStatus === 'APPROVED') onClose();
    } catch (error) {
      setReloadError(error);
    } finally {
      setReloading(false);
    }
  }

  function onSubmit(event: FormEvent) {
    event.preventDefault();
    if (body && !stale && !submit.isPending) submit.mutate(body);
  }

  const findings: Array<{ key: 'identityEvidenceReviewed' | 'nameMatches' | 'dateOfBirthMatches'; label: string }> = [
    { key: 'identityEvidenceReviewed', label: 'I reviewed the identity evidence' },
    { key: 'nameMatches', label: 'The name matches this profile' },
    { key: 'dateOfBirthMatches', label: 'The date of birth matches this profile' },
  ];

  return (
    <Dialog
      open
      scrollable
      onClose={close}
      title="Review identity verification"
      description="Record the review you performed. No identity documents are uploaded to the CRM."
      footer={
        <>
          <Button onClick={close} disabled={submit.isPending || reloading}>
            Cancel
          </Button>
          {stale ? (
            <Button variant="primary" loading={reloading} onClick={() => void reload()}>
              Reload latest profile
            </Button>
          ) : (
            <Button variant="primary" loading={submit.isPending} disabled={!body} onClick={() => body && submit.mutate(body)}>
              {form.result === 'FAILED' ? 'Record failed review' : 'Submit review and approve'}
            </Button>
          )}
        </>
      }
    >
      <form onSubmit={onSubmit} className="space-y-4">
        <dl className="rounded-xl border border-line-subtle bg-canvas px-3 py-2">
          <DataRow label="Client">
            {snapshot.firstName} {snapshot.lastName}
          </DataRow>
          <DataRow label="Date of birth">{formatDate(snapshot.dateOfBirth)}</DataRow>
          <DataRow label="Profile version">{snapshot.recordVersion}</DataRow>
        </dl>
        {submit.error != null && <ErrorPanel error={submit.error} />}
        {reloadError != null && <ErrorPanel error={reloadError} />}
        {stale && <Notice tone="amber">The profile changed. Reload it and review the evidence again before submitting.</Notice>}
        <fieldset disabled={submit.isPending || stale || reloading} className="space-y-4">
          <legend className="sr-only">Manual review findings</legend>
          <SelectField
            label="Review method"
            placeholder="Select how you reviewed"
            value={form.reviewMethod}
            options={REVIEW_METHODS}
            onChange={(event) => setForm({ ...form, reviewMethod: event.target.value as ReviewForm['reviewMethod'] })}
          />
          <TextField
            label="Evidence reference"
            value={form.evidenceReference}
            maxLength={120}
            error={errors.evidenceReference}
            hint="Use the check or case reference. Do not enter an identification number, a document link or personal details."
            onChange={(event) => setForm({ ...form, evidenceReference: event.target.value })}
          />
          <fieldset className="space-y-2.5 rounded-xl border border-line p-3">
            <legend className="px-1 text-xs font-semibold text-ink-secondary">Findings — check only what you confirmed</legend>
            {findings.map(({ key, label }) => (
              <label key={key} className="flex items-start gap-2 text-[13px] text-ink">
                <input
                  type="checkbox"
                  checked={form[key]}
                  className="mt-0.5 accent-brand"
                  onChange={(event) => setForm({ ...form, [key]: event.target.checked })}
                />
                {label}
              </label>
            ))}
          </fieldset>
          <SelectField
            label="Review result"
            placeholder="Select a result"
            value={form.result}
            options={[
              { value: 'PASSED', label: 'Passed' },
              { value: 'FAILED', label: 'Failed' },
            ]}
            onChange={(event) => setForm({ ...form, result: event.target.value as ReviewForm['result'], reasonCode: '' })}
          />
          {form.result === 'FAILED' && (
            <SelectField
              label="Reason"
              placeholder="Select a reason"
              value={form.reasonCode}
              options={FAILURE_REASONS}
              onChange={(event) => setForm({ ...form, reasonCode: event.target.value as ReviewForm['reasonCode'] })}
            />
          )}
          <label className="flex items-start gap-2 border-t border-line-subtle pt-3 text-[13px] font-medium text-ink">
            <input
              type="checkbox"
              checked={form.attested}
              className="mt-0.5 accent-brand"
              onChange={(event) => setForm({ ...form, attested: event.target.checked })}
            />
            I confirm these findings accurately reflect the review I performed.
          </label>
          <p className="text-xs text-ink-muted">
            A passing review requires every finding to be confirmed. A failed review requires an unconfirmed finding and a reason.
          </p>
        </fieldset>
        <button type="submit" className="sr-only" disabled={!body || stale || submit.isPending}>
          Submit review
        </button>
      </form>
    </Dialog>
  );
}
