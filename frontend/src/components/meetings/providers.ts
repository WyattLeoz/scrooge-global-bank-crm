import type { ConnectorId, SourceKind } from '@/api/types';
import calendarIcon from '@/assets/connectors/google-calendar.svg';
import driveIcon from '@/assets/connectors/google-drive.svg';
import gmailIcon from '@/assets/connectors/gmail.svg';
import zoomIcon from '@/assets/connectors/zoom.svg';

export interface Provider {
  id: ConnectorId;
  name: string;
  icon: string;
  /** The label of the button that opens a source in the tool it came from. */
  openLabel: string;
}

/** The external tools the copilot reads from; the one place their names and brand icons are defined. */
export const PROVIDERS: Record<ConnectorId, Provider> = {
  gmail: { id: 'gmail', name: 'Gmail', icon: gmailIcon, openLabel: 'Open in Gmail' },
  calendar: { id: 'calendar', name: 'Google Calendar', icon: calendarIcon, openLabel: 'Open in Google Calendar' },
  zoom: { id: 'zoom', name: 'Zoom', icon: zoomIcon, openLabel: 'Open in Zoom' },
  drive: { id: 'drive', name: 'Google Drive', icon: driveIcon, openLabel: 'Open in Google Drive' },
};

/** Which external tool a source comes from. CRM and bank sources come from no connector, so they have no entry. */
export const PROVIDER_FOR_SOURCE: Partial<Record<SourceKind, ConnectorId>> = {
  GMAIL_THREAD: 'gmail',
  CALENDAR_EVENT: 'calendar',
  ZOOM_MEETING_NOTE: 'zoom',
  DRIVE_DOCUMENT: 'drive',
};

export const SOURCE_TYPE_LABEL: Record<SourceKind, string> = {
  CRM_PROFILE: 'Client profile',
  CRM_GOAL: 'Client goal',
  CRM_NOTE: 'CRM note',
  CRM_DOCUMENT_STATUS: 'Document status',
  CRM_INTERACTION: 'Client interaction',
  BANK_TRANSACTION_SUMMARY: 'Bank transaction',
  GMAIL_THREAD: 'Email',
  CALENDAR_EVENT: 'Calendar event',
  ZOOM_MEETING_NOTE: 'Meeting notes',
  DRIVE_DOCUMENT: 'Document',
};

/** Where a CRM or bank record lives, for sources that have no page of their own to link to. */
export const CRM_LOCATION: Partial<Record<SourceKind, { system: string; path: string }>> = {
  CRM_PROFILE: { system: 'Client Management', path: 'Clients › Profile' },
  CRM_NOTE: { system: 'Client Management', path: 'Clients › Notes' },
  CRM_GOAL: { system: 'Client Management', path: 'Clients › Goals' },
  CRM_DOCUMENT_STATUS: { system: 'Client Management', path: 'Clients › Documents' },
  CRM_INTERACTION: { system: 'Client Management', path: 'Clients › Activity' },
  BANK_TRANSACTION_SUMMARY: { system: 'Account Management', path: 'Accounts › Transactions' },
};
