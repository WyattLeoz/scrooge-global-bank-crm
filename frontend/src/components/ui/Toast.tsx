import { createContext, useCallback, useContext, useState, type ReactNode } from 'react';
import { CheckCircle2, Info } from 'lucide-react';

interface Toast {
  id: number;
  message: string;
  tone: 'success' | 'info' | 'warning';
  leaving?: boolean;
}

/** A toast stays 4.5 s, then takes this long to fade down and out. */
const SHOWN_MS = 4500;
const EXIT_MS = 150;

const ToastContext = createContext<(message: string, tone?: Toast['tone']) => void>(() => undefined);

export function ToastProvider({ children }: { children: ReactNode }) {
  const [toasts, setToasts] = useState<Toast[]>([]);

  const push = useCallback((message: string, tone: Toast['tone'] = 'success') => {
    const id = Date.now() + Math.random();
    setToasts((t) => [...t, { id, message, tone }]);
    setTimeout(() => setToasts((t) => t.map((x) => (x.id === id ? { ...x, leaving: true } : x))), SHOWN_MS);
    setTimeout(() => setToasts((t) => t.filter((x) => x.id !== id)), SHOWN_MS + EXIT_MS);
  }, []);

  return (
    <ToastContext.Provider value={push}>
      {children}
      <div
        aria-live="polite"
        className="pointer-events-none fixed right-4 bottom-16 left-4 z-50 flex flex-col items-end gap-2 sm:right-6 sm:left-auto"
      >
        {toasts.map((t) => (
          <div
            key={t.id}
            className={`pointer-events-auto flex max-w-sm animate-[toast-in_220ms_var(--ease-out)] items-start gap-2.5 rounded-lg border px-4 py-3 text-[13px] shadow-lg transition-[opacity,translate] duration-150 ease-in ${t.leaving ? 'translate-y-2 opacity-0' : ''} ${t.tone === 'warning' ? 'border-amber-200 bg-amber-50 text-amber-800' : 'border-line bg-white text-ink'}`}
          >
            {t.tone === 'success' ? (
              <CheckCircle2 className="mt-0.5 size-4 shrink-0 text-emerald-600" aria-hidden />
            ) : (
              <Info className="mt-0.5 size-4 shrink-0 text-ink-secondary" aria-hidden />
            )}
            {t.message}
          </div>
        ))}
      </div>
    </ToastContext.Provider>
  );
}

export function useToast() {
  return useContext(ToastContext);
}
