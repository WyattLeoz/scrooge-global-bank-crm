import type { ReactNode } from 'react';
import { createPortal } from 'react-dom';
import { TopBarTargets } from './TopBarSlot';

export function LifecyclePageFrame({ breadcrumb, actions, children }: { breadcrumb: ReactNode; actions?: ReactNode; children: ReactNode }) {
  return (
    <>
      <TopBarTargets.Consumer>
        {({ crumbs, actions: actionTarget }) => (
          <>
            {crumbs ? createPortal(<span className="text-[13px] font-medium text-ink">{breadcrumb}</span>, crumbs) : null}
            {actions && actionTarget ? createPortal(actions, actionTarget) : null}
          </>
        )}
      </TopBarTargets.Consumer>
      {children}
    </>
  );
}
