import { useState, useRef, useEffect, type FormEvent } from 'react';
import { useParams, useSearchParams } from 'react-router-dom';
import { useMutation, useQuery } from '@tanstack/react-query';
import { AlertCircle, CheckCircle2, FileText, Loader2, ShieldCheck, X } from 'lucide-react';
import { clientManagement } from '@/api/clientManagement';
import { BrandIcon } from '@/components/layout/BrandIcon';
import { Button } from '@/components/ui/Button';
import { Card } from '@/components/ui/Card';
import { Pill } from '@/components/ui/Badge';
import { Notice } from '@/components/ui/misc';
import { FileDropzone } from '@/components/ui/FileDropzone';

const ALLOWED_EXTENSIONS = ['.pdf', '.png', '.jpg', '.jpeg', '.webp', '.gif'];
const MAX_PDF_BYTES = 4.5 * 1024 * 1024; // 4.5 MB
const MAX_IMAGE_BYTES = 3.75 * 1024 * 1024; // 3.75 MB

export function preventUnhandledDrop(e: { preventDefault: () => void }): void {
  e.preventDefault();
}

export function formatFileSize(bytes: number): string {
  if (bytes < 1024 * 1024) {
    return `${(bytes / 1024).toFixed(1)} KB`;
  }
  return `${(bytes / (1024 * 1024)).toFixed(2)} MB`;
}

export function validateFile(file: { name: string; size: number }): string | null {
  const extIndex = file.name.lastIndexOf('.');
  if (extIndex === -1) {
    return 'File has no extension. Please upload a valid document (.pdf, .png, .jpg, .jpeg, .webp, .gif).';
  }
  const ext = file.name.slice(extIndex).toLowerCase();
  if (!ALLOWED_EXTENSIONS.includes(ext)) {
    return `Unsupported file format (${ext}). Supported formats: PDF, PNG, JPG, JPEG, WebP, GIF.`;
  }
  if (ext === '.pdf') {
    if (file.size > MAX_PDF_BYTES) {
      return `PDF file exceeds maximum allowed size of 4.5MB (${formatFileSize(file.size)}).`;
    }
  } else {
    if (file.size > MAX_IMAGE_BYTES) {
      return `Image file exceeds maximum allowed size of 3.75MB (${formatFileSize(file.size)}).`;
    }
  }
  return null;
}

