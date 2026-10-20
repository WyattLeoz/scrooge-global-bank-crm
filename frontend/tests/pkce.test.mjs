import assert from 'node:assert/strict';
import { test } from 'node:test';
import { base64UrlEncode, codeChallengeS256, randomState, randomVerifier } from '../src/auth/pkce.ts';

const VERIFIER_PATTERN = /^[A-Za-z0-9\-._~]+$/;

test('base64url drops padding and uses the url-safe alphabet', () => {
  const encoded = base64UrlEncode(new Uint8Array([251, 255, 190]));
  assert.equal(encoded, '-_--');
  assert.equal(/[+/=]/.test(encoded), false);
});

test('verifier and state use only the unreserved alphabet at a safe length', () => {
  const verifier = randomVerifier();
  assert.ok(verifier.length >= 43 && verifier.length <= 128, `verifier length ${verifier.length}`);
  assert.match(verifier, VERIFIER_PATTERN);
  assert.match(randomState(), VERIFIER_PATTERN);
});

test('two verifiers differ', () => {
  assert.notEqual(randomVerifier(), randomVerifier());
});

// RFC 7636 Appendix B.
test('S256 challenge matches the RFC 7636 worked example', async () => {
  const challenge = await codeChallengeS256('dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk');
  assert.equal(challenge, 'E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM');
});

test('the challenge is deterministic for a verifier', async () => {
  const verifier = randomVerifier();
  assert.equal(await codeChallengeS256(verifier), await codeChallengeS256(verifier));
});
