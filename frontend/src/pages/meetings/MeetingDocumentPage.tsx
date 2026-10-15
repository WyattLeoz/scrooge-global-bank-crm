import { useRef, useState } from 'react';
import { useNavigate, useParams } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Download, ExternalLink, RefreshCw } from 'lucide-react';
import { API_MODE } from '@/api/http';
import { meetingCopilot } from '@/api/meetingCopilot';
import type { GeneratedDocument } from '@/api/types';
import { SourceChip } from '@/components/meetings/SourceChip';
import { DocumentContent, documentStatus } from '@/components/meetings/DocumentContent';
import { printDocument } from '@/components/meetings/printDocument';
import { TopBar } from '@/components/layout/TopBarSlot';
import { Pill } from '@/components/ui/Badge';
import { Button, ButtonLink, buttonClass } from '@/components/ui/Button';
import { Card, PageHeader } from '@/components/ui/Card';
import { ErrorPanel, Notice, PageSkeleton } from '@/components/ui/misc';
import { useToast } from '@/components/ui/Toast';
import { formatDateTime, titleCase } from '@/lib/format';

/** Keeps edits local to one version; regeneration opens a new document without overwriting the old one. */
export function MeetingDocumentPage() {
  const { meetingId = '', documentId = '' } = useParams();
  return <MeetingDocument key={documentId} meetingId={meetingId} documentId={documentId} />;
}

