import assert from 'node:assert/strict';
import { test } from 'node:test';
import { validateFile, formatFileSize, getUploadErrorMessage } from '../src/lib/onboardingUpload.ts';
import { ApiError } from '../src/api/http.ts';

test('Bedrock limits accept equality and reject one byte over in decimal bytes', () => {
  for (const [extension, limit] of [['pdf', 4_500_000], ...['png', 'jpg', 'jpeg', 'webp', 'gif'].map((ext) => [ext, 3_750_000])]) {
    assert.equal(validateFile({ name: `file.${extension.toUpperCase()}`, size: limit }), null);
    assert.match(validateFile({ name: `file.${extension}`, size: limit + 1 }), /Choose a smaller/);
  }
});
test('invalid extension and empty files stay blocked', () => {
  for (const name of ['file', 'file.exe']) assert.ok(validateFile({ name, size: 1 }));
  assert.ok(validateFile({ name: 'file.pdf', size: 0 }));
});
test('file sizes use decimal units', () => {
  assert.equal(formatFileSize(500_000), '500.0 KB');
  assert.equal(formatFileSize(4_500_000), '4.50 MB');
});
test('413 uses actionable safe copy regardless of response format', () => {
  for (const detail of [undefined, 'Internal exception detail']) {
    assert.equal(
      getUploadErrorMessage(new ApiError({ status: 413, detail })),
      'Upload too large. Each PDF must be 4.5 MB or smaller and each image 3.75 MB or smaller. Choose smaller files and try again.',
    );
  }
  assert.equal(getUploadErrorMessage(new Error('Try again later.')), 'Try again later.');
});