export function ClientDocumentUploadPage() {
  const [searchParams] = useSearchParams();
  const routeParams = useParams<{ token?: string }>();
  const token = searchParams.get('token') || routeParams.token || '';

  const [idFile, setIdFile] = useState<File | null>(null);
  const [idError, setIdError] = useState<string | null>(null);

  const [addressFile, setAddressFile] = useState<File | null>(null);
  const [addressError, setAddressError] = useState<string | null>(null);

  const [submitted, setSubmitted] = useState(false);

  const idInputRef = useRef<HTMLInputElement>(null);
  const addressInputRef = useRef<HTMLInputElement>(null);

  useEffect(() => {
    window.addEventListener('dragover', preventUnhandledDrop);
    window.addEventListener('drop', preventUnhandledDrop);
    return () => {
      window.removeEventListener('dragover', preventUnhandledDrop);
      window.removeEventListener('drop', preventUnhandledDrop);
    };
  }, []);

  const infoQuery = useQuery({
    queryKey: ['public-onboarding-info', token],
    queryFn: () => clientManagement.getOnboardingInfo(token),
    enabled: Boolean(token),
    retry: false,
  });

  const uploadMutation = useMutation({
    mutationFn: async () => {
      if (!idFile || !addressFile) {
        throw new Error('Both identity document and proof of address are required.');
      }
      const formData = new FormData();
      formData.append('idDocument', idFile);
      formData.append('addressDocument', addressFile);
      return clientManagement.submitOnboardingDocuments(token, formData);
    },
    onSuccess: () => {
      setSubmitted(true);
    },
  });

  const handleIdSelect = (file: File) => {
    const error = validateFile(file);
    setIdError(error);
    setIdFile(file);
  };

  const handleAddressSelect = (file: File) => {
    const error = validateFile(file);
    setAddressError(error);
    setAddressFile(file);
  };

  const handleSubmit = (e: FormEvent) => {
    e.preventDefault();
    if (!idFile) {
      setIdError('Please select your identity document.');
      return;
    }
    if (!addressFile) {
      setAddressError('Please select your proof of address document.');
      return;
    }
    if (idError || addressError) return;
    uploadMutation.mutate();
  };

  const clientFirstName = infoQuery.data?.clientFirstName || infoQuery.data?.firstName || 'Client';

  return (
    <div className="flex min-h-screen flex-col bg-canvas text-ink">
      <header className="border-b border-line bg-white px-4 py-3 sm:px-6">
        <div className="mx-auto flex max-w-4xl items-center justify-between">
          <div className="flex items-center gap-3">
            <BrandIcon />
            <span className="text-sm font-semibold tracking-tight text-ink">
              Scrooge <span className="font-normal text-ink-secondary">CRM · Client verification</span>
            </span>
          </div>
          <div className="flex items-center gap-1 text-xs text-ink-secondary">
            <ShieldCheck className="size-4 text-emerald-600" />
            <span>Secure 256-bit document portal</span>
          </div>
        </div>
      </header>

      <main className="flex flex-1 items-center justify-center p-4 sm:p-6 md:p-10">
        <div className="w-full max-w-2xl">
          {!token ? (
            <Card className="p-6 sm:p-8 text-center">
              <div className="mx-auto flex size-12 items-center justify-center rounded-full bg-rose-50 text-rose-600">
                <AlertCircle className="size-6" />
              </div>
              <h1 className="mt-4 text-xl font-semibold text-ink">Verification link missing</h1>
              <p className="mt-2 text-sm text-ink-secondary">
                No verification token was found in your link. Please use the personalized magic link provided in your invitation email, or
                reach out to your relationship agent.
              </p>
            </Card>
          ) : infoQuery.isPending ? (
            <Card className="p-12 text-center">
              <Loader2 className="mx-auto size-8 animate-spin text-ink-secondary" />
              <p className="mt-3 text-sm text-ink-secondary">Validating verification link…</p>
            </Card>
          ) : infoQuery.isError ? (
            <Card className="p-6 sm:p-8 text-center">
              <div className="mx-auto flex size-12 items-center justify-center rounded-full bg-amber-50 text-amber-600">
                <AlertCircle className="size-6" />
              </div>
              <h1 className="mt-4 text-xl font-semibold text-ink">Invalid or expired link</h1>
              <p className="mt-2 text-sm text-ink-secondary">
                This verification link has expired or has already been used. Please contact your Scrooge CRM agent to request a new document
                submission link.
              </p>
            </Card>
          ) : submitted ? (
            // Sending documents is a once-only moment, so the confirmation rises in and its tick pops a beat later.
            <Card className="animate-[rise-in_260ms_var(--ease-out)] p-6 sm:p-8">
              <div className="text-center">
                <div className="mx-auto flex size-12 animate-[pop-in_240ms_var(--ease-out)_80ms_both] items-center justify-center rounded-full bg-emerald-50 text-emerald-600">
                  <CheckCircle2 className="size-6" />
                </div>
                <h1 className="mt-4 text-2xl font-semibold text-ink">Documents submitted</h1>
                <p className="mt-2 text-sm text-ink-secondary">
                  Thank you, <span className="font-medium text-ink">{clientFirstName}</span>. We have received your documents and initiated
                  automated verification.
                </p>
              </div>

              <div className="mt-6 rounded-lg border border-line bg-slate-50 p-4">
                <div className="flex items-center justify-between pb-3 border-b border-line">
                  <span className="eyebrow">Status</span>
                  <Pill tone="sky">Processing automated checks</Pill>
                </div>
                <dl className="mt-3 space-y-2 text-xs">
                  <div className="flex items-center justify-between gap-3">
                    <dt className="shrink-0 text-ink-secondary">Identity document</dt>
                    <dd className="truncate font-mono font-medium text-ink">
                      {idFile?.name} ({idFile ? formatFileSize(idFile.size) : ''})
                    </dd>
                  </div>
                  <div className="flex items-center justify-between gap-3">
                    <dt className="shrink-0 text-ink-secondary">Proof of address</dt>
                    <dd className="truncate font-mono font-medium text-ink">
                      {addressFile?.name} ({addressFile ? formatFileSize(addressFile.size) : ''})
                    </dd>
                  </div>
                </dl>
              </div>

              <div className="mt-6">
                <Notice tone="slate">
                  Our system verifies document authenticity, NRIC checksum, name match, and address recency. Your assigned agent will review
                  the verification outcome to finalize your account onboarding. You may safely close this tab.
                </Notice>
              </div>
            </Card>
          ) : (
            <Card className="p-6 sm:p-8">
              <div>
                <div className="flex items-center gap-2">
                  <span className="rounded-md bg-sky-50 px-2 py-0.5 text-xs font-medium text-sky-700">Step 1 of 1</span>
                  <span className="text-xs text-ink-secondary">Identity verification</span>
                </div>
                <h1 className="mt-2 text-2xl font-semibold text-ink">Welcome, {clientFirstName}</h1>
                <p className="mt-1 text-sm text-ink-secondary">
                  Please upload your identity and proof of address documents to complete account verification.
                </p>
              </div>

              <div className="mt-4">
                <Notice tone="slate">
                  Accepted formats: <strong className="font-semibold text-ink">PDF</strong> (up to 4.5MB), or{' '}
                  <strong className="font-semibold text-ink">PNG, JPG, JPEG, WebP, GIF</strong> (up to 3.75MB).
                </Notice>
              </div>

              <form onSubmit={handleSubmit} className="mt-6 space-y-6">
                {/* 1. Identity Document */}
                <div className="rounded-lg border border-line bg-white p-4">
                  <div className="flex items-start justify-between">
                    <div>
                      <label htmlFor="idDocument" className="text-sm font-semibold text-ink">
                        1. Identity document (NRIC or passport) <span className="text-rose-600">*</span>
                      </label>
                      <p className="mt-0.5 text-xs text-ink-secondary">
                        Color scan or clear photograph of the front and back of your Singapore NRIC, or your passport biodata page.
                      </p>
                    </div>
                  </div>

                  {idFile ? (
                    <div className="mt-3 flex animate-[fade-in_200ms_var(--ease-out)] items-center justify-between rounded-md border border-line bg-slate-50 px-3 py-2">
                      <div className="flex items-center gap-2 min-w-0">
                        <FileText className="size-4 shrink-0 text-ink-secondary" />
                        <span className="truncate text-xs font-medium text-ink">{idFile.name}</span>
                        <span className="shrink-0 font-mono text-[11px] text-ink-secondary">({formatFileSize(idFile.size)})</span>
                      </div>
                      <button
                        type="button"
                        onClick={() => {
                          setIdFile(null);
                          setIdError(null);
                          if (idInputRef.current) idInputRef.current.value = '';
                        }}
                        className="-my-1 -mr-1.5 ml-2 inline-flex size-8 shrink-0 items-center justify-center rounded-md text-ink-secondary hover:bg-slate-200 hover:text-ink transition-colors"
                        aria-label={`Remove ${idFile.name}`}
                      >
                        <X className="size-3.5" />
                      </button>
                    </div>
                  ) : (
                    <FileDropzone
                      id="idDocument"
                      inputRef={idInputRef}
                      accept=".pdf,.png,.jpg,.jpeg,.webp,.gif"
                      promptText="Click or drag and drop identity document"
                      activePromptText="Drop identity document here"
                      subtext="PDF up to 4.5MB, images up to 3.75MB"
                      onFileSelected={handleIdSelect}
                    />
                  )}

                  {idError && (
                    <p className="mt-2 flex animate-[fade-in_150ms_var(--ease-out)] items-center gap-1.5 text-xs text-rose-600">
                      <AlertCircle className="size-3.5 shrink-0" />
                      <span>{idError}</span>
                    </p>
                  )}
                </div>

                {/* 2. Proof of Address */}
                <div className="rounded-lg border border-line bg-white p-4">
                  <div className="flex items-start justify-between">
                    <div>
                      <label htmlFor="addressDocument" className="text-sm font-semibold text-ink">
                        2. Proof of address <span className="text-rose-600">*</span>
                      </label>
                      <p className="mt-0.5 text-xs text-ink-secondary">
                        Utility bill, telecommunications bill, or bank statement issued within the past 3 months showing your full name and
                        residential address.
                      </p>
                    </div>
                  </div>

                  {addressFile ? (
                    <div className="mt-3 flex animate-[fade-in_200ms_var(--ease-out)] items-center justify-between rounded-md border border-line bg-slate-50 px-3 py-2">
                      <div className="flex items-center gap-2 min-w-0">
                        <FileText className="size-4 shrink-0 text-ink-secondary" />
                        <span className="truncate text-xs font-medium text-ink">{addressFile.name}</span>
                        <span className="shrink-0 font-mono text-[11px] text-ink-secondary">({formatFileSize(addressFile.size)})</span>
                      </div>
                      <button
                        type="button"
                        onClick={() => {
                          setAddressFile(null);
                          setAddressError(null);
                          if (addressInputRef.current) addressInputRef.current.value = '';
                        }}
                        className="-my-1 -mr-1.5 ml-2 inline-flex size-8 shrink-0 items-center justify-center rounded-md text-ink-secondary hover:bg-slate-200 hover:text-ink transition-colors"
                        aria-label={`Remove ${addressFile.name}`}
                      >
                        <X className="size-3.5" />
                      </button>
                    </div>
                  ) : (
                    <FileDropzone
                      id="addressDocument"
                      inputRef={addressInputRef}
                      accept=".pdf,.png,.jpg,.jpeg,.webp,.gif"
                      promptText="Click or drag and drop proof of address"
                      activePromptText="Drop proof of address here"
                      subtext="PDF up to 4.5MB, images up to 3.75MB"
                      onFileSelected={handleAddressSelect}
                    />
                  )}

                  {addressError && (
                    <p className="mt-2 flex animate-[fade-in_150ms_var(--ease-out)] items-center gap-1.5 text-xs text-rose-600">
                      <AlertCircle className="size-3.5 shrink-0" />
                      <span>{addressError}</span>
                    </p>
                  )}
                </div>

                {uploadMutation.isError && (
                  <Notice tone="rose">
                    {uploadMutation.error instanceof Error
                      ? uploadMutation.error.message
                      : 'An error occurred while uploading documents. Please check your files and try again.'}
                  </Notice>
                )}

                <div className="pt-2">
                  <Button
                    type="submit"
                    variant="primary"
                    className="w-full justify-center py-2.5 text-sm"
                    loading={uploadMutation.isPending}
                    disabled={!idFile || !addressFile || Boolean(idError) || Boolean(addressError)}
                    icon={<ShieldCheck className="size-4" />}
                  >
                    {uploadMutation.isPending ? 'Submitting and validating…' : 'Submit documents for verification'}
                  </Button>
                </div>
              </form>
            </Card>
          )}
        </div>
      </main>

      <footer className="border-t border-line bg-white py-4 text-center text-xs text-ink-secondary">
        &copy; {new Date().getFullYear()} Scrooge CRM. Precision Banking & Wealth Management.
      </footer>
    </div>
  );
}
