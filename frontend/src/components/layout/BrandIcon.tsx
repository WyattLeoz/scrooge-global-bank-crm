import { Landmark } from 'lucide-react';

export function BrandIcon({ size = 'size-9' }: { size?: string }) {
  return (
    <span className={`inline-flex shrink-0 items-center justify-center rounded-md bg-brand text-white ${size}`} aria-hidden="true">
      <Landmark className="size-3.5" />
    </span>
  );
}
