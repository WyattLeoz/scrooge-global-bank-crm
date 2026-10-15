import { API_MODE } from '@/api/http';
import { cognitoProvider } from './cognito';
import { mockProvider } from './mockProvider';

export interface Tokens {
  accessToken: string;
  refreshToken?: string;
  expiresAt: number;
}

/**
 * Where the sign-in ceremony ended. `onboarding` means the user just set a first
 * password and enrolled TOTP; `mfaRecovery` means they re-enrolled TOTP after an
 * administrator-started recovery.
 */
export type SignInOutcome = 'standard' | 'onboarding' | 'mfaRecovery';

export type AuthStep =
  | { kind: 'totp'; email: string; session: string }
  | { kind: 'newPassword'; email: string; session: string }
  | { kind: 'mfaSetup'; email: string; session: string; secret: string; afterNewPassword: boolean }
  | { kind: 'done'; tokens: Tokens; outcome: SignInOutcome };

export interface IdentityProvider {
  signIn(email: string, password: string): Promise<AuthStep>;
  answerTotp(step: Extract<AuthStep, { kind: 'totp' }>, code: string): Promise<AuthStep>;
  setNewPassword(step: Extract<AuthStep, { kind: 'newPassword' }>, password: string): Promise<AuthStep>;
  verifyMfaSetup(step: Extract<AuthStep, { kind: 'mfaSetup' }>, code: string): Promise<AuthStep>;
  refresh(tokens: Tokens): Promise<Tokens>;
}

export { AuthError } from './AuthError';

export const identityProvider: IdentityProvider = API_MODE === 'mock' ? mockProvider : cognitoProvider;
