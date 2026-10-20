import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import { initializeRuntimeConfig } from './runtime-config';

initializeRuntimeConfig()
  .then(() => import('./bootstrap'))
  .catch((error: unknown) => {
    const message = error instanceof Error ? error.message : 'Invalid runtime configuration.';
    createRoot(document.getElementById('root')!).render(
      <StrictMode>
        <div className="flex min-h-screen items-center justify-center bg-canvas px-4">
          <div className="max-w-lg rounded-lg border border-rose-200 bg-white p-8 text-center">
            <h1 className="text-base font-semibold text-ink">Configuration error</h1>
            <p className="mt-2 text-[13px] text-ink-secondary">{message}</p>
            <p className="mt-2 text-[11px] text-ink-legal">
              Fix <code className="font-mono">/runtime-config.json</code> and reload.
            </p>
          </div>
        </div>
      </StrictMode>,
    );
  });
