import { Badge } from './LifecycleBadge';

export function ScorePill({ probability, estimated }: { probability: number; estimated: boolean }) {
  return (
    <div className="flex items-center gap-2">
      <span className="font-mono tnum text-sm font-semibold text-ink">{Math.round(probability * 100)}%</span>
      {estimated && (
        <Badge tone="amber" dot={false} className="h-5 px-2 text-[10px] uppercase tracking-wider">
          Estimated
        </Badge>
      )}
    </div>
  );
}
