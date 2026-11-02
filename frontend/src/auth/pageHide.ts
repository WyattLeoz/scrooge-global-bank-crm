/** The User Management route that records "this page went away" against the session. */
export const PAGE_HIDDEN_PATH = '/v1/me/session/page-hidden';

type PageHideTarget = Pick<Window, 'addEventListener' | 'removeEventListener'>;
type Send = (url: string, init: RequestInit) => Promise<unknown>;

/**
 * While signed in, tells User Management when the page goes away, so the session's end is
 * recorded as a closed page at that moment rather than as a timeout half an hour later.
 *
 * Best effort and nothing more: the request ends no session, a later request on the same session
 * (a reload) cancels it, and a crash or killed tab sends nothing at all. `keepalive` lets it outlive
 * the page; `fetch` rather than `sendBeacon` because a beacon cannot carry `Authorization`. A page
 * kept in the back/forward cache (`persisted`) comes back, so it sends nothing. No user-initiated
 * header: going away is not activity. Errors are ignored, since nobody is left to see them.
 *
 * @returns a function that removes the listener
 */
export function watchPageHide(
  target: PageHideTarget,
  accessToken: () => string | null,
  url: string,
  send: Send = (input, init) => fetch(input, init),
): () => void {
  const onPageHide = (event: Event) => {
    if ((event as PageTransitionEvent).persisted) return;
    const token = accessToken();
    if (!token) return;
    try {
      send(url, { method: 'POST', keepalive: true, headers: { Authorization: `Bearer ${token}` } }).catch(() => undefined);
    } catch {
      // A browser that refuses the request outright is no different from one that never sent it.
    }
  };
  target.addEventListener('pagehide', onPageHide);
  return () => target.removeEventListener('pagehide', onPageHide);
}
