import { getRuntimeConfig } from '@/runtime-config';
import { AuthError } from './AuthError';
import type { AuthStep, IdentityProvider, Tokens } from './provider';

// Talks to the Cognito user-pool JSON API directly. The app client must allow
// USER_PASSWORD_AUTH and have no client secret. Only the access token is used
// for API calls; ID tokens are never sent to the services.

const region = getRuntimeConfig().awsRegion || import.meta.env.VITE_COGNITO_REGION || 'ap-southeast-1';
const clientId = getRuntimeConfig().cognitoClientId || import.meta.env.VITE_COGNITO_CLIENT_ID || '';

interface AuthenticationResult {
  AccessToken: string;
  RefreshToken?: string;
  ExpiresIn: number;
}

interface ChallengeResponse {
  ChallengeName?: string;
  Session?: string;
  AuthenticationResult?: AuthenticationResult;
}

const friendlyErrors: Record<string, string> = {
  NotAuthorizedException: 'Incorrect email or password, or this account cannot sign in.',
  UserNotFoundException: 'Incorrect email or password, or this account cannot sign in.',
  CodeMismatchException: 'That authenticator code is not valid. Try the current code.',
  ExpiredCodeException: 'That code has expired. Try the current code.',
  InvalidPasswordException: 'The new password does not meet the password policy.',
  EnableSoftwareTokenMFAException: 'That authenticator code is not valid. Try the current code.',
  TooManyRequestsException: 'Too many attempts. Wait a moment and try again.',
};

async function call<T>(target: string, body: Record<string, unknown>): Promise<T> {
  if (!clientId) throw new AuthError('Sign-in is not configured: configure the Cognito app client in runtime-config.json.');
  let response: Response;
  try {
    response = await fetch(`https://cognito-idp.${region}.amazonaws.com/`, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/x-amz-json-1.1',
        'X-Amz-Target': `AWSCognitoIdentityProviderService.${target}`,
      },
      body: JSON.stringify(body),
    });
  } catch {
    throw new AuthError('The identity provider is unreachable. Try again shortly.');
  }
  const json = (await response.json().catch(() => ({}))) as Record<string, unknown>;
  if (!response.ok) {
    const type =
      String(json.__type ?? '')
        .split('#')
        .pop() ?? '';
    throw new AuthError(friendlyErrors[type] ?? 'Sign-in could not be completed. Try again.');
  }
  return json as T;
}

function toTokens(result: AuthenticationResult, refreshToken?: string): Tokens {
  return {
    accessToken: result.AccessToken,
    refreshToken: result.RefreshToken ?? refreshToken,
    expiresAt: Date.now() + result.ExpiresIn * 1000,
  };
}

async function next(email: string, response: ChallengeResponse, afterNewPassword = false, recovering = false): Promise<AuthStep> {
  if (response.AuthenticationResult) {
    return {
      kind: 'done',
      tokens: toTokens(response.AuthenticationResult),
      outcome: afterNewPassword ? 'onboarding' : recovering ? 'mfaRecovery' : 'standard',
    };
  }
  const session = response.Session ?? '';
  switch (response.ChallengeName) {
    case 'SOFTWARE_TOKEN_MFA':
      return { kind: 'totp', email, session };
    case 'NEW_PASSWORD_REQUIRED':
      return { kind: 'newPassword', email, session };
    case 'MFA_SETUP': {
      const associated = await call<{ SecretCode: string; Session: string }>('AssociateSoftwareToken', { Session: session });
      return { kind: 'mfaSetup', email, session: associated.Session, secret: associated.SecretCode, afterNewPassword };
    }
    default:
      throw new AuthError('This sign-in step is not supported. Contact an administrator.');
  }
}

export const cognitoProvider: IdentityProvider = {
  async signIn(email, password) {
    const response = await call<ChallengeResponse>('InitiateAuth', {
      AuthFlow: 'USER_PASSWORD_AUTH',
      ClientId: clientId,
      AuthParameters: { USERNAME: email, PASSWORD: password },
    });
    return next(email, response);
  },

  async answerTotp(step, code) {
    const response = await call<ChallengeResponse>('RespondToAuthChallenge', {
      ClientId: clientId,
      ChallengeName: 'SOFTWARE_TOKEN_MFA',
      Session: step.session,
      ChallengeResponses: { USERNAME: step.email, SOFTWARE_TOKEN_MFA_CODE: code },
    });
    return next(step.email, response);
  },

  async setNewPassword(step, password) {
    const response = await call<ChallengeResponse>('RespondToAuthChallenge', {
      ClientId: clientId,
      ChallengeName: 'NEW_PASSWORD_REQUIRED',
      Session: step.session,
      ChallengeResponses: { USERNAME: step.email, NEW_PASSWORD: password },
    });
    return next(step.email, response, true);
  },

  async verifyMfaSetup(step, code) {
    const verified = await call<{ Status: string; Session: string }>('VerifySoftwareToken', {
      Session: step.session,
      UserCode: code,
      FriendlyDeviceName: 'Precision Ledger',
    });
    if (verified.Status !== 'SUCCESS') throw new AuthError('That authenticator code is not valid. Try the current code.');
    const response = await call<ChallengeResponse>('RespondToAuthChallenge', {
      ClientId: clientId,
      ChallengeName: 'MFA_SETUP',
      Session: verified.Session,
      ChallengeResponses: { USERNAME: step.email },
    });
    return next(step.email, response, step.afterNewPassword, !step.afterNewPassword);
  },

  async refresh(tokens) {
    if (!tokens.refreshToken) throw new AuthError('Session cannot be refreshed.');
    const response = await call<ChallengeResponse>('InitiateAuth', {
      AuthFlow: 'REFRESH_TOKEN_AUTH',
      ClientId: clientId,
      AuthParameters: { REFRESH_TOKEN: tokens.refreshToken },
    });
    if (!response.AuthenticationResult) throw new AuthError('Session cannot be refreshed.');
    return toTokens(response.AuthenticationResult, tokens.refreshToken);
  },
};
