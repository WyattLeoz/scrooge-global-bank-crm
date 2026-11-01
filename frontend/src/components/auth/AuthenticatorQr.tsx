import { useEffect, useState } from 'react';
import QRCode from 'qrcode';

const ISSUER = 'Precision Ledger';

/** The standard authenticator-app link; every major authenticator app reads it from a QR code. */
export function authenticatorUri(email: string, secret: string) {
  const label = encodeURIComponent(`${ISSUER}:${email}`);
  const params = new URLSearchParams({ secret, issuer: ISSUER, algorithm: 'SHA1', digits: '6', period: '30' });
  return `otpauth://totp/${label}?${params}`;
}

/** Scan-to-enrol QR code, with the setup key as a fallback for people who cannot scan. */
export function AuthenticatorQr({ email, secret }: { email: string; secret: string }) {
  const [image, setImage] = useState<string | null>(null);
  const [showKey, setShowKey] = useState(false);

  useEffect(() => {
    let active = true;
    QRCode.toDataURL(authenticatorUri(email, secret), { errorCorrectionLevel: 'M', margin: 1, width: 208 })
      .then((url) => active && setImage(url))
      .catch(() => active && setShowKey(true));
    return () => {
      active = false;
    };
  }, [email, secret]);

  return (
    <div className="rounded-lg border border-line bg-slate-50 p-4">
      <ol className="space-y-1 text-[12px] text-ink-secondary">
        <li>1. Open your authenticator app (Google Authenticator, Microsoft Authenticator or Authy).</li>
        <li>2. Tap + or “Add account”, then “Scan a QR code”.</li>
        <li>3. Scan this code, then type the six-digit code the app shows below.</li>
      </ol>
      <div className="mt-3 flex justify-center">
        {image ? (
          <img
            src={image}
            alt="QR code to add this account to your authenticator app"
            width={208}
            height={208}
            className="rounded-md bg-white p-2"
          />
        ) : (
          <div className="flex size-52 items-center justify-center rounded-md bg-white text-[12px] text-ink-muted">Preparing QR code…</div>
        )}
      </div>
      <button
        type="button"
        onClick={() => setShowKey((value) => !value)}
        className="mt-3 text-[12px] font-medium text-ink-secondary underline-offset-2 hover:text-ink hover:underline transition-colors"
      >
        {showKey ? 'Hide setup key' : 'Can’t scan? Enter a setup key instead'}
      </button>
      {showKey && (
        <div className="mt-2 animate-[fade-in_180ms_var(--ease-out)]">
          <p className="font-mono text-sm font-semibold break-all text-ink tnum">{secret.replace(/(.{4})/g, '$1 ').trim()}</p>
          <p className="mt-1 text-[11px] text-ink-legal">In the app choose “Enter a setup key”, paste this key and use time-based codes.</p>
        </div>
      )}
    </div>
  );
}
