import { useState, useRef, type DragEvent, type ChangeEvent, type RefObject } from 'react';
import { UploadCloud } from 'lucide-react';

export interface FileDropzoneProps {
  id: string;
  inputRef?: RefObject<HTMLInputElement | null>;
  accept?: string;
  promptText: string;
  activePromptText?: string;
  subtext?: string;
  onFileSelected: (file: File) => void;
  disabled?: boolean;
  className?: string;
}

export function extractDroppedFile(dataTransfer: { files?: ArrayLike<File> | null } | null): File | null {
  if (!dataTransfer?.files || dataTransfer.files.length === 0) {
    return null;
  }
  return dataTransfer.files[0] ?? null;
}

export function computeDragDepth(
  currentDepth: number,
  eventType: 'dragenter' | 'dragleave' | 'drop',
): { depth: number; isDragging: boolean } {
  if (eventType === 'drop') {
    return { depth: 0, isDragging: false };
  }
  if (eventType === 'dragenter') {
    const depth = currentDepth + 1;
    return { depth, isDragging: depth > 0 };
  }
  const depth = Math.max(0, currentDepth - 1);
  return { depth, isDragging: depth > 0 };
}

export function FileDropzone({
  id,
  inputRef: externalInputRef,
  accept,
  promptText,
  activePromptText = 'Drop document here',
  subtext,
  onFileSelected,
  disabled = false,
  className = '',
}: FileDropzoneProps) {
  const [isDragging, setIsDragging] = useState(false);
  const dragDepthRef = useRef(0);
  const internalInputRef = useRef<HTMLInputElement>(null);
  const activeInputRef = externalInputRef || internalInputRef;

  const handleDragEnter = (e: DragEvent<HTMLButtonElement>) => {
    e.preventDefault();
    e.stopPropagation();
    if (disabled) return;
    const next = computeDragDepth(dragDepthRef.current, 'dragenter');
    dragDepthRef.current = next.depth;
    setIsDragging(next.isDragging);
  };

  const handleDragOver = (e: DragEvent<HTMLButtonElement>) => {
    e.preventDefault();
    e.stopPropagation();
    if (disabled) return;
    e.dataTransfer.dropEffect = 'copy';
  };

  const handleDragLeave = (e: DragEvent<HTMLButtonElement>) => {
    e.preventDefault();
    e.stopPropagation();
    if (disabled) return;
    const next = computeDragDepth(dragDepthRef.current, 'dragleave');
    dragDepthRef.current = next.depth;
    setIsDragging(next.isDragging);
  };

  const handleDrop = (e: DragEvent<HTMLButtonElement>) => {
    e.preventDefault();
    e.stopPropagation();
    if (disabled) return;
    const next = computeDragDepth(dragDepthRef.current, 'drop');
    dragDepthRef.current = next.depth;
    setIsDragging(next.isDragging);

    const file = extractDroppedFile(e.dataTransfer);
    if (file) {
      onFileSelected(file);
    }
  };

  const handleClick = () => {
    if (disabled) return;
    activeInputRef.current?.click();
  };

  const handleInputChange = (e: ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    if (file) {
      onFileSelected(file);
    }
    e.target.value = '';
  };

  return (
    <div className={`mt-3 ${className}`}>
      <input
        ref={activeInputRef}
        id={id}
        name={id}
        type="file"
        accept={accept}
        className="hidden"
        onChange={handleInputChange}
        disabled={disabled}
      />
      <button
        type="button"
        disabled={disabled}
        onClick={handleClick}
        onDragEnter={handleDragEnter}
        onDragOver={handleDragOver}
        onDragLeave={handleDragLeave}
        onDrop={handleDrop}
        className={`flex w-full cursor-pointer flex-col items-center justify-center rounded-lg border-2 border-dashed p-6 text-center transition-[border-color,background-color,box-shadow] duration-150 ease-out focus:outline-none focus-visible:ring-2 focus-visible:ring-slate-900 ${
          isDragging
            ? 'border-sky-500 bg-sky-50/60 ring-2 ring-sky-200'
            : 'border-line-subtle hover:border-ink-secondary hover:bg-slate-50/50'
        } ${disabled ? 'cursor-not-allowed opacity-50' : ''}`}
      >
        <UploadCloud
          aria-hidden="true"
          className={`size-6 transition-[color,scale] duration-150 ease-out ${isDragging ? 'scale-110 text-sky-600' : 'text-ink-secondary'}`}
        />
        <span className={`mt-1 text-xs font-medium transition-colors ${isDragging ? 'text-sky-700' : 'text-ink'}`}>
          {isDragging ? activePromptText : promptText}
        </span>
        {subtext && (
          <span className={`text-[11px] transition-colors ${isDragging ? 'text-sky-600/80' : 'text-ink-secondary'}`}>{subtext}</span>
        )}
      </button>
    </div>
  );
}
