import assert from 'node:assert/strict';
import { test } from 'node:test';
import { isMac, matchShortcut, matchesQuery, withShortcut } from '../src/lib/shortcuts.ts';

const key = (code, mods = {}, target = null) => ({ code, altKey: false, ctrlKey: false, metaKey: false, shiftKey: false, target, ...mods });
const field = { tagName: 'INPUT' };
const page = { tagName: 'DIV' };

test('⌥ plus a letter runs an action, and other modifiers with it do not', () => {
  assert.equal(matchShortcut(key('KeyD', { altKey: true }, page)), 'debrief');
  assert.equal(matchShortcut(key('KeyR', { altKey: true }, page)), 'refresh');
  assert.equal(matchShortcut(key('KeyN', { altKey: true }, page)), 'new-case');
  assert.equal(matchShortcut(key('KeyK', { altKey: true }, page)), 'palette');
  assert.equal(matchShortcut(key('KeyD', { altKey: true, ctrlKey: true }, page)), null);
  assert.equal(matchShortcut(key('KeyD', { altKey: true, shiftKey: true }, page)), null);
  assert.equal(matchShortcut(key('KeyX', { altKey: true }, page)), null);
});

test('⌘K or Ctrl+K opens the palette even from a text field; ⌥ letters there keep typing', () => {
  assert.equal(matchShortcut(key('KeyK', { metaKey: true }, field)), 'palette');
  assert.equal(matchShortcut(key('KeyK', { ctrlKey: true }, field)), 'palette');
  assert.equal(matchShortcut(key('KeyK', { metaKey: true, shiftKey: true }, page)), null);
  assert.equal(matchShortcut(key('KeyD', { altKey: true }, field)), null);
  assert.equal(matchShortcut(key('Slash', { shiftKey: true, key: '?' }, field)), null);
});

test('? shows the sheet on any layout, and the browser keeps ⌘R, ⌘D and plain letters', () => {
  assert.equal(matchShortcut(key('Slash', { shiftKey: true, key: '?' }, page)), 'help');
  assert.equal(matchShortcut(key('Minus', { shiftKey: true, key: '?' }, page)), 'help');
  assert.equal(matchShortcut(key('Slash', { key: '/' }, page)), null);
  assert.equal(matchShortcut(key('KeyR', { metaKey: true }, page)), null);
  assert.equal(matchShortcut(key('KeyD', { metaKey: true }, page)), null);
  assert.equal(matchShortcut(key('KeyD', {}, page)), null);
});

test('labels follow the platform', () => {
  assert.equal(isMac('MacIntel'), true);
  assert.equal(isMac('Win32'), false);
  assert.equal(withShortcut('Refresh data', 'refresh', true), 'Refresh data (⌥R)');
  assert.equal(withShortcut('Refresh data', 'refresh', false), 'Refresh data (Alt+R)');
});

test('palette filtering matches every word, in any case', () => {
  assert.equal(matchesQuery('Go to Smart Case Desk', 'case desk'), true);
  assert.equal(matchesQuery('Debrief', 'DEB'), true);
  assert.equal(matchesQuery('New case', 'new client'), false);
  assert.equal(matchesQuery('Anything', '  '), true);
});
