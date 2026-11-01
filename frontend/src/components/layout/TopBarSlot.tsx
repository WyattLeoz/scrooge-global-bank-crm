import { createContext, Fragment, useContext, type ReactNode } from 'react';
import { createPortal } from 'react-dom';
import { Link } from 'react-router-dom';
import { ChevronRight } from 'lucide-react';

export interface Crumb {
  label: ReactNode;
  to?: string;
}

export const TopBarTargets = createContext<{ crumbs: HTMLElement | null; actions: HTMLElement | null }>({
  crumbs: null,
  actions: null,
});

/** Lets a page place its breadcrumb trail and primary actions in the shared header. */
export function TopBar({ crumbs, actions }: { crumbs: Crumb[]; actions?: ReactNode }) {
  const targets = useContext(TopBarTargets);
  return (
    <>
      {targets.crumbs &&
        createPortal(
          <nav aria-label="Breadcrumb">
            <ol className="flex min-w-0 items-center gap-1.5 text-[13px]">
              {crumbs.map((c, i) => {
                const last = i === crumbs.length - 1;
                return (
                  <Fragment key={i}>
                    <li
                      className={`min-w-0 truncate ${last ? 'font-medium text-ink' : 'hidden text-ink-secondary sm:block'}`}
                      aria-current={last ? 'page' : undefined}
                    >
                      {c.to && !last ? (
                        <Link to={c.to} className="hover:text-ink transition-colors">
                          {c.label}
                        </Link>
                      ) : (
                        c.label
                      )}
                    </li>
                    {!last && <ChevronRight className="hidden size-3.5 shrink-0 text-ink-muted sm:block" aria-hidden />}
                  </Fragment>
                );
              })}
            </ol>
          </nav>,
          targets.crumbs,
        )}
      {targets.actions && actions && createPortal(actions, targets.actions)}
    </>
  );
}
