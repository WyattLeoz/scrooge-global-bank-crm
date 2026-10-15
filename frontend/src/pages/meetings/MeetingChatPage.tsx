import { useEffect, useRef, useState, type FormEvent } from 'react';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { ArrowUp, Bot, FileText, Loader2, Mail, MessagesSquare, Receipt, User } from 'lucide-react';
import { meetingCopilot } from '@/api/meetingCopilot';
import type { ContextItem, ConversationMessage, DocumentKind } from '@/api/types';
import { ChatRail } from '@/components/meetings/ChatRail';
import { ContextMeter } from '@/components/meetings/ContextMeter';
import { SourceChip } from '@/components/meetings/SourceChip';
import { DocumentContent, documentStatus } from '@/components/meetings/DocumentContent';
import { TopBar } from '@/components/layout/TopBarSlot';
import { Pill } from '@/components/ui/Badge';
import { Button } from '@/components/ui/Button';
import { Card, DataRow } from '@/components/ui/Card';
import { Dialog } from '@/components/ui/Dialog';
import { ErrorPanel, Notice, PageSkeleton } from '@/components/ui/misc';
import { useToast } from '@/components/ui/Toast';
import { titleCase } from '@/lib/format';

const DOCUMENT_KINDS: DocumentKind[] = [
  'MEETING_BRIEF',
  'TALKING_POINTS',
  'FOLLOW_UP_EMAIL',
  'CLIENT_RECAP',
  'ACTION_ITEM_SUMMARY',
  'PROPOSAL_OUTLINE',
];

/** How many of a chat's latest messages are drawn at once; older ones load on request, so a chat can grow without limit. */
const PAGE_SIZE = 40;

/** "2 Oct, 2:00 pm" in Singapore time: enough for a side panel, without the seconds the tables show. */
function formatMeetingTime(iso: string) {
  return new Intl.DateTimeFormat('en-SG', {
    day: 'numeric',
    month: 'short',
    hour: 'numeric',
    minute: '2-digit',
    timeZone: 'Asia/Singapore',
  }).format(new Date(iso));
}

/** The quick actions sit above the composer as rounded pills. */
const PILL =
  'inline-flex h-9 items-center gap-2 rounded-md border border-line bg-white px-4 text-[13px] font-medium text-ink hover:bg-slate-50 focus-visible:outline-2 focus-visible:outline-slate-900 disabled:cursor-not-allowed disabled:opacity-50';

/** Resets unsent input when navigating to a different client's meeting. */
export function MeetingChatPage() {
  const { meetingId = '' } = useParams();
  return <MeetingChat key={meetingId} meetingId={meetingId} />;
}

