import { useCallback, useEffect, useState } from 'react';
import { CalendarDays } from 'lucide-react';
import { Card } from '../ui/Card';
import { Button } from '../ui/Button';
import { Notice } from '../ui/misc';
import { ApiError } from '../../api/http';
import type { MeetingSources } from '../../api/clientRequests';
import { useMailboxApi, useMeetingSourcesApi } from '../../api/useCasesApi';
import { BUILT_IN_MEETINGS_TEXT, calendarStateText, firefliesStateText } from './meetingNotes';

const message = (e: unknown) => (e instanceof ApiError ? (e.detail ?? e.title ?? 'Something went wrong') : 'Something went wrong');

/** Where the agent's meetings come from: Google Calendar (through the Gmail connection) and their own Fireflies key. */
export function MeetingSourcesPanel() {
  const api = useMeetingSourcesApi();
  const mailbox = useMailboxApi();
  const [sources, setSources] = useState<MeetingSources | null>(null);
  const [key, setKey] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);

  const load = useCallback(() => {
    api
      .status()
      .then(setSources)
      .catch((e) => setError(message(e)));
  }, [api]);

  useEffect(load, [load]);

  async function run(action: () => Promise<void>) {
    setBusy(true);
    setError(null);
    setNotice(null);
    try {
      await action();
    } catch (e) {
      setError(message(e));
    } finally {
      setBusy(false);
    }
  }

  const reconnectGoogle = () =>
    run(async () => {
      const { authorizationUrl } = await mailbox.connect();
      window.location.assign(authorizationUrl);
    });

  const saveKey = () =>
    run(async () => {
      await api.saveFireflies(key.trim());
      setKey('');
      load();
      setNotice('Fireflies connected.');
    });

  const removeKey = () =>
    run(async () => {
      await api.disconnectFireflies();
      load();
      setNotice('Fireflies key removed.');
    });

  const calendar = sources?.calendar.state;
  const fireflies = sources?.fireflies;

  return (
    <Card className="p-5">
      <div className="flex items-start gap-3">
        <span className="mt-0.5 rounded-md bg-slate-100 p-2 text-slate-600">
          <CalendarDays size={16} aria-hidden />
        </span>
        <div className="min-w-0 flex-1">
          <h2 className="text-sm font-semibold text-ink">Meeting sources</h2>
          <p className="mt-0.5 text-xs text-slate-500">Find your meetings with a client and keep the checked facts on their case.</p>

          {sources?.builtIn ? (
            <p className="mt-3 text-xs text-slate-600">{BUILT_IN_MEETINGS_TEXT}</p>
          ) : (
            <>
              <div className="mt-3 flex flex-wrap items-center justify-between gap-2">
                <p className="text-xs text-slate-600">
                  <span className="font-medium text-ink">Google Calendar.</span> {calendar ? calendarStateText(calendar) : 'Checking…'}
                </p>
                {(calendar === 'RECONNECT_FOR_CALENDAR' || calendar === 'NOT_CONNECTED') && (
                  <Button size="sm" variant="secondary" onClick={reconnectGoogle} loading={busy} disabled={busy}>
                    Reconnect
                  </Button>
                )}
              </div>

              <div className="mt-3">
                <p className="text-xs text-slate-600">
                  <span className="font-medium text-ink">Fireflies.</span>{' '}
                  {fireflies ? firefliesStateText(fireflies.state, fireflies.accountEmail) : 'Checking…'}
                </p>
                {fireflies?.state === 'CONNECTED' ? (
                  <div className="mt-2">
                    <Button size="sm" variant="ghost" onClick={removeKey} loading={busy} disabled={busy}>
                      Remove key
                    </Button>
                  </div>
                ) : (
                  fireflies?.state === 'NOT_CONNECTED' && (
                    <form
                      className="mt-2 flex flex-wrap gap-2"
                      onSubmit={(e) => {
                        e.preventDefault();
                        if (key.trim()) void saveKey();
                      }}
                    >
                      <input
                        type="password"
                        autoComplete="off"
                        className="h-9 min-w-0 flex-1 rounded-md border border-line px-3 text-sm"
                        placeholder="Fireflies API key"
                        aria-label="Fireflies API key"
                        value={key}
                        onChange={(e) => setKey(e.target.value)}
                      />
                      <Button size="sm" variant="primary" type="submit" loading={busy} disabled={busy || !key.trim()}>
                        Save key
                      </Button>
                    </form>
                  )
                )}
              </div>
            </>
          )}

          {notice && (
            <div className="mt-3">
              <Notice tone="emerald">{notice}</Notice>
            </div>
          )}
          {error && (
            <div className="mt-3">
              <Notice tone="rose">{error}</Notice>
            </div>
          )}
        </div>
      </div>
    </Card>
  );
}
