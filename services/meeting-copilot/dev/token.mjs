// Mints a local access token for a seeded persona.
//
//   node services/meeting-copilot/dev/token.mjs maya            -> curl-ready line + browser snippet
//   node services/meeting-copilot/dev/token.mjs ben --raw       -> only the token
//   node services/meeting-copilot/dev/token.mjs maya --scopes "aws.cognito.signin.user.admin"   (missing-scope test)
//
// Paste the printed snippet into the browser console on http://localhost:5173 (one tab = one signed-in user).
// The app reads exactly this sessionStorage entry (frontend/src/auth/session.tsx), so no frontend change is needed.

import { HUMAN_SCOPES, loadSeed, mintHumanToken } from './lib.mjs';

const args = process.argv.slice(2);
const persona = args.find((arg) => !arg.startsWith('--'));
const flag = (name) => {
  const index = args.indexOf(`--${name}`);
  return index >= 0 ? args[index + 1] : undefined;
};

const seed = loadSeed();
const user = seed.users.find((candidate) => candidate.key === persona);
if (!user) {
  console.error(`Usage: node token.mjs <${seed.users.map((u) => u.key).join('|')}> [--raw] [--ttl seconds] [--scopes "a b c"]`);
  process.exit(2);
}

const ttlSeconds = Number.parseInt(flag('ttl') ?? '', 10) || 12 * 3600;
const scopes = flag('scopes')?.split(/\s+/).filter(Boolean) ?? HUMAN_SCOPES;
const accessToken = mintHumanToken(user, { scopes, ttlSeconds });

if (args.includes('--raw')) {
  console.log(accessToken);
} else {
  const stored = JSON.stringify({ accessToken, expiresAt: Date.now() + ttlSeconds * 1000 });
  console.log(`# ${user.firstName} ${user.lastName} (${user.role}, ${user.status}) - ${user.email} - expires in ${Math.round(ttlSeconds / 3600)}h`);
  console.log('# curl:    -H "Authorization: Bearer <token below>"');
  console.log(accessToken);
  console.log('\n# Browser console on http://localhost:5173 :');
  console.log(`sessionStorage.setItem('precision-ledger-tokens', ${JSON.stringify(stored)}); location.reload();`);
}