function MeetingChat({ meetingId }: { meetingId: string }) {
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const toast = useToast();
  const [params, setParams] = useSearchParams();
  const [input, setInput] = useState('');
  const [shown, setShown] = useState(PAGE_SIZE);
  const [railOpen, setRailOpen] = useState(false);
  const conversation = useRef<HTMLDivElement>(null);
  const manageChats = true;

  const meeting = useQuery({ queryKey: ['meetings', meetingId], queryFn: () => meetingCopilot.getMeeting(meetingId) });
  const chats = useQuery({
    queryKey: ['meetings', meetingId, 'chats'],
    queryFn: () => meetingCopilot.listChats(meetingId),
    enabled: meeting.isSuccess,
  });
  const chatList = chats.data?.items ?? [];
  const active = chatList.find((c) => c.id === params.get('chat')) ?? chatList[0];
  const chatId = active?.id ?? null;
  const snapshot = useQuery({
    queryKey: ['meetings', meetingId, 'snapshot'],
    queryFn: () => meetingCopilot.latestSnapshot(meetingId),
    enabled: meeting.isSuccess,
  });
  const history = useQuery({
    queryKey: ['meetings', meetingId, 'chats', chatId, 'messages'],
    queryFn: () => meetingCopilot.history(meetingId, chatId as string),
    enabled: meeting.isSuccess && chatId !== null,
  });
  const refresh = () => void queryClient.invalidateQueries({ queryKey: ['meetings', meetingId] });
  const select = (id: string) => {
    setParams({ chat: id });
    setShown(PAGE_SIZE);
    setRailOpen(false);
  };
  // A client with no chats yet gets their first one when the first message is sent.
  const ensureChat = async () => chatId ?? (await meetingCopilot.createChat(meetingId)).id;

  const send = useMutation({
    mutationFn: async ({ content }: { content: string; fromInput: boolean }) =>
      meetingCopilot.sendMessage(meetingId, await ensureChat(), content),
    onSuccess: (_, variables) => {
      if (variables.fromInput) setInput('');
    },
    // A failed response may still have persisted a turn. Refresh before retrying.
    onSettled: refresh,
  });
  const prepare = useMutation({
    mutationFn: async () => meetingCopilot.sendMessage(meetingId, await ensureChat(), 'Prepare a meeting brief for this meeting.'),
    onSuccess: (reply) => promote.mutate(reply.id),
    onSettled: refresh,
  });
  const promote = useMutation({
    mutationFn: (messageId: string) => meetingCopilot.saveAsDocument(meetingId, messageId, 'MEETING_BRIEF'),
    onSuccess: (document) => {
      refresh();
      navigate(`/app/meetings/${meetingId}/documents/${document.id}`);
    },
  });
  const newChat = useMutation({
    mutationFn: () => meetingCopilot.createChat(meetingId),
    onSuccess: async (chat) => {
      await queryClient.invalidateQueries({ queryKey: ['meetings', meetingId, 'chats'] });
      select(chat.id);
      setInput('');
    },
  });
  const rename = useMutation({
    mutationFn: ({ id, title }: { id: string; title: string }) => meetingCopilot.renameChat(meetingId, id, title),
    onSettled: refresh,
  });
  const archive = useMutation({
    mutationFn: (id: string) => meetingCopilot.archiveChat(meetingId, id),
    onSuccess: (_, id) => {
      if (id === chatId) setParams({});
      toast('Chat archived.');
    },
    onSettled: refresh,
  });
  const busy = send.isPending || prepare.isPending || promote.isPending;

  const messages = history.data?.items ?? [];
  const hidden = Math.max(0, messages.length - shown);
  const visibleMessages = hidden > 0 ? messages.slice(-shown) : messages;
  const memoryTokens = Math.ceil(
    (messages.reduce((chars, m) => chars + m.content.length, 0) +
      (snapshot.data?.items ?? []).reduce((chars, i) => chars + i.content.length, 0)) /
      4,
  );

  // biome-ignore lint/correctness/useExhaustiveDependencies: also scroll to the latest message when a different chat is opened
  useEffect(() => {
    // Keep new turns visible inside the conversation without scrolling the whole page.
    if ((messages.length || busy) && conversation.current) conversation.current.scrollTop = conversation.current.scrollHeight;
  }, [chatId, messages.length, busy]);
  const submit = (event: Pick<FormEvent, 'preventDefault'>) => {
    event.preventDefault();
    if (input.trim() && !busy) send.mutate({ content: input.trim(), fromInput: true });
  };
  if (meeting.isPending) return <PageSkeleton />;
  if (meeting.isError) return <ErrorPanel error={meeting.error} onRetry={() => void meeting.refetch()} />;
  const m = meeting.data;
  const noChatYet = chats.isSuccess && chatId === null;
  const rail = (
    <ChatRail
      chats={chatList}
      activeId={chatId}
      creating={newChat.isPending}
      onSelect={select}
      onNew={() => newChat.mutate()}
      onRename={(id, title) => rename.mutate({ id, title })}
      onArchive={(id) => archive.mutate(id)}
    />
  );
  const intro = (
    <div className="py-10 text-center">
      <Bot className="mx-auto mb-3 size-7 text-ink-muted" aria-hidden />
      <h2 className="text-sm font-semibold">Get ready for your client meeting</h2>
      <p className="mx-auto mt-2 max-w-sm text-[13px] text-ink-secondary">
        Ask a question or choose an action below. The copilot gathers relevant context as you go.
      </p>
    </div>
  );
  return (
    <>
      <TopBar crumbs={[{ label: 'Meeting Prep', to: '/app/meetings' }, { label: m.title }]} />
      {/* The workspace has no title block of its own; the heading stays for screen readers. */}
      <h1 className="sr-only">{m.title}</h1>
      <div className="mb-3">
        <Notice>
          AI suggestions are drafts. Check the supporting sources before use. Transaction data is currently unavailable. Nothing is sent to
          the client.
        </Notice>
      </div>
      {manageChats && (
        <Dialog
          open={railOpen}
          onClose={() => setRailOpen(false)}
          title="Chats"
          description={`Your conversations about ${m.clientName ?? 'this client'}`}
        >
          {rail}
        </Dialog>
      )}
      <div
        className={`grid items-start gap-4 ${
          manageChats ? 'lg:grid-cols-[200px_minmax(0,1fr)] xl:grid-cols-[200px_minmax(0,1fr)_260px]' : 'xl:grid-cols-[minmax(0,1fr)_260px]'
        }`}
      >
        {manageChats && (
          <aside className="hidden overflow-y-auto rounded-lg border border-line bg-white p-3 lg:block lg:max-h-[calc(100dvh-13.5rem)]">
            {chats.isError ? <ErrorPanel error={chats.error} onRetry={() => void chats.refetch()} /> : rail}
          </aside>
        )}
        <Card className="flex min-w-0 flex-col overflow-hidden lg:h-[calc(100dvh-13.5rem)]">
          <div className="flex items-center justify-between gap-3 border-b border-line px-4 py-2.5">
            <div className="flex min-w-0 items-center gap-2">
              {manageChats && (
                <Button size="sm" className="lg:hidden" icon={<MessagesSquare className="size-3.5" />} onClick={() => setRailOpen(true)}>
                  Chats
                </Button>
              )}
              <p className="min-w-0 truncate text-[13px] font-semibold text-ink">
                {manageChats ? (active?.title ?? 'New chat') : 'Conversation'}
              </p>
            </div>
            <span className="shrink-0 text-xs text-ink-muted tnum">{messages.length} messages</span>
          </div>
          <div
            className="max-h-[60vh] min-h-64 space-y-4 overflow-y-auto p-4 sm:p-5 lg:max-h-none lg:min-h-0 lg:flex-1"
            ref={conversation}
            role="log"
            aria-label="Conversation"
            aria-live="polite"
          >
            {noChatYet ? (
              intro
            ) : history.isPending ? (
              <PageSkeleton />
            ) : history.isError ? (
              <ErrorPanel error={history.error} onRetry={() => void history.refetch()} />
            ) : (
              <>
                {messages.length === 0 && intro}
                {hidden > 0 && (
                  <div className="rounded-lg border border-line-subtle bg-slate-50/60 p-3 text-[13px]">
                    <p className="font-medium text-ink">Earlier in this chat · {hidden} messages</p>
                    <p className="mt-1 text-ink-secondary">
                      Earlier messages are available in this chat. Load them to review the full conversation.
                    </p>
                    <Button size="sm" className="mt-2" onClick={() => setShown((count) => count + PAGE_SIZE)}>
                      Show earlier messages
                    </Button>
                  </div>
                )}
                {visibleMessages.map((message) => (
                  <ChatBubble
                    key={message.id}
                    message={message}
                    meetingId={meetingId}
                    clientId={m.clientId}
                    context={snapshot.data?.items ?? []}
                  />
                ))}
              </>
            )}
            {busy && <p className="text-[13px] text-ink-muted">Copilot is preparing your draft…</p>}
          </div>
          {send.isError && <ErrorPanel className="m-4" error={send.error} />}
          {prepare.isError && <ErrorPanel className="m-4" error={prepare.error} />}
          {promote.isError && (
            <div className="m-4">
              <ErrorPanel error={promote.error} onRetry={() => promote.mutate(promote.variables)} />
              <p className="mt-2 text-xs text-ink-secondary">
                Your reply is still in the conversation. Retry saving it without generating again.
              </p>
            </div>
          )}
          <div className="border-t border-line p-3 sm:p-4">
            <div className="mb-3 flex flex-wrap gap-2">
              <button type="button" disabled={busy} onClick={() => prepare.mutate()} className={PILL}>
                {prepare.isPending || promote.isPending ? (
                  <Loader2 className="size-4 animate-spin" aria-hidden />
                ) : (
                  <FileText className="size-4 text-ink-secondary" aria-hidden />
                )}
                Prepare meeting brief
              </button>
              <button
                type="button"
                disabled={busy}
                onClick={() =>
                  send.mutate({ content: "Summarise this client's recent activity relevant to the upcoming meeting.", fromInput: false })
                }
                className={PILL}
              >
                <Receipt className="size-4 text-ink-secondary" aria-hidden />
                Summarise recent activity
              </button>
              <button
                type="button"
                disabled={busy}
                onClick={() =>
                  send.mutate({
                    content:
                      'Draft a follow-up email using the meeting context and my notes. Do not assume the meeting has already happened.',
                    fromInput: false,
                  })
                }
                className={PILL}
              >
                <Mail className="size-4 text-ink-secondary" aria-hidden />
                Draft follow-up email
              </button>
            </div>
            <form onSubmit={submit} className="flex items-end gap-2">
              <textarea
                aria-label="Message to copilot"
                value={input}
                onChange={(e) => setInput(e.target.value)}
                onKeyDown={(e) => {
                  // Enter sends; Shift+Enter adds a line. Leave Enter alone while an input method is composing text.
                  if (e.key === 'Enter' && !e.shiftKey && !e.nativeEvent.isComposing) submit(e);
                }}
                disabled={busy}
                rows={1}
                placeholder="Ask about this client, or add your meeting notes…"
                className="max-h-40 min-h-10 min-w-0 flex-1 resize-none rounded-lg border border-line bg-white px-3.5 py-2.5 text-[13px] [field-sizing:content] focus-visible:outline-2 focus-visible:outline-slate-900"
              />
              <button
                type="submit"
                aria-label="Send"
                disabled={busy || !input.trim()}
                className="inline-flex size-10 shrink-0 items-center justify-center rounded-md bg-brand text-white hover:bg-brand-hover focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-slate-900 disabled:cursor-not-allowed"
              >
                {send.isPending ? <Loader2 className="size-4 animate-spin" aria-hidden /> : <ArrowUp className="size-4" aria-hidden />}
              </button>
            </form>
          </div>
        </Card>
        <div
          className={`min-w-0 space-y-4 xl:max-h-[calc(100dvh-13.5rem)] xl:overflow-y-auto ${manageChats ? 'lg:col-span-2 xl:col-span-1' : ''}`}
        >
          <Card className="p-5">
            <h2 className="mb-3 text-sm font-semibold">Meeting context</h2>
            <dl>
              {m.clientName && <DataRow label="Client">{m.clientName}</DataRow>}
              {!m.prepOnly && <DataRow label="Meeting">{formatMeetingTime(m.scheduledStart)}</DataRow>}
              <DataRow label="Origin">{m.origin === 'CALENDAR' ? 'Calendar' : 'CRM'}</DataRow>
              <DataRow label="Sources gathered">
                {snapshot.isPending ? 'Loading…' : snapshot.isError ? 'Unavailable' : snapshot.data.itemCount}
              </DataRow>
            </dl>
            <p className="mt-3 text-xs leading-relaxed text-ink-secondary">
              Only selected client records are used. Open a source beneath a reply to inspect it.
            </p>
            <Link to="/app/meetings/connectors" className="mt-2 inline-block text-xs font-medium text-ink underline underline-offset-2">
              Manage connectors
            </Link>
            {snapshot.isError && <ErrorPanel className="mt-3" error={snapshot.error} onRetry={() => void snapshot.refetch()} />}
          </Card>
          {manageChats && (
            <Card className="p-5">
              <ContextMeter usedTokens={memoryTokens} />
            </Card>
          )}
          <Card className="p-5">
            <h2 className="mb-3 text-sm font-semibold">Saved documents</h2>
            {m.readiness.length === 0 ? (
              <p className="text-[13px] text-ink-secondary">No documents yet. Prepare a brief or save a useful reply as a draft.</p>
            ) : (
              <ul className="space-y-2">
                {m.readiness.map((r) => (
                  <li key={r.documentId}>
                    <Link
                      to={`/app/meetings/${meetingId}/documents/${r.documentId}`}
                      className="block rounded-lg border border-line-subtle p-3 hover:bg-slate-50"
                    >
                      <span className="mb-2 block text-[13px] font-medium">
                        {titleCase(r.kind)} <span className="font-mono text-xs text-ink-muted">v{r.version}</span>
                      </span>
                      <Pill tone={documentStatus(r.status).tone}>{documentStatus(r.status).label}</Pill>
                    </Link>
                  </li>
                ))}
              </ul>
            )}
          </Card>
        </div>
      </div>
    </>
  );
}

