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
  // `username` is the pool's own username for follow-up challenges. Staff sign in with their
  // email, which is only an alias: the pool's username is the CRM user id.
  | { kind: 'totp'; email: string; username: string; session: string }
  | { kind: 'newPassword'; email: string; username: string; session: string }
  // `tokens` is set when the user already holds access tokens: the pool no longer pushes the setup
  // challenge (MFA is optional there), so the page registers the authenticator with those tokens.
  | {
      kind: 'mfaSetup';
      email: string;
      username: string;
      session: string;
      secret: string;
      afterNewPassword: boolean;
      tokens?: Tokens;
    }
  | { kind: 'done'; tokens: Tokens; outcome: SignInOutcome };

export interface IdentityProvider {
  signIn(email: string, password: string): Promise<AuthStep>;
  answerTotp(step: Extract<AuthStep, { kind: 'totp' }>, code: string): Promise<AuthStep>;
  setNewPassword(step: Extract<AuthStep, { kind: 'newPassword' }>, password: string): Promise<AuthStep>;
  /** Starts authenticator registration for a signed-in user whose account setup lacks one. */
  beginMfaSetup(tokens: Tokens, email: string): Promise<Extract<AuthStep, { kind: 'mfaSetup' }>>;
  verifyMfaSetup(step: Extract<AuthStep, { kind: 'mfaSetup' }>, code: string): Promise<AuthStep>;
  refresh(tokens: Tokens): Promise<Tokens>;
}

export { AuthError } from './AuthError';

export const identityProvider: IdentityProvider = API_MODE === 'mock' ? mockProvider : cognitoProvider;

// Additive hosted-login API. Main's password/TOTP and mock providers above are unchanged.
export {
  SIGN_IN_PATH,
  SIGN_IN_CALLBACK_PATH,
  SIGNED_OUT_PATH,
  ProviderError,
  isSafeReturnPath,
  createCognitoProvider,
  cognitoProviderConfig,
} from './hostedProvider';
export type {
  ProviderErrorCode,
  ProviderConfig,
  ProviderTokens,
  TransactionStorage,
  AuthProvider,
  CognitoProviderDeps,
} from './hostedProvider';
