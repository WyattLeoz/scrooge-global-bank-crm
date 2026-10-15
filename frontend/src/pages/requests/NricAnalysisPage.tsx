import { useEffect, useRef, useState, type ChangeEvent } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { FileImage, Upload, Loader2, RefreshCw } from 'lucide-react';
import { clientManagement } from '@/api/clientManagement';
import { ANALYSIS_MODE, documentAnalysis, type AnalysisJob, type DemoOutcome } from '@/api/documentAnalysis';
import { newId } from '@/api/http';
import { TopBar } from '@/components/layout/TopBarSlot';
import { Button, ButtonLink } from '@/components/ui/Button';
import { Card, PageHeader } from '@/components/ui/Card';
import { Pill } from '@/components/ui/Badge';
import { SelectField, TextField } from '@/components/ui/Field';
import { ErrorPanel, Notice } from '@/components/ui/misc';

const labels = {
  QUEUED: 'Queued',
  RUNNING: 'Analysing NRIC',
  COMPLETED: 'Ready for review',
  PARTIAL: 'Partially completed',
  FAILED: 'Analysis failed',
};
const fieldLabels: Record<string, string> = {
  fullName: 'Full name',
  documentNumber: 'NRIC number',
  dateOfBirth: 'Date of birth',
  expiryDate: 'Expiry date',
};
const testing = ANALYSIS_MODE === 'tester' || ANALYSIS_MODE === 'dev';
const percent = (value: number) => `${(value * 100).toFixed(1)}%`;

