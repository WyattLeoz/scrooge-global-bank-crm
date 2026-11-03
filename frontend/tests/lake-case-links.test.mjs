import assert from 'node:assert/strict';
import { createElement } from 'react';
import { renderToStaticMarkup } from 'react-dom/server';
import { MemoryRouter } from 'react-router-dom';
import { test } from 'node:test';
import { CaseLinks } from '../src/pages/lake/caseLinks.tsx';

const render = (text) => renderToStaticMarkup(createElement(MemoryRouter, null, createElement(CaseLinks, { text })));

test('each case number in an answer links to its case page', () => {
  const html = render('CASE-2026-1001 and CASE-2026-1002 are still open.');
  assert.match(html, /<a [^>]*href="\/app\/cases\/CASE-2026-1001"[^>]*>CASE-2026-1001<\/a> and /);
  assert.match(html, /href="\/app\/cases\/CASE-2026-1002"/);
  assert.match(html, / are still open\.$/);
});

test('text without a case number, or a token that only looks like one, stays plain', () => {
  assert.equal(render('There are 12 open cases.'), 'There are 12 open cases.');
  assert.equal(render('case_7f3a9c0d1e2f3a4b'), 'case_7f3a9c0d1e2f3a4b');
  assert.equal(render('XCASE-2026-1001'), 'XCASE-2026-1001');
});
