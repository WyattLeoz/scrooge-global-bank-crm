import { API_MODE, getLastLatency } from '@/api/http';

export function ComplianceFooter() {
  const latency = getLastLatency();
  return (
    <footer className="border-t border-slate-200 bg-white py-3 px-8 flex flex-wrap items-center justify-between gap-2 text-[11px] text-slate-500">
      <span>{API_MODE === 'mock' ? 'Fictional frontend demo · ' : ''}Outreach state is separate from client identity verification.</span>
      <span className="flex items-center gap-3">
        {API_MODE === 'mock' && (
          <span className="font-mono">
            {import.meta.env.VITE_WORKFLOW_LOCAL_DEMO
              ? 'Workflows: local PostgreSQL · manual clock'
              : 'Demo clock: 24 Sep 2026 · In-memory only'}
          </span>
        )}
        <span className="font-mono">{latency === null ? 'Latency: —' : `Latency: ${latency.toFixed(1)}ms`}</span>
      </span>
    </footer>
  );
}
