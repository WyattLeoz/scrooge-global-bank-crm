import { useRef, type ReactNode } from 'react';
import { BrandIcon } from '@/components/layout/BrandIcon';

export function AuthLayout({
  title,
  subtitle,
  description,
  children,
  aside,
  footer,
  step,
}: {
  title: string;
  subtitle?: ReactNode;
  description?: ReactNode;
  children: ReactNode;
  aside?: ReactNode;
  footer?: ReactNode;
  /** Names the step of a flow the card shows. Moving to another step, such as from password to authenticator code, rises the card in; the step the page opens on stays still. */
  step?: string;
}) {
  const intro = subtitle ?? description;
  const opening = useRef(step);
  const moved = step !== opening.current;
  return (
    <div className="flex min-h-screen flex-col bg-canvas">
      <main className="flex flex-1 items-center justify-center px-4 py-12">
        <div className="flex w-full max-w-[880px] flex-col items-stretch gap-6 md:flex-row md:items-start md:justify-center">
          <div className="w-full max-w-[400px] self-center md:self-auto">
            <div className="mb-8 flex items-center">
              <BrandIcon />
              <span className="ml-3 text-base font-semibold tracking-tight">
                Scrooge <span className="font-normal text-ink-secondary">CRM</span>
              </span>
            </div>
            <div
              key={moved ? step : undefined}
              className={`rounded-lg border border-line bg-white p-7 ${moved ? 'animate-[rise-in_220ms_var(--ease-out)]' : ''}`}
            >
              <h1 className="text-xl font-semibold tracking-[-0.02em] text-ink">{title}</h1>
              {intro && <p className="mt-1 text-[13px] text-ink-secondary">{intro}</p>}
              <div className="mt-6">{children}</div>
            </div>
            {footer && <div className="mt-4 text-center text-[12px] text-ink-secondary">{footer}</div>}
          </div>
          {aside && <div className="w-full max-w-[400px] self-center md:mt-[72px] md:w-[300px] md:self-auto">{aside}</div>}
        </div>
      </main>
    </div>
  );
}
