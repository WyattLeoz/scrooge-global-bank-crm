export function MetricCard({ label, value }: { label: string; value: string }) {
  return (
    <div className="border-b border-line py-4">
      <div className="text-xs font-medium text-ink-muted">{label}</div>
      <div className="mt-2 tnum text-3xl font-medium text-ink">{value}</div>
    </div>
  );
}
