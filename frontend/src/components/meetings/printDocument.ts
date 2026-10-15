// The browser demo has no server-side PDF renderer. Instead, show the document in a clean
// window and let the browser's print dialog do "Save as PDF".
const PRINT_CSS = `
  body { font-family: system-ui, sans-serif; color: #0f172a; margin: 2cm; line-height: 1.5; }
  h1 { font-size: 20px; margin: 0 0 16px; }
  h3 { font-size: 14px; margin: 18px 0 6px; }
  p, li { font-size: 13px; margin: 4px 0; }
  ul { margin: 4px 0 4px 18px; padding: 0; }
`;

/** Prints a copy of {@link content} in a new window. Returns false if the browser blocked the window. */
export function printDocument(title: string, content: HTMLElement | null): boolean {
  if (!content) return false;
  const popup = window.open('', '_blank');
  if (!popup) return false;
  popup.document.title = title;
  const style = popup.document.createElement('style');
  style.textContent = PRINT_CSS;
  const heading = popup.document.createElement('h1');
  heading.textContent = title;
  // importNode copies the React-rendered nodes as they are; nothing is re-parsed from a string.
  popup.document.head.append(style);
  popup.document.body.append(heading, popup.document.importNode(content, true));
  popup.focus();
  popup.print();
  return true;
}
