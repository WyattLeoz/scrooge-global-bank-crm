// PKCE (RFC 7636) helpers for the public browser client.
//
// A public client holds no secret, so authorization-code sign-in is protected by a per-attempt
// code verifier that never leaves the browser and is never sent in the authorize request. The
// verifier is single-use and short-lived; its SHA-256 challenge is what the provider sees up front.
//
// References: RFC 7636 (Proof Key for Code Exchange) and RFC 9700 (OAuth 2.0 Security Best Current
// Practice).

const VERIFIER_ALPHABET = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~';

/** Base64url without padding, the encoding RFC 7636 requires for the code challenge. */
export function base64UrlEncode(bytes: Uint8Array): string {
  let binary = '';
  for (const byte of bytes) binary += String.fromCharCode(byte);
  return btoa(binary).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}

function randomString(byteLength: number): string {
  const bytes = new Uint8Array(byteLength);
  globalThis.crypto.getRandomValues(bytes);
  let out = '';
  for (const byte of bytes) out += VERIFIER_ALPHABET[byte % VERIFIER_ALPHABET.length];
  return out;
}

/** A 48-character code verifier (within RFC 7636's required 43–128 character range). */
export function randomVerifier(): string {
  return randomString(48);
}

/** An opaque, unguessable anti-CSRF `state` value. */
export function randomState(): string {
  return randomString(24);
}

/** The S256 challenge for a verifier: base64url(SHA-256(ASCII(verifier))). */
export async function codeChallengeS256(verifier: string): Promise<string> {
  const digest = await globalThis.crypto.subtle.digest('SHA-256', new TextEncoder().encode(verifier));
  return base64UrlEncode(new Uint8Array(digest));
}
