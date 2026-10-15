import { API_MODE, request, requestBinary } from './http';
import type {
  ChatPage,
  ChatSummary,
  ConnectorId,
  ConnectorState,
  ConnectorStatus,
  ContextSnapshot,
  ConversationMessage,
  ConversationMessagePage,
  DocumentKind,
  GeneratedDocument,
  Meeting,
  MeetingDetail,
  MeetingPage,
  SourceReferencePage,
} from './types';

/** The id of the single chat the real service exposes per meeting. */
export const DEFAULT_CHAT_ID = 'default';

const messagesPath = (meetingId: string, chatId: string) =>
  chatId === DEFAULT_CHAT_ID
    ? `/api/v1/meetings/${meetingId}/conversation/messages`
    : `/api/v1/meetings/${meetingId}/chats/${chatId}/messages`;

export const meetingCopilot = {
  connectors: () => request<ConnectorStatus>('/api/v1/connectors'),
  connectConnector: async (id: ConnectorId) => {
    if (API_MODE === 'mock') return request<ConnectorState>(`/api/v1/connectors/${id}/connect`, { method: 'POST', userInitiated: true });
    const result = await request<{ authorizationUrl: string }>(`/api/v1/connectors/${id}/connect`, { method: 'POST', userInitiated: true });
    const target = new URL(result.authorizationUrl);
    if (target.protocol !== 'https:') throw new Error('The provider returned an invalid connection address.');
    window.location.assign(target.href);
  },
  disconnectConnector: (id: ConnectorId) =>
    request<ConnectorState>(`/api/v1/connectors/${id}/disconnect`, { method: 'POST', userInitiated: true }),
  listMeetings: () => request<MeetingPage>('/api/v1/meetings'),
  // Opens prep for a client who has no scheduled meeting. Returns the existing prep if there already is one.
  startPrep: (clientId: string) => request<Meeting>('/api/v1/meetings', { method: 'POST', body: { clientId }, userInitiated: true }),
  getMeeting: (meetingId: string) => request<MeetingDetail>(`/api/v1/meetings/${meetingId}`),
  // Everything gathered for the meeting so far - not a manually-triggered build, and never a
  // live view of every source (invariant 4). Resolves even before the first message is sent.
  latestSnapshot: (meetingId: string) => request<ContextSnapshot>(`/api/v1/meetings/${meetingId}/context-snapshots/latest`),
  listChats: (meetingId: string) => request<ChatPage>(`/api/v1/meetings/${meetingId}/chats`),
  // Returns the newest chat instead of a second blank one when it has no messages yet.
  createChat: (meetingId: string) =>
    request<ChatSummary>(`/api/v1/meetings/${meetingId}/chats`, { method: 'POST', body: {}, userInitiated: true }),
  renameChat: (meetingId: string, chatId: string, title: string) =>
    request<ChatSummary>(`/api/v1/meetings/${meetingId}/chats/${chatId}`, { method: 'PATCH', body: { title }, userInitiated: true }),
  // Soft delete: the chat leaves the history but is kept.
  archiveChat: (meetingId: string, chatId: string) =>
    request<ChatSummary>(`/api/v1/meetings/${meetingId}/chats/${chatId}`, {
      method: 'PATCH',
      body: { archived: true },
      userInitiated: true,
    }),
  history: (meetingId: string, chatId: string) => request<ConversationMessagePage>(messagesPath(meetingId, chatId)),
  sendMessage: (meetingId: string, chatId: string, content: string) =>
    request<ConversationMessage>(messagesPath(meetingId, chatId), {
      method: 'POST',
      body: { content },
      userInitiated: true,
    }),
  saveAsDocument: (meetingId: string, messageId: string, kind: DocumentKind) =>
    request<GeneratedDocument>(`/api/v1/meetings/${meetingId}/conversation/messages/${messageId}/save-as-document`, {
      method: 'POST',
      body: { kind },
      userInitiated: true,
    }),
  getDocument: (documentId: string) => request<GeneratedDocument>(`/api/v1/documents/${documentId}`),
  editDocument: (documentId: string, body: string) =>
    request<GeneratedDocument>(`/api/v1/documents/${documentId}`, { method: 'PATCH', body: { body }, userInitiated: true }),
  regenerateDocument: (documentId: string) =>
    request<GeneratedDocument>(`/api/v1/documents/${documentId}/regenerate`, { method: 'POST', userInitiated: true }),
  approveDocument: (documentId: string) =>
    request<GeneratedDocument>(`/api/v1/documents/${documentId}/approve`, { method: 'POST', userInitiated: true }),
  documentSources: (documentId: string) => request<SourceReferencePage>(`/api/v1/documents/${documentId}/sources`),
  // A real, working export (never a fake success) - bytes, not JSON.
  downloadDocumentPdf: (documentId: string) =>
    requestBinary(`/api/v1/documents/${documentId}/export.pdf`, 'application/pdf', { userInitiated: true }),
  // Copies the document into a Google Doc and returns its link. 501 when the service's Google
  // Docs connector is switched off, 502 when Google fails - never a fake success. Callers
  // surface the ApiError.
  exportDocumentToGoogleDocs: (documentId: string) =>
    request<{ url: string }>(`/api/v1/documents/${documentId}/export/google-docs`, { method: 'POST', userInitiated: true }),
};
