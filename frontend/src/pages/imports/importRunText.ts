import type { ImportRunFailure } from '@/api/types';

/** What a run with no file shows in place of its name: the file server couldn't be listed. */
export const NO_FILE = "Couldn't reach the file server";

/** The stage a run stopped at, in words. A run with no file stopped before it could read one. */
export function failureStage(failure: ImportRunFailure, hasFile: boolean) {
  if (failure.stage === 'FETCH') return hasFile ? 'Reading the file' : 'Reaching the file server';
  return failure.stage === 'VALIDATE' ? 'Checking the file' : 'Saving';
}

const formats: Record<string, string> = {
  CSV_V1: 'CSV v1',
  XLSX: 'Excel workbook (XLSX)',
  XML: 'XML',
  JSON: 'JSON',
  BINARY: 'Binary',
  TEXT: 'Plain text',
  EMPTY: 'Empty',
};

/** The format the importer detected from the file's content, which may not match its extension. */
export function fileFormat(format: string) {
  return formats[format] ?? format;
}
