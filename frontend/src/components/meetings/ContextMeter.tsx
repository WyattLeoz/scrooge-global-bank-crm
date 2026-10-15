function compact(tokens: number) {
  return tokens >= 1000 ? `${(tokens / 1000).toFixed(1)}K` : String(tokens);
}

/** Approximation from loaded text; no model capacity or automatic summarisation is implied. */
export function ContextMeter({ usedTokens }: { usedTokens: number }) {
  return (
    <div>
      <div className="flex items-baseline justify-between text-xs">
        <span className="font-medium text-ink">Estimated context</span>
        <span className="font-mono text-ink-secondary tnum">About {compact(usedTokens)} tokens</span>
      </div>
      <p className="mt-2 text-xs leading-relaxed text-ink-secondary">
        Estimate for loaded messages and sources. Start a new chat for a different topic.
      </p>
    </div>
  );
}
