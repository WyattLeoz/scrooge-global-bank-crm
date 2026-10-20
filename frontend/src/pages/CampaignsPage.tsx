import { useState } from 'react';
import { Link } from 'react-router-dom';
import { LifecyclePageFrame as AppShell } from '../components/layout/LifecyclePageFrame';
import { Eyebrow } from '../components/ui/LifecycleEyebrow';
import { Badge } from '../components/ui/LifecycleBadge';
import { Button } from '../components/ui/LifecycleButton';
import { TableContainer, THead, Th, Tr, Td } from '../components/ui/LifecycleTable';
import { useStore, formatDate, DEMO_NOW } from '../api/lifecycle';

function isActive(endDate: string) {
  return endDate >= DEMO_NOW.slice(0, 10);
}

export function CampaignsPage() {
  const { campaigns, createCampaign, readOnly } = useStore();
  const [modalOpen, setModalOpen] = useState(false);
  const [error, setError] = useState('');
  const [form, setForm] = useState({
    name: '',
    product: '',
    startDate: '',
    endDate: '',
    targetSegment: '',
    attemptCap: 3,
  });

  const handleCreate = () => {
    if (
      !form.name.trim() ||
      !form.product.trim() ||
      !form.targetSegment.trim() ||
      !form.startDate ||
      !form.endDate ||
      form.endDate < form.startDate
    ) {
      setError('Complete required fields and ensure the end date is on or after the start date.');
      return;
    }
    setError('');
    createCampaign(form);
    setModalOpen(false);
    setForm({ name: '', product: '', startDate: '', endDate: '', targetSegment: '', attemptCap: 3 });
  };

  return (
    <AppShell
      breadcrumb="Campaigns"
      actions={
        !readOnly && (
          <Button size="sm" onClick={() => setModalOpen(true)}>
            + Create Campaign
          </Button>
        )
      }
    >
      <Eyebrow>{campaigns.length} campaigns</Eyebrow>
      <h1 className="mt-1 text-2xl font-semibold tracking-[-0.035em] text-ink">Campaigns</h1>

      <div className="mt-6">
        <TableContainer>
          <table className="w-full min-w-[760px] border-collapse">
            <THead>
              <tr>
                <Th>Name</Th>
                <Th>Product</Th>
                <Th>Dates</Th>
                <Th>Target segment</Th>
                <Th>Attempt cap</Th>
                <Th>Status</Th>
              </tr>
            </THead>
            <tbody>
              {campaigns.map((c) => (
                <Tr key={c.id}>
                  <Td>
                    <Link to={`/app/outreach/campaigns/${c.id}`} className="text-sm font-medium text-ink hover:underline">
                      {c.name}
                    </Link>
                  </Td>
                  <Td className="text-sm text-slate-600">{c.product}</Td>
                  <Td className="text-xs font-mono tnum text-slate-500">
                    {formatDate(c.startDate)} – {formatDate(c.endDate)}
                  </Td>
                  <Td className="text-sm text-slate-600 max-w-xs">{c.targetSegment}</Td>
                  <Td className="text-sm font-mono tnum text-slate-600">{c.attemptCap}</Td>
                  <Td>
                    <Badge tone={isActive(c.endDate) ? 'emerald' : 'slate'}>{isActive(c.endDate) ? 'Active' : 'Ended'}</Badge>
                  </Td>
                </Tr>
              ))}
            </tbody>
          </table>
        </TableContainer>
      </div>

      {!readOnly && modalOpen && (
        <div className="fixed inset-0 z-40 flex items-center justify-center">
          <button
            type="button"
            aria-label="Close create campaign dialog"
            className="absolute inset-0 bg-slate-900/20"
            onClick={() => setModalOpen(false)}
          />
          <div className="relative bg-white rounded-lg border border-slate-200 w-[440px] max-w-[calc(100vw-2rem)] p-5">
            <h2 className="text-sm font-semibold text-ink">Create campaign</h2>
            <div className="mt-4 space-y-3">
              <div>
                <label htmlFor="campaign-name" className="text-[11px] font-semibold text-slate-600 uppercase tracking-wider mb-1 block">
                  Name
                </label>
                <input
                  id="campaign-name"
                  value={form.name}
                  onChange={(e) => setForm({ ...form, name: e.target.value })}
                  className="w-full h-9 rounded-lg border border-slate-200 px-3 text-sm focus:outline-none focus:ring-1 focus:ring-slate-900"
                />
              </div>
              <div>
                <label htmlFor="campaign-product" className="text-[11px] font-semibold text-slate-600 uppercase tracking-wider mb-1 block">
                  Product
                </label>
                <input
                  id="campaign-product"
                  value={form.product}
                  onChange={(e) => setForm({ ...form, product: e.target.value })}
                  className="w-full h-9 rounded-lg border border-slate-200 px-3 text-sm focus:outline-none focus:ring-1 focus:ring-slate-900"
                />
              </div>
              <div className="grid grid-cols-2 gap-3">
                <div>
                  <label
                    htmlFor="campaign-start-date"
                    className="text-[11px] font-semibold text-slate-600 uppercase tracking-wider mb-1 block"
                  >
                    Start date
                  </label>
                  <input
                    id="campaign-start-date"
                    type="date"
                    value={form.startDate}
                    onChange={(e) => setForm({ ...form, startDate: e.target.value })}
                    className="w-full h-9 rounded-lg border border-slate-200 px-3 text-sm font-mono tnum focus:outline-none focus:ring-1 focus:ring-slate-900"
                  />
                </div>
                <div>
                  <label
                    htmlFor="campaign-end-date"
                    className="text-[11px] font-semibold text-slate-600 uppercase tracking-wider mb-1 block"
                  >
                    End date
                  </label>
                  <input
                    id="campaign-end-date"
                    type="date"
                    value={form.endDate}
                    onChange={(e) => setForm({ ...form, endDate: e.target.value })}
                    className="w-full h-9 rounded-lg border border-slate-200 px-3 text-sm font-mono tnum focus:outline-none focus:ring-1 focus:ring-slate-900"
                  />
                </div>
              </div>
              <div>
                <label
                  htmlFor="campaign-target-segment"
                  className="text-[11px] font-semibold text-slate-600 uppercase tracking-wider mb-1 block"
                >
                  Target segment
                </label>
                <input
                  id="campaign-target-segment"
                  value={form.targetSegment}
                  onChange={(e) => setForm({ ...form, targetSegment: e.target.value })}
                  className="w-full h-9 rounded-lg border border-slate-200 px-3 text-sm focus:outline-none focus:ring-1 focus:ring-slate-900"
                />
              </div>
              <div>
                <label
                  htmlFor="campaign-attempt-cap"
                  className="text-[11px] font-semibold text-slate-600 uppercase tracking-wider mb-1 block"
                >
                  Attempt cap
                </label>
                <input
                  id="campaign-attempt-cap"
                  type="number"
                  min={1}
                  value={form.attemptCap}
                  onChange={(e) => setForm({ ...form, attemptCap: parseInt(e.target.value, 10) || 1 })}
                  className="w-full h-9 rounded-lg border border-slate-200 px-3 text-sm font-mono tnum focus:outline-none focus:ring-1 focus:ring-slate-900"
                />
              </div>
            </div>
            {error && (
              <p role="alert" className="mt-3 text-xs text-[#E11D48]">
                {error}
              </p>
            )}
            <div className="mt-5 flex justify-end gap-2">
              <Button variant="secondary" onClick={() => setModalOpen(false)}>
                Cancel
              </Button>
              <Button onClick={handleCreate}>Create</Button>
            </div>
          </div>
        </div>
      )}
    </AppShell>
  );
}
