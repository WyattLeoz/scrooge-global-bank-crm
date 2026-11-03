import { Link } from 'react-router-dom';

/** A case number as the lake holds it (CASE-2026-1001), which is also the case page's address. */
const CASE_NUMBER = /\b(CASE-\d{4}-\d+)\b/;

/** Text with each case number in it linked to its case page, which Admins can open read-only. */
export function CaseLinks({ text }: { text: string }) {
  const parts = text.split(new RegExp(CASE_NUMBER.source, 'g'));
  return (
    <>
      {parts.map((part, n) =>
        n % 2 === 1 ? (
          <Link
            key={n}
            to={`/app/cases/${encodeURIComponent(part)}`}
            className="font-medium text-ink underline underline-offset-2 hover:text-ink-secondary"
          >
            {part}
          </Link>
        ) : (
          part
        ),
      )}
    </>
  );
}
