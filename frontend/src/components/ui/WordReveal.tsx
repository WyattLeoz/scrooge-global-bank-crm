/** Each word's own fade. */
export const WORD_FADE_MS = 320;
/** The whole text is under way in about this long, however many words it has. */
const REVEAL_MS = 1400;

const splitWords = (text: string) => text.split(/(\s+)/).filter(Boolean);
const isSpace = (part: string) => /^\s+$/.test(part);
const countWords = (text: string) => splitWords(text).filter((part) => !isSpace(part)).length;
/** How far apart the words' fades start: quick for a long text, never slower than a word every 30 ms. */
const wordStep = (text: string) => Math.min(30, Math.max(8, REVEAL_MS / Math.max(countWords(text), 1)));

/** How long the reveal takes, until the last word has finished fading in. */
export const wordRevealMs = (text: string) => Math.round(countWords(text) * wordStep(text)) + WORD_FADE_MS;

/**
 * Plain text whose words fade in one after another in reading order, as if being written, as Ask the Lake shows its
 * answers. Spaces and line breaks are kept as they are, so in a `whitespace-pre-wrap` box it lays out exactly as the
 * same text does in a textarea. Reduced motion shows it all at once (the global rule in `index.css`).
 */
export function WordReveal({ text }: { text: string }) {
  const step = wordStep(text);
  let index = 0;
  return (
    <>
      {splitWords(text).map((part, n) =>
        isSpace(part) ? (
          part
        ) : (
          <span
            key={n}
            // Written out whole, so Tailwind finds the class; its 320ms is WORD_FADE_MS.
            className="animate-[fade-in_320ms_var(--ease-out)_both]"
            style={{ animationDelay: `${Math.round(index++ * step)}ms` }}
          >
            {part}
          </span>
        ),
      )}
    </>
  );
}
