import assert from 'node:assert/strict';
import { test } from 'node:test';
import { applyOrder, isCustomised, isTypingTarget, movePath, shortcutSlot } from '../src/lib/navOrder.ts';

const tab = (to) => ({ to });
const items = ['/app', '/app/calendar', '/app/cases/inbox', '/app/clients'].map(tab);

test('a saved order wins, new tabs keep their default place at the end, and gone tabs drop out', () => {
  assert.deepEqual(
    applyOrder(items, ['/app/clients', '/app/old', '/app']).map((i) => i.to),
    ['/app/clients', '/app', '/app/calendar', '/app/cases/inbox'],
  );
  assert.equal(applyOrder(items, undefined), items);
});

test('moving a tab puts it where the other one was', () => {
  const paths = items.map((i) => i.to);
  assert.deepEqual(movePath(paths, '/app/clients', '/app/calendar'), ['/app', '/app/clients', '/app/calendar', '/app/cases/inbox']);
  assert.deepEqual(movePath(paths, '/app', '/app/clients'), ['/app/calendar', '/app/cases/inbox', '/app/clients', '/app']);
  assert.equal(movePath(paths, '/app/nope', '/app'), paths);
});

test('only a different order counts as customised', () => {
  const groups = [{ title: 'Workspace', items }];
  assert.equal(isCustomised(groups, {}), false);
  assert.equal(isCustomised(groups, { Workspace: items.map((i) => i.to) }), false);
  assert.equal(isCustomised(groups, { Workspace: ['/app/calendar'] }), true);
});

test('Option with a digit key is a shortcut, read by key position; other modifiers are not', () => {
  const key = (code, extra = {}) => ({ altKey: true, ctrlKey: false, metaKey: false, shiftKey: false, code, ...extra });
  assert.equal(shortcutSlot(key('Digit3')), 3);
  assert.equal(shortcutSlot(key('Digit0')), null);
  assert.equal(shortcutSlot(key('KeyA')), null);
  assert.equal(shortcutSlot(key('Digit3', { metaKey: true })), null);
  assert.equal(shortcutSlot(key('Digit3', { altKey: false })), null);
  assert.equal(isTypingTarget(null), false);
  assert.equal(isTypingTarget({ tagName: 'TEXTAREA' }), true);
  assert.equal(isTypingTarget({ tagName: 'DIV', isContentEditable: true }), true);
  assert.equal(isTypingTarget({ tagName: 'A' }), false);
});