export function NricAnalysisPage() {
  const [params, setParams] = useSearchParams();
  const [clientId, setClientId] = useState(params.get('client') ?? (testing ? (import.meta.env.VITE_DOCUMENT_TEST_CLIENT_ID ?? '') : ''));
  const [clientSearch, setClientSearch] = useState('');
  const [file, setFile] = useState<File | null>(null);
  const [preview, setPreview] = useState<string | null>(null);
  const [password, setPassword] = useState('');
  const [analysisReference, setAnalysisReference] = useState(params.get('analysis') ?? '');
  const [job, setJob] = useState<AnalysisJob | null>(null);
  const [mask, setMask] = useState<string | null>(null);
  const [error, setError] = useState<unknown>(null);
  const [pollError, setPollError] = useState<unknown>(null);
  const [maskError, setMaskError] = useState<unknown>(null);
  const [submitting, setSubmitting] = useState(false);
  const [loadingMask, setLoadingMask] = useState(false);
  const [outcome, setOutcome] = useState<DemoOutcome>('complete');
  const [showDetails, setShowDetails] = useState(false);
  const requestKey = useRef(newId());
  const input = useRef<HTMLInputElement>(null);
  const busy = submitting || job?.status === 'QUEUED' || job?.status === 'RUNNING';
  const selectedClient = useQuery({
    queryKey: ['clients', clientId],
    queryFn: () => clientManagement.get(clientId),
    enabled: !!clientId && !testing,
  });
  const clients = useQuery({
    queryKey: ['clients', 'nric-picker', clientSearch],
    queryFn: () => clientManagement.list({ search: clientSearch || undefined, page: 0, size: 100 }),
    enabled: !testing,
  });
  const choices = clients.data?.items ?? [];
  const options = choices.map((c) => ({ value: c.clientId, label: `${c.firstName} ${c.lastName}` }));
  if (selectedClient.data && !choices.some((c) => c.clientId === clientId))
    options.unshift({ value: clientId, label: `${selectedClient.data.firstName} ${selectedClient.data.lastName}` });

  useEffect(() => {
    if (!file) {
      setPreview(null);
      return;
    }
    const url = URL.createObjectURL(file);
    setPreview(url);
    return () => URL.revokeObjectURL(url);
  }, [file]);
  useEffect(
    () => () => {
      if (mask) URL.revokeObjectURL(mask);
    },
    [mask],
  );
  const analysisId = job?.analysisId;
  const analysisClientId = job?.clientId;
  const pollActive = !!job && ['QUEUED', 'RUNNING'].includes(job.status);
  useEffect(() => {
    if (!analysisId || !analysisClientId || !pollActive || pollError !== null) return;
    let cancelled = false;
    const started = Date.now();
    let timer: ReturnType<typeof setTimeout>;
    async function poll() {
      try {
        const next = await documentAnalysis.get(analysisClientId!, analysisId!, { password });
        if (cancelled) return;
        setJob(next);
        setPollError(null);
        if (['QUEUED', 'RUNNING'].includes(next.status)) {
          if (Date.now() - started > 120000) {
            setPollError(new Error('Analysis is taking longer than expected. Resume checking when ready.'));
            return;
          }
          timer = setTimeout(poll, 1500);
        }
      } catch (failure) {
        if (!cancelled) setPollError(failure);
      }
    }
    timer = setTimeout(poll, 700);
    return () => {
      cancelled = true;
      clearTimeout(timer);
    };
  }, [analysisId, analysisClientId, pollActive, pollError, password]);

  async function selectFile(e: ChangeEvent<HTMLInputElement>) {
    const next = e.target.files?.[0];
    e.target.value = '';
    if (!next) return;
    setError(null);
    try {
      if (!['image/jpeg', 'image/png'].includes(next.type)) throw new Error('Upload a JPEG or PNG image of an NRIC.');
      if (!next.size || next.size > 5 * 1024 * 1024) throw new Error('Choose a non-empty image no larger than 5 MiB.');
      const bitmap = await createImageBitmap(next);
      const { width, height } = bitmap;
      bitmap.close();
      if (width < 64 || height < 64 || width > 4096 || height > 4096 || width * height > 4000000)
        throw new Error('Use an image between 64 and 4096 pixels per side, with at most 4 million pixels.');
      setFile(next);
      setJob(null);
      setMask(null);
      setMaskError(null);
      setShowDetails(false);
      requestKey.current = newId();
    } catch (failure) {
      setError(failure);
    }
  }
  async function loadSampleImage() {
    const canvas = document.createElement('canvas');
    canvas.width = 640;
    canvas.height = 400;
    const context = canvas.getContext('2d')!;
    context.fillStyle = '#f5f5f3';
    context.fillRect(0, 0, 640, 400);
    context.fillStyle = '#626861';
    context.font = '22px sans-serif';
    context.textAlign = 'center';
    context.fillText('SAMPLE IMAGE', 320, 180);
    context.font = '16px sans-serif';
    context.fillText('NRIC workspace preview · no personal data', 320, 220);
    const blob = await new Promise<Blob | null>((resolve) => canvas.toBlob(resolve, 'image/png'));
    if (!blob) {
      setError(new Error('Sample image could not be created.'));
      return;
    }
    reset();
    setFile(new File([blob], 'sample-nric-preview.png', { type: 'image/png' }));
    setShowDetails(false);
  }
  async function submit() {
    if (!file || !clientId) return;
    setSubmitting(true);
    setError(null);
    setPollError(null);
    setMask(null);
    setMaskError(null);
    try {
      const submitted = await documentAnalysis.submit(clientId, file, requestKey.current, { password }, outcome);
      setJob(submitted);
      setAnalysisReference(submitted.analysisId);
      if (ANALYSIS_MODE !== 'mock') setParams({ client: clientId, analysis: submitted.analysisId });
    } catch (failure) {
      setError(failure);
    } finally {
      setSubmitting(false);
    }
  }
  async function resumeAnalysis() {
    setError(null);
    setSubmitting(true);
    setPollError(null);
    setMask(null);
    setMaskError(null);
    try {
      const existing = await documentAnalysis.get(clientId, analysisReference.trim(), { password });
      setJob(existing);
      setParams({ client: clientId, analysis: existing.analysisId });
    } catch (failure) {
      setError(failure);
    } finally {
      setSubmitting(false);
    }
  }
  async function loadMask() {
    if (!job) return;
    setLoadingMask(true);
    setMaskError(null);
    try {
      setMask(URL.createObjectURL(await documentAnalysis.mask(job.clientId, job.analysisId, { password })));
    } catch (failure) {
      setMaskError(failure);
    } finally {
      setLoadingMask(false);
    }
  }
  function reset() {
    setJob(null);
    setMask(null);
    setMaskError(null);
    setPollError(null);
    setError(null);
    requestKey.current = newId();
  }
  const result = job?.result;
  const simulated = ANALYSIS_MODE === 'mock' || result?.simulated || result?.ocr?.simulated;

  return (
    <>
      <TopBar
        crumbs={[{ label: 'Client requests' }, { label: 'NRIC analysis' }]}
        actions={
          <ButtonLink to="/app/cases/inbox">
            Request inbox <span className="text-ink-muted">Preview</span>
          </ButtonLink>
        }
      />
      <PageHeader title="NRIC analysis" description="Upload an NRIC image and review the extracted text and tampering evidence." />
      <div className="mb-6">
        <Notice>
          {simulated || ANALYSIS_MODE === 'dev'
            ? 'Simulated analysis. Results are sample data, not findings from your image. Use a sample NRIC for this preview.'
            : testing
              ? 'Test connection. Analysis is limited to the configured test client.'
              : 'Analysis supports your review. Client verification is a separate agent decision.'}
        </Notice>
      </div>
      <div className="grid items-start gap-8 xl:grid-cols-[minmax(0,420px)_minmax(0,1fr)]">
        <section className="space-y-5" aria-label="NRIC upload">
          <div className="space-y-4">
            {testing ? (
              <TextField
                label="Test client ID"
                value={clientId}
                disabled={!!busy}
                onChange={(e) => {
                  setClientId(e.target.value);
                  reset();
                }}
              />
            ) : (
              <>
                <TextField
                  label="Find client"
                  value={clientSearch}
                  disabled={!!busy}
                  onChange={(e) => setClientSearch(e.target.value)}
                  placeholder="Search by name, email or phone"
                />
                <SelectField
                  label="Client"
                  value={clientId}
                  disabled={!!busy || clients.isPending}
                  placeholder="Select a client"
                  options={options}
                  onChange={(e) => {
                    setClientId(e.target.value);
                    setParams({ client: e.target.value });
                    reset();
                  }}
                />
                {clients.isError && <ErrorPanel error={clients.error} onRetry={() => void clients.refetch()} />}
              </>
            )}
            {testing && (
              <TextField
                label="Analysis service password"
                type="password"
                value={password}
                onChange={(e) => setPassword(e.target.value)}
                autoComplete="off"
                hint="Used for this session only; never saved."
              />
            )}
            {ANALYSIS_MODE === 'mock' && (
              <SelectField
                label="Preview scenario"
                value={outcome}
                disabled={!!busy}
                onChange={(e) => {
                  setOutcome(e.target.value as DemoOutcome);
                  reset();
                }}
                options={[
                  { value: 'complete', label: 'OCR and tampering results' },
                  { value: 'partial', label: 'OCR succeeds, tampering unavailable' },
                  { value: 'failed', label: 'Analysis fails' },
                ]}
              />
            )}
          </div>
          <input
            ref={input}
            type="file"
            accept="image/jpeg,image/png"
            aria-label="NRIC image"
            className="sr-only"
            disabled={!!busy}
            onChange={(e) => void selectFile(e)}
          />
          <button
            type="button"
            disabled={!!busy}
            onClick={() => input.current?.click()}
            className="flex w-full flex-col items-center gap-2 rounded-lg border border-dashed border-line bg-[#fafaf9] px-6 py-9 text-center transition-colors hover:border-ink-muted disabled:opacity-60"
          >
            <Upload className="mb-1 size-5 text-ink-secondary" aria-hidden />
            <span className="text-sm font-medium">{file ? 'Choose another NRIC image' : 'Choose NRIC image'}</span>
            <span className="text-xs text-ink-secondary">JPEG or PNG · up to 5 MiB</span>
          </button>
          {ANALYSIS_MODE === 'mock' && (
            <Button disabled={!!busy} onClick={() => void loadSampleImage()}>
              Use sample image
            </Button>
          )}
          {file && (
            <div className="flex items-center gap-3 text-sm">
              <FileImage className="size-4 shrink-0 text-ink-muted" aria-hidden />
              <span className="min-w-0 flex-1 break-all">{file.name}</span>
              <span className="shrink-0 text-xs text-ink-secondary">{(file.size / 1024).toFixed(0)} KB</span>
            </div>
          )}
          {preview && (
            <figure>
              <img src={preview} alt="Selected NRIC for review" className="max-h-64 w-full rounded-md border border-line object-contain" />
              <figcaption className="mt-2 text-xs text-ink-secondary">
                Original image. {ANALYSIS_MODE === 'mock' ? 'Remains in your browser.' : 'Uploaded when you start analysis.'}
              </figcaption>
            </figure>
          )}
          {error != null && <ErrorPanel error={error} />}
          <div className="flex flex-wrap gap-2">
            <Button
              variant="primary"
              disabled={!file || !clientId || !!busy || !!job || (testing && !password)}
              loading={submitting}
              onClick={() => void submit()}
            >
              {submitting ? 'Uploading' : error ? 'Retry upload' : 'Analyse NRIC'}
            </Button>
            {job && !busy && <Button onClick={reset}>Start new analysis</Button>}
          </div>
          {ANALYSIS_MODE !== 'mock' && (
            <details className="border-t border-line pt-4">
              <summary className="cursor-pointer text-sm font-medium">Resume an existing analysis</summary>
              <div className="mt-4 space-y-3">
                <TextField
                  label="Existing analysis reference"
                  value={analysisReference}
                  disabled={!!busy}
                  onChange={(e) => setAnalysisReference(e.target.value)}
                  placeholder="Analysis UUID"
                />
                <Button
                  disabled={!clientId || !analysisReference.trim() || !!busy || (testing && !password)}
                  onClick={() => void resumeAnalysis()}
                >
                  Load analysis
                </Button>
                <p className="text-xs text-ink-secondary">Select the same client and enter the reference from a previous submission.</p>
              </div>
            </details>
          )}
        </section>
        <section aria-label="Analysis results" aria-live="polite" className="min-w-0">
          {!job ? (
            <div className="flex min-h-72 flex-col justify-center border-y border-line py-10">
              <h2 className="text-base font-medium">Ready when you are</h2>
              <p className="mt-2 max-w-md text-sm text-ink-secondary">
                Select a client and NRIC image. Extracted details and review evidence will appear here after analysis.
              </p>
            </div>
          ) : (
            <div className="space-y-6">
              <div className="flex flex-wrap items-center justify-between gap-3 border-b border-line pb-4">
                <h2 className="text-base font-semibold">Analysis results</h2>
                <Pill tone={job.status === 'FAILED' ? 'rose' : job.status === 'PARTIAL' ? 'amber' : 'slate'}>{labels[job.status]}</Pill>
              </div>
              {busy && !pollError && (
                <p className="flex items-center gap-2 text-sm text-ink-secondary">
                  <Loader2 className="size-4 animate-spin" />
                  Processing your image. You can keep this page open while it runs.
                </p>
              )}
              {pollError != null && (
                <>
                  <ErrorPanel error={pollError} />
                  <Button
                    icon={<RefreshCw className="size-3.5" />}
                    onClick={() => {
                      setPollError(null);
                    }}
                  >
                    Resume checking
                  </Button>
                </>
              )}
              {result && (
                <>
                  {simulated && (
                    <Notice tone="amber">
                      Sample results. These values and the mask are illustrative and do not describe the uploaded NRIC.
                    </Notice>
                  )}
                  {result.failures && result.failures.length > 0 && (
                    <Notice tone="amber">
                      {job.status === 'PARTIAL'
                        ? 'Only part of the analysis completed. Review the available evidence or start a new analysis.'
                        : 'Analysis could not complete. Start a new analysis to try again.'}
                      <ul className="mt-2 space-y-1">
                        {result.failures.map((failure) => (
                          <li key={failure}>
                            {failure === 'OCR_FAILED'
                              ? 'Text extraction unavailable'
                              : failure === 'INFERENCE_FAILED'
                                ? 'Tampering analysis unavailable'
                                : 'Image processing unavailable'}
                          </li>
                        ))}
                      </ul>
                    </Notice>
                  )}
                  {result.ocr && (
                    <Card className="p-5">
                      <div className="mb-4 flex flex-wrap items-center justify-between gap-3">
                        <h3 className="text-sm font-semibold">Extracted details</h3>
                        <Button size="sm" variant="ghost" onClick={() => setShowDetails((v) => !v)}>
                          {showDetails ? 'Hide personal details' : 'Reveal personal details'}
                        </Button>
                      </div>
                      <dl className="divide-y divide-line-subtle">
                        {Object.entries(result.ocr.fields ?? {}).map(([key, field]) => (
                          <div key={key} className="flex flex-wrap justify-between gap-3 py-3 text-sm">
                            <dt className="text-ink-secondary">{fieldLabels[key] ?? key}</dt>
                            <dd className="text-right">
                              {!field.candidates.length ? (
                                <span className="text-ink-muted">Not extracted</span>
                              ) : (
                                <>
                                  {field.candidates.map((candidate, index) => (
                                    <span key={index} className="block">
                                      {showDetails ? candidate.value : '••••••••'}
                                    </span>
                                  ))}
                                  {field.status === 'AMBIGUOUS' && (
                                    <span className="text-xs text-amber-700">Multiple candidates — review original</span>
                                  )}
                                </>
                              )}
                            </dd>
                          </div>
                        ))}
                      </dl>
                      <details className="mt-4 border-t border-line pt-4">
                        <summary className="cursor-pointer text-sm font-medium">OCR text</summary>
                        <div className="mt-3 space-y-2 text-sm text-ink-secondary">
                          {result.ocr.lines?.length ? (
                            result.ocr.lines.map((line) => (
                              <p key={line.id}>{showDetails ? line.text : 'Hidden — reveal personal details to view'}</p>
                            ))
                          ) : (
                            <p>No text extracted. Inspect the original image.</p>
                          )}
                        </div>
                      </details>
                    </Card>
                  )}
                  {result.tampering && (
                    <Card className="p-5">
                      <h3 className="text-sm font-semibold">Tampering evidence</h3>
                      <dl className="mt-4 grid grid-cols-2 gap-4">
                        <div>
                          <dt className="text-xs text-ink-secondary">Maximum pixel score</dt>
                          <dd className="mt-1 text-xl font-medium tnum">{result.tampering.maxTamperingScore.toFixed(2)}</dd>
                        </div>
                        <div>
                          <dt className="text-xs text-ink-secondary">Flagged image area</dt>
                          <dd className="mt-1 text-xl font-medium tnum">{percent(result.tampering.flaggedFraction)}</dd>
                        </div>
                      </dl>
                      <p className="mt-4 text-xs text-ink-secondary">
                        Scores are model evidence, not an authenticity probability. White areas in the mask indicate flagged pixels.
                      </p>
                      {result.tampering.maskAvailable && (
                        <Button className="mt-4" loading={loadingMask} onClick={() => void loadMask()}>
                          {mask ? 'Reload mask' : 'View tampering mask'}
                        </Button>
                      )}
                      {maskError != null && (
                        <div className="mt-3">
                          <ErrorPanel error={maskError} />
                        </div>
                      )}
                      {mask && (
                        <figure className="mt-4">
                          <img
                            src={mask}
                            alt={
                              simulated
                                ? 'Illustrative mask fixture, unrelated to uploaded image'
                                : 'Tampering mask; white pixels are flagged'
                            }
                            className="max-h-72 w-full rounded border border-line bg-black object-contain"
                          />
                          <figcaption className="mt-2 text-xs text-ink-secondary">
                            {simulated ? 'Illustrative sample mask' : 'Review alongside the original NRIC image'}
                          </figcaption>
                        </figure>
                      )}
                    </Card>
                  )}
                  <div className="border-t border-line pt-4">
                    <p className="text-sm text-ink-secondary">
                      Analysis does not approve or reject this client. Review the original NRIC before making a verification decision.
                    </p>
                    {!testing && (
                      <Link
                        to={`/app/clients/${job.clientId}`}
                        className="mt-3 inline-block text-sm font-medium underline underline-offset-4"
                      >
                        Open client verification
                      </Link>
                    )}
                  </div>
                </>
              )}
              <p className="break-all text-xs text-ink-muted">Analysis reference: {job.analysisId}</p>
            </div>
          )}
        </section>
      </div>
    </>
  );
}
