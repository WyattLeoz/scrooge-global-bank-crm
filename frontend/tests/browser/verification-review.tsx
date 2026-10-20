// Isolated test entry, served by Vite for component checks and excluded from the production build.
import { createRoot } from 'react-dom/client';
import { QueryClient, QueryClientProvider, useQuery } from '@tanstack/react-query';
import { clientManagement } from '@/api/client-management';
import { ToastProvider } from '@/components/ui/Toast';
import { VerificationReviewPanel } from '@/pages/clients/VerificationReviewPanel';
import '@/index.css';

const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } });

function Harness() {
  const client = useQuery({ queryKey: ['clients', 'client-a'], queryFn: () => clientManagement.get('client-a') });
  return <main className="mx-auto max-w-4xl p-6">{client.data && <VerificationReviewPanel client={client.data} />}</main>;
}

createRoot(document.getElementById('root')!).render(
  <QueryClientProvider client={queryClient}>
    <ToastProvider>
      <Harness />
    </ToastProvider>
  </QueryClientProvider>,
);