function ChatBubble({
  message,
  meetingId,
  clientId,
  context,
}: {
  message: ConversationMessage;
  meetingId: string;
  clientId?: string;
  context: ContextItem[];
}) {
  const [kind, setKind] = useState<DocumentKind>('MEETING_BRIEF');
  const queryClient = useQueryClient();
  const toast = useToast();
  const isAgent = message.role === 'AGENT';
  const save = useMutation({
    mutationFn: () => meetingCopilot.saveAsDocument(meetingId, message.id, kind),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: ['meetings', meetingId] });
      toast('Saved as a draft. Review it in Saved documents.');
    },
  });
  return (
    <div className="flex gap-2.5" data-message>
      <span
        className={`mt-0.5 inline-flex size-7 shrink-0 items-center justify-center rounded-lg border ${isAgent ? 'border-line bg-slate-50 text-ink-muted' : 'border-brand bg-brand text-white'}`}
        aria-hidden
      >
        {isAgent ? <User className="size-3.5" /> : <Bot className="size-3.5" />}
      </span>
      <div className="min-w-0 flex-1 rounded-lg border border-line-subtle bg-slate-50/60 p-3">
        <p className="mb-2 text-[11px] font-semibold text-ink-muted">{isAgent ? 'You' : 'Copilot · Draft'}</p>
        {isAgent ? (
          <p className="whitespace-pre-wrap break-words text-[13px]">{message.content}</p>
        ) : (
          <DocumentContent body={message.content} />
        )}
        {!isAgent && message.sources.length > 0 && (
          <div className="mt-3">
            <p className="mb-2 text-[11px] font-semibold text-ink-secondary">Supporting sources</p>
            <div className="flex flex-wrap gap-2">
              {message.sources.map((s) => {
                const item = context.find((i) => i.sourceKind === s.sourceType && i.sourceRef === s.sourceId);
                return (
                  <SourceChip
                    key={`${s.sourceType}-${s.sourceId}`}
                    {...s}
                    content={item?.content}
                    detail={item?.detail}
                    clientId={clientId}
                  />
                );
              })}
            </div>
          </div>
        )}
        {!isAgent && (
          <div className="mt-3 flex flex-wrap items-center gap-2">
            <select
              aria-label="Save reply as"
              value={kind}
              onChange={(e) => setKind(e.target.value as DocumentKind)}
              className="h-8 max-w-full rounded-lg border border-line bg-white px-2 text-xs"
            >
              {DOCUMENT_KINDS.map((k) => (
                <option key={k} value={k}>
                  {titleCase(k)}
                </option>
              ))}
            </select>
            <Button size="sm" loading={save.isPending} onClick={() => save.mutate()}>
              Save draft
            </Button>
          </div>
        )}
        {save.isError && <ErrorPanel className="mt-3" error={save.error} />}
      </div>
    </div>
  );
}
