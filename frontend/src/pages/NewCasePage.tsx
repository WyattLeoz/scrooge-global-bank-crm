import { useNavigate } from 'react-router-dom';
import { CasePageFrame } from '../components/layout/AppShell';
import { Card } from '../components/ui/Card';
import { CaseForm } from '../components/cases/CaseForm';
import { useToast } from '../api';
import { useCasesApi } from '../api/useCasesApi';

export function NewCasePage() {
  const api = useCasesApi();
  const navigate = useNavigate();
  const toast = useToast();

  return (
    <CasePageFrame breadcrumb="Client requests / Inbox / New case">
      <h1 className="text-2xl font-semibold tracking-[-0.035em] text-ink">New case</h1>
      <p className="mt-1 mb-6 text-sm text-slate-500">The case is created as New and assigned to you.</p>
      <Card className="max-w-xl p-6">
        <CaseForm
          submitLabel="Create case"
          onCancel={() => navigate('/app/cases/inbox')}
          onSubmit={async (value) => {
            const created = await api.create(value);
            toast.show(`Created ${created.requestCase.caseNumber}`);
            navigate(`/app/cases/${created.requestCase.caseNumber}`);
          }}
        />
      </Card>
    </CasePageFrame>
  );
}
