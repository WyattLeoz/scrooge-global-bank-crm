import assert from 'node:assert/strict';
import { createElement } from 'react';
import { renderToStaticMarkup } from 'react-dom/server';
import { test } from 'node:test';
import { ServiceChip } from '../src/pages/audit/shared.tsx';

for (const [source, label] of Object.entries({
  USER_MANAGEMENT: 'user-management',
  CLIENT_MANAGEMENT: 'client-management',
  ACCOUNT_MANAGEMENT: 'account-management',
  ENGAGEMENT_OUTREACH: 'engagement-outreach',
  LAKE_EXPORTER: 'ask-the-lake',
})) {
  test(`shared audit service chip labels ${source}`, () => {
    const html = renderToStaticMarkup(createElement(ServiceChip, { service: source }));
    assert.match(html, new RegExp(`>${label}</span>$`));
  });
}
