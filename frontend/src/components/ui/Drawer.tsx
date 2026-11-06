import { useEffect, useId, useRef, type ReactNode } from 'react';
import { X } from 'lucide-react';
import { useLingering } from './useLingering';

/** How long `.motion-drawer` takes to slide out in index.css. */
const EXIT_MS = 180;

/**
 * A panel that slides in from the right over the page, for working on one item while the list stays in place. Native
 * modal dialog, like {@link Dialog}: the browser traps focus, makes the page inert and handles Escape.
 */
export function Drawer({
  open,
  onClose,
  title,
  description,
  children,
  footer,
}: {
  open: boolean;
  onClose: () => void;
  title: ReactNode;
  description?: ReactNode;
  children?: ReactNode;
  footer?: ReactNode;
}) {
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
      <div className="flex h-full flex-col">
        <div className="flex shrink-0 items-start justify-between gap-4 border-b border-line px-5 py-4">
          <div className="min-w-0">
            <h2 id={titleId} className="text-base font-semibold text-ink">
              {title}
            </h2>
            {description && <div className="mt-1 text-[13px] text-ink-secondary">{description}</div>}
          </div>
          <button
            type="button"
            onClick={onClose}
            className="-mr-2 inline-flex size-8 shrink-0 items-center justify-center rounded-lg text-ink-muted hover:bg-slate-100 hover:text-ink transition-colors"
            aria-label="Close panel"
          >
            <X className="size-4" />
          </button>
        </div>
        <div className="min-h-0 flex-1 overflow-y-auto px-5 py-4">{children}</div>
        {footer && <div className="flex shrink-0 flex-wrap justify-end gap-2 border-t border-line bg-canvas px-5 py-3">{footer}</div>}
      </div>
    ),
    EXIT_MS,
  );

  return (
    // biome-ignore lint/a11y/useKeyWithClickEvents: the click is a mouse shortcut; the keyboard closes the panel with Escape or its Close button.
    <dialog
      ref={ref}
      onClose={onClose}
      onCancel={(e) => {
        e.preventDefault();
        onClose();
      }}
      // A click on the dimmed page outside the panel lands on the dialog itself, not on its content.
      onClick={(e) => {
        if (e.target === e.currentTarget) onClose();
      }}
      aria-labelledby={titleId}
      className="motion-drawer fixed inset-y-0 right-0 left-auto m-0 h-dvh max-h-dvh w-[min(30rem,100vw)] max-w-none border-l border-line bg-white p-0 text-ink shadow-xl"
    >
      {content}
    </dialog>
  );
}
