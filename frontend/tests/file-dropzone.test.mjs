import assert from 'node:assert/strict';
import { test } from 'node:test';
import { extractDroppedFile, computeDragDepth } from '../src/components/ui/FileDropzone.tsx';
import { validateFile, formatFileSize, preventUnhandledDrop } from '../src/pages/onboarding/ClientDocumentUploadPage.tsx';

test('extractDroppedFile returns the first file when multiple files are dropped', () => {
  const file1 = { name: 'nric.pdf', size: 1000 };
  const file2 = { name: 'bill.pdf', size: 2000 };
  const result = extractDroppedFile({ files: [file1, file2] });
  assert.equal(result?.name, 'nric.pdf');
});

test('extractDroppedFile returns null when no files are present in dataTransfer', () => {
  assert.equal(extractDroppedFile({ files: [] }), null);
  assert.equal(extractDroppedFile(null), null);
});

test('computeDragDepth correctly manages nested child drag events without flicker', () => {
  let state = computeDragDepth(0, 'dragenter');
  assert.equal(state.depth, 1);
  assert.equal(state.isDragging, true);

  // Enter child element
  state = computeDragDepth(state.depth, 'dragenter');
  assert.equal(state.depth, 2);
  assert.equal(state.isDragging, true);

  // Leave child element
  state = computeDragDepth(state.depth, 'dragleave');
  assert.equal(state.depth, 1);
  assert.equal(state.isDragging, true);

  // Leave dropzone
  state = computeDragDepth(state.depth, 'dragleave');
  assert.equal(state.depth, 0);
  assert.equal(state.isDragging, false);
});

test('computeDragDepth resets on drop', () => {
  const state = computeDragDepth(2, 'drop');
  assert.equal(state.depth, 0);
  assert.equal(state.isDragging, false);
});

test('validateFile accepts valid PDF under 4.5MB', () => {
  const file = { name: 'passport.pdf', size: 4.0 * 1024 * 1024 };
  assert.equal(validateFile(file), null);
});

test('validateFile rejects PDF exceeding 4.5MB', () => {
  const file = { name: 'passport.pdf', size: 4.6 * 1024 * 1024 };
  const err = validateFile(file);
  assert.ok(err?.includes('exceeds maximum allowed size of 4.5MB'));
});

test('validateFile accepts valid images under 3.75MB', () => {
  for (const ext of ['.png', '.jpg', '.jpeg', '.webp', '.gif']) {
    const file = { name: `id${ext}`, size: 3.5 * 1024 * 1024 };
    assert.equal(validateFile(file), null);
  }
});

test('validateFile rejects images exceeding 3.75MB', () => {
  const file = { name: 'photo.jpg', size: 3.8 * 1024 * 1024 };
  const err = validateFile(file);
  assert.ok(err?.includes('exceeds maximum allowed size of 3.75MB'));
});

test('validateFile rejects unsupported extensions', () => {
  const file = { name: 'malicious.exe', size: 1000 };
  const err = validateFile(file);
  assert.ok(err?.includes('Unsupported file format (.exe)'));
});

test('validateFile rejects files without extension', () => {
  const file = { name: 'unknownfile', size: 1000 };
  const err = validateFile(file);
  assert.ok(err?.includes('File has no extension'));
});

test('formatFileSize formats sizes in KB and MB accurately', () => {
  assert.equal(formatFileSize(500 * 1024), '500.0 KB');
  assert.equal(formatFileSize(2 * 1024 * 1024), '2.00 MB');
});

test('preventUnhandledDrop cancels default browser navigation on outside drops', () => {
  let defaultPrevented = false;
  const mockEvent = {
    preventDefault: () => {
      defaultPrevented = true;
    },
  };
  preventUnhandledDrop(mockEvent);
  assert.equal(defaultPrevented, true);
});
