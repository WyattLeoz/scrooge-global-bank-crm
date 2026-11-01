import { useEffect, useRef, useId, type ReactNode } from 'react';
import { X } from 'lucide-react';
import { useLingering } from './useLingering';

/** How long `.motion-dialog` takes to fade out in index.css. */
const EXIT_MS = 150;

interface DialogProps {
  open: boolean;
  onClose: () => void;
  title: string;
  description?: ReactNode;
  children?: ReactNode;
  footer?: ReactNode;
  tone?: 'default' | 'danger';
  /** Shown beside the title, for dialogs that belong to one product or provider. */
  icon?: ReactNode;
  /** Keep header/actions visible when a longer form needs its own scroll area. */
  scrollable?: boolean;
  /** `wide` for a dialog that holds a table; every other dialog keeps the default width. */
  size?: 'default' | 'wide';
}

/**
 * Native modal dialog: the browser provides the focus trap, inert background,
 * Escape handling and focus restoration to the triggering control.
 */
export function Dialog({
  open,
  onClose,
  title,
  description,
  children,
  footer,
  tone = 'default',
  icon,
  scrollable = false,
  size = 'default',
}: DialogProps) {
  const titleId = useId();
  const ref = useRef<HTMLDialogElement>(null);

  useEffect(() => {
    const dialog = ref.current;
    if (!dialog) return;
    if (open && !dialog.open) dialog.showModal();
    if (!open && dialog.open) dialog.close();
  }, [open]);

  const content = useLingering(
    open,
    open && (
      <div className={scrollable ? 'flex max-h-[calc(100dvh-2rem)] flex-col' : undefined}>
        <div className="flex shrink-0 items-start justify-between gap-4 border-b border-line px-6 py-4">
          <div className={icon ? 'flex items-start gap-3' : undefined}>
            {/* Sits on the title's line, not centred against a description that can wrap. */}
            {icon && <span className="mt-0.5 shrink-0">{icon}</span>}
            <div>
              <h2 id={titleId} className={`text-base font-semibold ${tone === 'danger' ? 'text-rose-600' : 'text-ink'}`}>
                {title}
              </h2>
              {description && <div className="mt-1 text-[13px] text-ink-secondary">{description}</div>}
            </div>
          </div>
          <button
            type="button"
            onClick={onClose}
            className="-mr-2 inline-flex size-8 items-center justify-center rounded-lg text-ink-muted hover:bg-slate-100 hover:text-ink transition-colors"
            aria-label="Close dialog"
          >
            <X className="size-4" />
          </button>
        </div>
        {children && <div className={`px-6 py-5 ${scrollable ? 'min-h-0 overflow-y-auto' : ''}`}>{children}</div>}
        {footer && <div className="flex shrink-0 justify-end gap-2 border-t border-line bg-canvas px-6 py-3">{footer}</div>}
      </div>
    ),
    EXIT_MS,
  );

  return (
    <dialog
      ref={ref}
      onClose={onClose}
      onCancel={(e) => {
        e.preventDefault();
        onClose();
      }}
      aria-labelledby={titleId}
      className={`motion-dialog m-auto ${size === 'wide' ? 'w-[min(760px,calc(100vw-2rem))]' : 'w-[min(520px,calc(100vw-2rem))]'} rounded-lg border border-line bg-white p-0 text-ink shadow-xl`}
    >
      {content}
    </dialog>
  );
}
