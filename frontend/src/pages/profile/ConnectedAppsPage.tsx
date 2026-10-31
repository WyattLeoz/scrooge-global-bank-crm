import { useCallback, useEffect, useState } from 'react';
import { useSearchParams } from 'react-router-dom';
import type { MailboxStatus, MeetingSources } from '@/api/clientRequests';
import { useMailboxApi, useMeetingSourcesApi } from '@/api/useCasesApi';
import { ConnectorList } from '@/components/cases/ConnectorList';
import { landingNotices } from '@/components/cases/connectors';
import { TopBar } from '@/components/layout/TopBarSlot';
import { Card, PageHeader } from '@/components/ui/Card';
import { Notice } from '@/components/ui/misc';

/** The accounts the CRM reads on the agent's behalf. Google's consent screen returns here through the inbox. */
export function ConnectedAppsPage() {
  const mailboxApi = useMailboxApi();
  const sourcesApi = useMeetingSourcesApi();
  const [params] = useSearchParams();
  const [mailbox, setMailbox] = useState<MailboxStatus | null>(null);
  const [sources, setSources] = useState<MeetingSources | null>(null);

  const reload = useCallback(() => {
    mailboxApi
      .status()
      .then(setMailbox)
      .catch(() => setMailbox(null));
    sourcesApi
      .status()
      .then(setSources)
      .catch(() => setSources(null));
  }, [mailboxApi, sourcesApi]);

  useEffect(reload, [reload]);

  const landing = landingNotices(params.get('gmail'), params.get('calendar'), mailbox?.state === 'CONNECTED');

  return (
    <>
      <TopBar crumbs={[{ label: 'My Account' }, { label: 'Connected apps' }]} />
      <PageHeader
        title="Connected apps"
        description="Accounts the CRM uses on your behalf. Only relevant client context is gathered from them."
      />
      <div className="mb-4 space-y-2 empty:hidden">
        {landing.map((notice) => (
          <Notice key={notice.text} tone={notice.tone}>
            {notice.text}
          </Notice>
        ))}
      </div>
      <Card className="px-5 py-1">
        <ConnectorList mailbox={mailbox} sources={sources} onChanged={reload} />
      </Card>
    </>
  );
}
