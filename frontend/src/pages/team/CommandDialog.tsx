import { useState, type ReactNode } from 'react';
import { ApiError } from '@/api/http';
import { Button } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { ErrorPanel } from '@/components/ui/misc';
import { useIdempotencyKey } from '@/lib/useIdempotencyKey';

interface CommandDialogProps<T> {
  open: boolean;
  onClose: () => void;
  title: string;
  description: ReactNode;
  confirmLabel: string;
  tone?: 'default' | 'danger';
  canSubmit?: boolean;
  /** The values the command sends; changing them after an uncertain failure starts a new command. */
  input?: unknown;
  run: (idempotencyKey: string) => Promise<T>;
  onDone: (result: T) => void;
  children?: (error: unknown) => ReactNode;
}

/** Confirm-then-submit wrapper for one logical user-management command. */
export function CommandDialog<T>({
  open,
  onClose,
  title,
  description,
  confirmLabel,
  tone = 'default',
  canSubmit = true,
  input,
  run,
  onDone,
  children,
}: CommandDialogProps<T>) {
  const idempotency = useIdempotencyKey();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<unknown>(null);

  const close = () => {
    setError(null);
    onClose();
  };

  async function submit() {
    setBusy(true);
    setError(null);
    try {
      const result = await run(idempotency.current(input));
      idempotency.settle();
      onDone(result);
      close();
    } catch (err) {
      idempotency.settle(err);
      setError(err);
    } finally {
      setBusy(false);
    }
  }

  const uncertain = error instanceof ApiError && error.isUncertain;
  return (
    <Dialog
      open={open}
      onClose={close}
      title={title}
      description={description}
      tone={tone}
      footer={
        <>
          <Button onClick={close}>Cancel</Button>
          <Button
            variant={tone === 'danger' ? 'danger' : 'primary'}
            className={tone === 'danger' ? 'border-rose-600 bg-rose-600 text-white hover:bg-rose-700' : ''}
            loading={busy}
            disabled={!canSubmit}
            onClick={() => void submit()}
          >
            {uncertain ? `Retry: ${confirmLabel}` : confirmLabel}
          </Button>
        </>
      }
    >
      {children?.(error)}
      {error != null && <ErrorPanel error={error} className={children ? 'mt-4' : ''} />}
    </Dialog>
  );
}
