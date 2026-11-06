import { AuthError } from './AuthError';
import type { AuthStep, IdentityProvider } from './provider';

// Any non-empty password and any six-digit code are accepted. Pending users walk
// through first-password and TOTP enrolment exactly like the Cognito flow.

const loadServer = () => import('@/mock/server');
const SESSION_HOURS = 8;

function requireCode(code: string) {
  if (!/^\d{6}$/.test(code)) throw new AuthError('Enter the six-digit code from your authenticator app.');
}

async function tokensFor(email: string, outcome: 'standard' | 'onboarding' | 'mfaRecovery'): Promise<AuthStep> {
  const server = await loadServer();
  const user = server.mockUsers().find((u) => u.email === email);
  if (!user) throw new AuthError('Incorrect email or password, or this account cannot sign in.');
  return {
    kind: 'done',
    tokens: { accessToken: server.mockOpenSession(user.id), expiresAt: Date.now() + SESSION_HOURS * 3600_000 },
    outcome,
  };
}

export const mockProvider: IdentityProvider = {
  async signIn(email, password) {
    await new Promise((r) => setTimeout(r, 300));
    const normalized = email.trim().toLowerCase();
    const user = (await loadServer()).mockUsers().find((u) => u.email === normalized);
    if (!user || !password || user.status === 'DISABLED' || user.status === 'DELETED') {
      throw new AuthError('Incorrect email or password, or this account cannot sign in.');
    }
    if (user.status === 'PENDING') return { kind: 'newPassword', email: normalized, username: normalized, session: 'mock' };
    return { kind: 'totp', email: normalized, username: normalized, session: 'mock' };
  },

  async answerTotp(step, code) {
    requireCode(code);
    return tokensFor(step.email, 'standard');
  },

  async setNewPassword(step, password) {
    if (password.length < 12) throw new AuthError('Use at least 12 characters for the new password.');
    return {
      kind: 'mfaSetup',
      email: step.email,
      username: step.username,
      session: 'mock',
      secret: 'JBSWY3DPEHPK3PXPLEDGER2026',
      afterNewPassword: true,
    };
  },

  async beginMfaSetup(tokens, email) {
    return {
      kind: 'mfaSetup',
      email,
      username: email,
      session: 'mock',
      secret: 'JBSWY3DPEHPK3PXPLEDGER2026',
      afterNewPassword: true,
      tokens,
    };
  },

  async verifyMfaSetup(step, code) {
    if (step.tokens) {
      requireCode(code);
      return { kind: 'done', tokens: step.tokens, outcome: 'onboarding' };
    }
    requireCode(code);
    return tokensFor(step.email, step.afterNewPassword ? 'onboarding' : 'mfaRecovery');
  },

  async refresh(tokens) {
    return tokens;
  },
};
