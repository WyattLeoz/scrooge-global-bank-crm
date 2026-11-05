import { ApiError } from '../api/http';

const ALLOWED_EXTENSIONS = ['.pdf', '.png', '.jpg', '.jpeg', '.webp', '.gif'];
const MAX_PDF_BYTES = 4_500_000;
const MAX_IMAGE_BYTES = 3_750_000;

export function formatFileSize(bytes: number): string {
  return bytes < 1_000_000 ? `${(bytes / 1_000).toFixed(1)} KB` : `${(bytes / 1_000_000).toFixed(2)} MB`;
}

export function validateFile(file: { name: string; size: number }): string | null {
  const extIndex = file.name.lastIndexOf('.');
  if (extIndex === -1) return 'File has no extension. Please upload a valid document (.pdf, .png, .jpg, .jpeg, .webp, .gif).';
  const ext = file.name.slice(extIndex).toLowerCase();
  if (!ALLOWED_EXTENSIONS.includes(ext)) return `Unsupported file format (${ext}). Supported formats: PDF, PNG, JPG, JPEG, WebP, GIF.`;
  if (file.size === 0) return 'This file is empty. Choose a document with content.';
  if (ext === '.pdf' && file.size > MAX_PDF_BYTES) return 'PDF exceeds the 4.5 MB limit. Choose a smaller PDF.';
  if (ext !== '.pdf' && file.size > MAX_IMAGE_BYTES) return 'Image exceeds the 3.75 MB limit. Choose a smaller image.';
  return null;
}

export function getUploadErrorMessage(error: unknown): string {
  if (error instanceof ApiError && error.status === 413) {
    return 'Upload too large. Each PDF must be 4.5 MB or smaller and each image 3.75 MB or smaller. Choose smaller files and try again.';
  }
  return error instanceof Error ? error.message : 'An error occurred while uploading documents. Please check your files and try again.';
}
