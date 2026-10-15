import type { ReactNode } from 'react';
import { BrandIcon } from '@/components/layout/BrandIcon';

export function AuthLayout({
  title,
  subtitle,
  children,
  aside,
}: {
  title: string;
  subtitle?: ReactNode;
  children: ReactNode;
  aside?: ReactNode;
}) {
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
            <div className="rounded-lg border border-line bg-white p-7">
              <h1 className="text-xl font-semibold tracking-[-0.02em] text-ink">{title}</h1>
              {subtitle && <p className="mt-1 text-[13px] text-ink-secondary">{subtitle}</p>}
              <div className="mt-6">{children}</div>
            </div>
          </div>
          {aside && <div className="w-full max-w-[400px] self-center md:mt-[72px] md:w-[300px] md:self-auto">{aside}</div>}
        </div>
      </main>
    </div>
  );
}
