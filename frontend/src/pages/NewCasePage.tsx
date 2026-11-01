import { useNavigate } from 'react-router-dom';
import { CasePageFrame } from '../components/layout/AppShell';
import { Card, PageHeader } from '../components/ui/Card';
import { CaseForm } from '../components/cases/CaseForm';
import { useToast } from '../components/ui/Toast';
import { useCasesApi } from '../api/useCasesApi';

export function NewCasePage() {
  const api = useCasesApi();
  const navigate = useNavigate();
  const toast = useToast();

  return (
    <CasePageFrame page="New case">
      <PageHeader title="New case" description="The case is created as New and assigned to you." />
      <Card className="max-w-xl p-6">
        <CaseForm
          submitLabel="Create case"
          onCancel={() => navigate('/app/cases/inbox')}
          onSubmit={async (value) => {
            const created = await api.create(value);
            toast(`Created ${created.requestCase.caseNumber}`);
            navigate(`/app/cases/${created.requestCase.caseNumber}`);
          }}
        />
      </Card>
    </CasePageFrame>
  );
}