function MeetingDocument({ meetingId, documentId }: { meetingId: string; documentId: string }) {
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const toast = useToast();
  const [editing, setEditing] = useState(false);
  const [draft, setDraft] = useState('');
  const [googleDocUrl, setGoogleDocUrl] = useState<string | null>(null);
  const contentRef = useRef<HTMLDivElement>(null);
  const doc = useQuery({ queryKey: ['documents', documentId], queryFn: () => meetingCopilot.getDocument(documentId) });
  const sources = useQuery({
    queryKey: ['documents', documentId, 'sources'],
    queryFn: () => meetingCopilot.documentSources(documentId),
    enabled: doc.isSuccess && doc.data.meetingId === meetingId,
  });
  const meeting = useQuery({
    queryKey: ['meetings', meetingId],
    queryFn: () => meetingCopilot.getMeeting(meetingId),
    enabled: doc.isSuccess && doc.data.meetingId === meetingId,
  });
  // The full text and details behind each source chip, so its preview is as rich as it is in the chat.
  const snapshot = useQuery({
    queryKey: ['meetings', meetingId, 'snapshot'],
    queryFn: () => meetingCopilot.latestSnapshot(meetingId),
    enabled: doc.isSuccess && doc.data.meetingId === meetingId,
  });
  const applyUpdate = (updated: GeneratedDocument) => {
    queryClient.setQueryData(['documents', updated.id], updated);
    void queryClient.invalidateQueries({ queryKey: ['meetings', meetingId] });
  };
  const edit = useMutation({
    mutationFn: () => meetingCopilot.editDocument(documentId, draft),
    onSuccess: (d) => {
      applyUpdate(d);
      setEditing(false);
      setGoogleDocUrl(null); // the exported Doc holds the pre-edit text
      toast('Draft saved.');
    },
  });
  const regenerate = useMutation({
    mutationFn: () => meetingCopilot.regenerateDocument(documentId),
    onSuccess: (d) => {
      applyUpdate(d);
      navigate(`/app/meetings/${meetingId}/documents/${d.id}`);
      toast('New version created. Your previous version is preserved.');
    },
  });
  const approve = useMutation({
    mutationFn: () => meetingCopilot.approveDocument(documentId),
    onSuccess: (d) => {
      applyUpdate(d);
      toast('Approved for use. Nothing has been sent.');
    },
  });
  const download = useMutation({
    mutationFn: () => meetingCopilot.downloadDocumentPdf(documentId),
    onSuccess: (blob) => {
      const url = URL.createObjectURL(blob);
      const link = document.createElement('a');
      link.href = url;
      link.download = `${doc.data?.kind.toLowerCase() ?? 'meeting-document'}-v${doc.data?.version ?? 1}.pdf`;
      link.click();
      setTimeout(() => URL.revokeObjectURL(url), 1000);
    },
  });
  const googleDocs = useMutation({
    mutationFn: () => meetingCopilot.exportDocumentToGoogleDocs(documentId),
    onSuccess: ({ url }) => {
      setGoogleDocUrl(url);
      toast('Copied to a Google Doc. Nothing has been sent to the client.');
    },
  });
  if (doc.isPending) return <PageSkeleton />;
  if (doc.isError) return <ErrorPanel error={doc.error} onRetry={() => void doc.refetch()} />;
  const d = doc.data;
  if (d.meetingId !== meetingId) return <Notice tone="rose">This document does not belong to this meeting.</Notice>;
  const canReview = d.status === 'READY_FOR_REVIEW' || d.status === 'NEEDS_REVIEW';
  const busy = edit.isPending || regenerate.isPending || approve.isPending;
  const error = edit.error ?? regenerate.error ?? approve.error ?? download.error ?? googleDocs.error;
  const printTitle = `${titleCase(d.kind)} - ${meeting.data?.title ?? 'Client meeting'}`;
  return (
    <>
      <TopBar
        crumbs={[
          { label: 'Meeting Prep', to: '/app/meetings' },
          { label: 'Chat', to: `/app/meetings/${meetingId}` },
          { label: titleCase(d.kind) },
        ]}
      />
      <PageHeader
        title={titleCase(d.kind)}
        description={`Version ${d.version} · Updated ${formatDateTime(d.updatedAt)}`}
        badges={<Pill tone={documentStatus(d.status).tone}>{documentStatus(d.status).label}</Pill>}
        actions={
          <>
            <ButtonLink to={`/app/meetings/${meetingId}`}>Back to chat</ButtonLink>
            <Button
              icon={<Download className="size-3.5" />}
              loading={download.isPending}
              disabled={editing || busy}
              onClick={() => {
                // Only a real service can render a PDF; without one, the browser's print dialog ("Save as PDF") does it.
                if (API_MODE !== 'mock') return download.mutate();
                if (!printDocument(printTitle, contentRef.current)) {
                  toast('Your browser blocked the print window. Allow pop-ups for this site and try again.');
                }
              }}
            >
              Download PDF
            </Button>
          </>
        }
      />
      <div className="mb-4">
        <Notice tone={d.status === 'APPROVED' ? 'emerald' : 'amber'}>
          {d.status === 'APPROVED'
            ? 'Approved by the agent. This document has not been sent to the client.'
            : 'Draft for agent review. Verify the sources and edit the content before approving.'}
        </Notice>
      </div>
      {error && <ErrorPanel className="mb-4" error={error} />}
      <div className="grid items-start gap-4 xl:grid-cols-[minmax(0,1fr)_280px]">
        <Card className="min-w-0 p-5 sm:p-8">
          <div className="mb-6 border-b border-line pb-5">
            <h2 className="text-lg font-semibold">{titleCase(d.kind)}</h2>
            <p className="mt-1 text-[13px] text-ink-secondary">{meeting.data?.title ?? 'Client meeting'}</p>
          </div>
          {editing ? (
            <>
              <label htmlFor="document-body" className="mb-2 block text-sm font-medium">
                Document content
              </label>
              <textarea
                id="document-body"
                value={draft}
                onChange={(e) => setDraft(e.target.value)}
                rows={18}
                disabled={busy}
                className="w-full rounded-lg border border-line p-3 text-[13px] leading-relaxed focus-visible:outline-2 focus-visible:outline-slate-900"
              />
              <div className="mt-3 flex gap-2">
                <Button variant="primary" loading={edit.isPending} disabled={busy || !draft.trim()} onClick={() => edit.mutate()}>
                  Save edit
                </Button>
                <Button
                  disabled={busy}
                  onClick={() => {
                    setEditing(false);
                    edit.reset();
                  }}
                >
                  Cancel
                </Button>
              </div>
            </>
          ) : (
            <div ref={contentRef}>
              <DocumentContent body={d.body} />
            </div>
          )}
          {!editing && (
            <div className="mt-6 flex flex-wrap gap-2 border-t border-line pt-4">
              <Button
                disabled={!canReview || busy}
                onClick={() => {
                  setDraft(d.body);
                  setEditing(true);
                }}
              >
                Edit
              </Button>
              <Button
                icon={<RefreshCw className="size-3.5" />}
                disabled={busy || !(canReview || d.status === 'GENERATION_FAILED')}
                loading={regenerate.isPending}
                onClick={() => regenerate.mutate()}
              >
                Regenerate
              </Button>
              <Button variant="primary" disabled={!canReview || busy} loading={approve.isPending} onClick={() => approve.mutate()}>
                Approve
              </Button>
            </div>
          )}
          <p className="mt-4 text-xs text-ink-muted">
            Regeneration creates a new version. Previous drafts and your edits remain available from the chat.
          </p>
        </Card>
        <div className="min-w-0 space-y-4">
          <Card className="p-5">
            <h2 className="mb-3 text-sm font-semibold">Sources used</h2>
            {sources.isPending ? (
              <PageSkeleton />
            ) : sources.isError ? (
              <ErrorPanel error={sources.error} onRetry={() => void sources.refetch()} />
            ) : sources.data.items.length === 0 ? (
              <p className="text-[13px] text-ink-secondary">No sources recorded.</p>
            ) : (
              <div className="flex flex-wrap gap-2">
                {sources.data.items.map((s) => {
                  const item = snapshot.data?.items.find((i) => i.sourceKind === s.sourceKind && i.sourceRef === s.sourceRef);
                  return (
                    <SourceChip
                      key={s.id}
                      sourceType={s.sourceKind}
                      title={s.title}
                      timestamp={s.occurredAt}
                      sourceUrl={s.sourceUrl}
                      content={item?.content}
                      detail={item?.detail}
                      clientId={meeting.data?.clientId}
                    />
                  );
                })}
              </div>
            )}
          </Card>
          <Card className="p-5">
            <h2 className="mb-2 text-sm font-semibold">Export</h2>
            <p className="text-[13px] leading-relaxed text-ink-secondary">Download the current saved version as a PDF.</p>
            {googleDocUrl ? (
              <a className={buttonClass('secondary', 'md', 'mt-3')} href={googleDocUrl} target="_blank" rel="noopener noreferrer">
                <ExternalLink className="size-3.5" aria-hidden />
                Open Google Doc
              </a>
            ) : (
              <Button className="mt-3" loading={googleDocs.isPending} disabled onClick={() => googleDocs.mutate()}>
                Save to Google Docs
              </Button>
            )}
            <p className="mt-2 text-xs text-ink-muted">Google Docs export is a preview and is not supported by the current backend.</p>
          </Card>
        </div>
      </div>
    </>
  );
}
