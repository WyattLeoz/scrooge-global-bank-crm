import { useState } from 'react';
import { Link } from 'react-router-dom';
import { Calendar, ExternalLink, FileText, Link2, MapPin, Receipt, StickyNote, Video } from 'lucide-react';
import type { SourceDetail, SourceKind } from '@/api/types';
import { CRM_LOCATION, PROVIDER_FOR_SOURCE, PROVIDERS, SOURCE_TYPE_LABEL } from '@/components/meetings/providers';
import { Button, buttonClass } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { formatDateTime, titleCase } from '@/lib/format';

/** Icons for sources that come from no external tool; the external ones use the tool's own brand icon. */
const FALLBACK_ICONS: Partial<Record<SourceKind, typeof StickyNote>> = {
  CRM_DOCUMENT_STATUS: FileText,
  BANK_TRANSACTION_SUMMARY: Receipt,
};

function httpUrl(value: string | null): string | undefined {
  try {
    const url = new URL(value ?? '');
    if (url.protocol === 'https:' || url.protocol === 'http:') return url.href;
  } catch {
    /* A citation can have no external page. Its metadata remains available. */
  }
  return undefined;
}

function WhereIcon({ kind, text }: { kind: SourceKind; text: string }) {
  const Icon = kind === 'DRIVE_DOCUMENT' ? FileText : /video|zoom|online|call/i.test(text) ? Video : MapPin;
  return <Icon className="size-4 text-ink-muted" aria-hidden />;
}

/**
 * A citation chip. Opening it previews the source without leaving the meeting, in the style of the tool it came
 * from, and offers to open it there. Only HTTP(S) links are offered; a CRM or bank record goes to the client's page.
 */
export function SourceChip({
  sourceType,
  title,
  timestamp,
  sourceUrl,
  content,
  detail,
  clientId,
}: {
  sourceType: SourceKind;
  title: string | null;
  timestamp: string;
  sourceUrl: string | null;
  content?: string;
  detail?: SourceDetail;
  clientId?: string;
}) {
  const [open, setOpen] = useState(false);
  const [copied, setCopied] = useState(false);
  const providerId = PROVIDER_FOR_SOURCE[sourceType];
  const provider = providerId ? PROVIDERS[providerId] : undefined;
  const crm = CRM_LOCATION[sourceType];
  const typeLabel = SOURCE_TYPE_LABEL[sourceType] ?? titleCase(sourceType);
  const label = title ?? typeLabel;
  const FallbackIcon = FALLBACK_ICONS[sourceType] ?? StickyNote;
  const externalUrl = httpUrl(sourceUrl);
  // A CRM or bank record has no page of its own; the nearest real page is the client's.
  const internalPath = !externalUrl && !provider && crm && clientId ? `/app/clients/${clientId}` : undefined;
  const shareUrl = externalUrl ?? (internalPath ? `${window.location.origin}${internalPath}` : undefined);
  const openLabel = provider?.openLabel ?? (crm ? `Open in ${crm.system}` : 'Open original source');
  const primary = buttonClass('primary');

  const copy = async () => {
    if (!shareUrl) return;
    try {
      await navigator.clipboard.writeText(shareUrl);
      setCopied(true);
      setTimeout(() => setCopied(false), 2000);
    } catch {
      /* The browser blocked clipboard access; the label stays "Copy link". */
    }
  };

  return (
    <>
      <button
        type="button"
        onClick={() => setOpen(true)}
        aria-label={`Preview source: ${label}`}
        className="inline-flex max-w-full items-center gap-2 rounded-lg border border-line bg-white px-2.5 py-2 text-left hover:bg-slate-50 focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-slate-900"
      >
        {provider ? (
          <img src={provider.icon} alt="" width={16} height={16} className="size-4 shrink-0 object-contain" />
        ) : (
          <FallbackIcon className="size-4 shrink-0 text-sky-700" aria-hidden />
        )}
        <span className="min-w-0">
          <span className="block truncate text-[11px] font-medium text-ink">{label}</span>
          <span className="block font-mono text-[10px] text-ink-muted">{formatDateTime(timestamp)}</span>
        </span>
      </button>
      <Dialog
        open={open}
        onClose={() => setOpen(false)}
        title={provider?.name ?? crm?.system ?? typeLabel}
        description={typeLabel}
        icon={
          provider ? (
            <img src={provider.icon} alt="" width={32} height={32} className="size-8 shrink-0 object-contain" />
          ) : (
            <span className="inline-flex size-8 shrink-0 items-center justify-center rounded-lg border border-line bg-slate-50 text-sky-700">
              <FallbackIcon className="size-4" aria-hidden />
            </span>
          )
        }
      >
        <h3 className="text-xl leading-snug font-semibold text-ink">{detail?.heading ?? label}</h3>
        {detail?.subheading && <p className="mt-1 text-[15px] text-ink-secondary">{detail.subheading}</p>}
        <div className="my-4 border-t border-line" />
        <div className="flex flex-wrap items-center gap-x-6 gap-y-2 text-[13px] text-ink-secondary">
          <span className="inline-flex items-center gap-2">
            <Calendar className="size-4 text-ink-muted" aria-hidden />
            {detail?.when ?? formatDateTime(timestamp)}
          </span>
          {detail?.where && (
            <span className="inline-flex items-center gap-2">
              <WhereIcon kind={sourceType} text={detail.where} />
              {detail.where}
            </span>
          )}
        </div>
        <p className="mt-5 mb-2 text-[13px] font-medium text-ink-secondary">Source preview</p>
        <p className="rounded-lg bg-slate-50 p-3 text-[13px] leading-relaxed whitespace-pre-wrap text-ink-secondary">
          {content ?? 'This reference records the source used for this draft. Full source content is not included in this response.'}
        </p>
        {crm && !externalUrl && (
          <p className="mt-3 text-xs text-ink-muted">
            Found in {crm.system} › {crm.path}
          </p>
        )}
        <div className="mt-6 flex flex-wrap items-start justify-between gap-3">
          <Button icon={<Link2 className="size-4" />} disabled={!shareUrl} onClick={() => void copy()}>
            {copied ? 'Link copied' : 'Copy link'}
          </Button>
          <div className="text-center">
            {externalUrl ? (
              <a href={externalUrl} target="_blank" rel="noopener noreferrer" className={primary}>
                <ExternalLink className="size-4" aria-hidden />
                {openLabel}
              </a>
            ) : internalPath ? (
              <Link to={internalPath} className={primary}>
                <ExternalLink className="size-4" aria-hidden />
                {openLabel}
              </Link>
            ) : (
              <Button variant="primary" disabled icon={<ExternalLink className="size-4" />}>
                {openLabel}
              </Button>
            )}
            <p className="mt-1 text-xs text-ink-muted">
              {externalUrl ? 'Opens in a new tab' : internalPath ? 'Opens in this window' : 'No link for this source'}
            </p>
          </div>
        </div>
      </Dialog>
    </>
  );
}
