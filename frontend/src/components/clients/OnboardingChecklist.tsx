import { Check, Circle, Sparkles } from 'lucide-react';
import type { Client } from '@/api/types';
import { Button, ButtonLink } from '@/components/ui/Button';
import { Card } from '@/components/ui/Card';
import { ErrorPanel } from '@/components/ui/misc';

export function OnboardingChecklist({
  client,
  accountCount,
  accountError,
  onVerify,
}: {
  client: Client;
  accountCount?: number;
  accountError?: unknown;
  onVerify: () => void;
}) {
  const profileReady = Boolean(
    client.firstName && client.lastName && client.dateOfBirth && client.email && client.phoneNumber && client.address && client.postalCode,
  );
  const approved = client.verificationStatus === 'APPROVED';
  const eligible = approved && client.lifecycle === 'ACTIVE';
  const accountReady = accountCount !== undefined && accountCount > 0;
  const completed = Number(profileReady) + Number(approved) + Number(accountReady);
  return (
    <div className="grid items-start gap-5 xl:grid-cols-[1.6fr_1fr]">
      <Card>
        <div className="border-b border-line p-5">
          <div className="flex justify-between gap-3">
            <h2 className="font-semibold">Onboarding checklist</h2>
            <span className="text-xs text-ink-secondary">{completed} of 3 steps complete</span>
          </div>
          <div className="mt-4 h-1.5 overflow-hidden rounded-full bg-container-low">
            <div
              className="h-full rounded-full bg-brand transition-[width] duration-300 ease-out"
              style={{ width: `${(completed / 3) * 100}%` }}
            />
          </div>
        </div>
        <div className="divide-y divide-line-subtle">
          {[
            {
              title: 'Client profile',
              description: 'Personal details, contact information and residential address.',
              done: profileReady,
              action: (
                <ButtonLink size="sm" to={`/app/clients/${client.clientId}/edit`}>
                  Review profile
                </ButtonLink>
              ),
            },
            {
              title: 'Identity verification',
              description: approved
                ? 'Client identity has been approved.'
                : client.verificationStatus === 'REJECTED'
                  ? 'Resolve the recorded identity mismatch before continuing.'
                  : 'Review identity evidence and record your verification decision.',
              done: approved,
              action: (
                <div className="flex flex-wrap gap-2">
                  <ButtonLink size="sm" to={`/app/cases/verification?client=${client.clientId}`}>
                    Analyse NRIC
                  </ButtonLink>
                  {!approved && (
                    <Button size="sm" onClick={onVerify}>
                      Verify client
                    </Button>
                  )}
                </div>
              ),
            },
            {
              title: 'Account setup',
              description: accountReady
                ? `${accountCount} account records linked to this client.`
                : accountCount === undefined
                  ? 'Checking account records…'
                  : eligible
                    ? 'Client is eligible. Open an account to complete the relationship.'
                    : 'Available after identity approval and client activation.',
              done: accountReady,
              action: eligible ? (
                <ButtonLink size="sm" to={`/app/clients/${client.clientId}/accounts/new`}>
                  Open account
                </ButtonLink>
              ) : (
                <span className="text-xs text-ink-muted">Awaiting verification</span>
              ),
            },
          ].map((step) => (
            <div key={step.title} className="flex gap-3 p-5">
              <span
                className={`mt-0.5 flex size-6 shrink-0 items-center justify-center rounded-full ${step.done ? 'bg-emerald-50 text-emerald-700' : 'bg-container-low text-ink-muted'}`}
              >
                {step.done ? <Check className="size-3.5" /> : <Circle className="size-3.5" />}
              </span>
              <div>
                <h3 className="text-sm font-semibold">{step.title}</h3>
                <p className="mt-1 text-xs leading-5 text-ink-secondary">{step.description}</p>
                <div className="mt-3">{step.action}</div>
              </div>
            </div>
          ))}
        </div>
        {accountError != null && <ErrorPanel error={accountError} className="m-4" />}
        <div className="border-t border-line p-5">
          <p className="text-xs leading-5 text-ink-secondary">Need help analysing a document pack or spreadsheet?</p>
          <ButtonLink className="mt-2" size="sm" to="/app/cases/analysis">
            Preview evidence analysis
          </ButtonLink>
        </div>
      </Card>
      <aside className="rounded-lg border border-line bg-subtle p-5">
        <Sparkles className="mb-4 size-5 text-ink-muted" />
        <p className="text-[10px] font-semibold uppercase tracking-widest text-ink-muted">Smart Case Desk · Onboarding</p>
        <h2 className="mt-2 text-base font-semibold">Start with the full picture</h2>
        <p className="mt-2 text-[13px] leading-6 text-ink-secondary">
          Capture onboarding manually or from a sample Gmail application. The prepared case shows its checks, missing information and draft
          reply.
        </p>
        <ButtonLink className="mt-5" to="/app/cases/onboarding">
          Open onboarding applications
        </ButtonLink>
        <p className="mt-3 text-xs text-ink-muted">Drafts support your review. Verification stays with you.</p>
      </aside>
    </div>
  );
}
