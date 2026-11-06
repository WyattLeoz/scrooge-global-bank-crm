import assert from 'node:assert/strict';
import { createElement } from 'react';
import { renderToStaticMarkup } from 'react-dom/server';
import { test } from 'node:test';
import { AnswerChart, chartData } from '../src/pages/lake/AnswerChart.tsx';

const weekly = {
  sql: 'SELECT week, disputes FROM x',
  columns: ['week', 'disputes'],
  rows: [
    ['2026-10-05 00:00:00+00:00', 3],
    ['2026-10-12 00:00:00+00:00', '6.0'],
  ],
  error: null,
  chart: { type: 'line', x: 'week', y: ['disputes'], title: 'Disputes per week' },
};

test('a charted query becomes points, with weeks as dates and decimals as numbers', () => {
  assert.deepEqual(chartData(weekly)?.points, [
    { week: '2026-10-05', disputes: 3 },
    { week: '2026-10-12', disputes: 6 },
  ]);
});

test('no chart is drawn without a hint, from a failed query, one row, a missing column or text values', () => {
  assert.equal(chartData({ ...weekly, chart: undefined }), null);
  assert.equal(chartData({ ...weekly, error: 'failed' }), null);
  assert.equal(chartData({ ...weekly, rows: weekly.rows.slice(0, 1) }), null);
  assert.equal(chartData({ ...weekly, chart: { ...weekly.chart, y: ['cases'] } }), null);
  assert.equal(chartData({ ...weekly, rows: [...weekly.rows, ['2026-10-19', 'many']] }), null);
});

test('an empty value is a gap, not a zero', () => {
  const points = chartData({ ...weekly, rows: [...weekly.rows, ['2026-10-19 00:00:00+00:00', null]] })?.points;
  assert.equal(points?.[2].disputes, null);
});

test('the chart is titled and labelled for screen readers', () => {
  const html = renderToStaticMarkup(createElement(AnswerChart, { data: chartData(weekly) }));
  assert.match(html, /<figcaption[^>]*>Disputes per week<\/figcaption>/);
  assert.match(html, /aria-label="Line chart of disputes by week"/);
});
