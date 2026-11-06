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
  ChallengeParameters?: Record<string, string>;
  AuthenticationResult?: AuthenticationResult;
}

const friendlyErrors: Record<string, string> = {
  NotAuthorizedException: 'Incorrect email or password, or this account cannot sign in.',
  UserNotFoundException: 'Incorrect email or password, or this account cannot sign in.',
  CodeMismatchException: 'That authenticator code is not valid. Try the current code.',
  ExpiredCodeException: 'That code has expired. Try the current code.',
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
    if (type === 'InvalidPasswordException') throw new AuthError(passwordRejection(String(json.message ?? '')));
    throw new AuthError(friendlyErrors[type] ?? 'Sign-in could not be completed. Try again.');
  }
  return json as T;
}

/** Cognito's own reason, e.g. "Password must have symbol characters", in plain words. */
function passwordRejection(message: string) {
  const reason = message.replace(/^.*?:\s*/, '').trim();
  return reason
    ? `This password was not accepted: ${reason.replace(/\.$/, '')}. Check the list below and try again.`
    : 'This password was not accepted. Check the list below and try again.';
}

function toTokens(result: AuthenticationResult, refreshToken?: string): Tokens {
  return {
    accessToken: result.AccessToken,
    refreshToken: result.RefreshToken ?? refreshToken,
    expiresAt: Date.now() + result.ExpiresIn * 1000,
  };
}

async function next(
  email: string,
  username: string,
  response: ChallengeResponse,
  afterNewPassword = false,
  recovering = false,
): Promise<AuthStep> {
  if (response.AuthenticationResult) {
    return {
      kind: 'done',
      tokens: toTokens(response.AuthenticationResult),
      outcome: afterNewPassword ? 'onboarding' : recovering ? 'mfaRecovery' : 'standard',
    };
  }
  const session = response.Session ?? '';
  // Challenge responses must name the pool's username, which Cognito returns here.
  const poolUsername = response.ChallengeParameters?.USER_ID_FOR_SRP || username;
  switch (response.ChallengeName) {
    case 'SOFTWARE_TOKEN_MFA':
      return { kind: 'totp', email, username: poolUsername, session };
    case 'NEW_PASSWORD_REQUIRED':
      return { kind: 'newPassword', email, username: poolUsername, session };
    case 'MFA_SETUP': {
      const associated = await call<{ SecretCode: string; Session: string }>('AssociateSoftwareToken', { Session: session });
      return {
        kind: 'mfaSetup',
        email,
        username: poolUsername,
        session: associated.Session,
        secret: associated.SecretCode,
        afterNewPassword,
      };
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
    return next(email, email, response);
  },

  async answerTotp(step, code) {
    const response = await call<ChallengeResponse>('RespondToAuthChallenge', {
      ClientId: clientId,
      ChallengeName: 'SOFTWARE_TOKEN_MFA',
      Session: step.session,
      ChallengeResponses: { USERNAME: step.username, SOFTWARE_TOKEN_MFA_CODE: code },
    });
    return next(step.email, step.username, response);
  },

  async setNewPassword(step, password) {
    const response = await call<ChallengeResponse>('RespondToAuthChallenge', {
      ClientId: clientId,
      ChallengeName: 'NEW_PASSWORD_REQUIRED',
      Session: step.session,
      ChallengeResponses: { USERNAME: step.username, NEW_PASSWORD: password },
    });
    return next(step.email, step.username, response, true);
  },

  async beginMfaSetup(tokens, email) {
    const associated = await call<{ SecretCode: string }>('AssociateSoftwareToken', { AccessToken: tokens.accessToken });
    return {
      kind: 'mfaSetup',
      email,
      username: email,
      session: '',
      secret: associated.SecretCode,
      afterNewPassword: true,
      tokens,
    };
  },

  async verifyMfaSetup(step, code) {
    if (step.tokens) {
      // Registering with the access token of a user who is already signed in.
      const accessToken = step.tokens.accessToken;
      const checked = await call<{ Status: string }>('VerifySoftwareToken', {
        AccessToken: accessToken,
        UserCode: code,
        FriendlyDeviceName: 'Precision Ledger',
      });
      if (checked.Status !== 'SUCCESS') throw new AuthError('That authenticator code is not valid. Try the current code.');
      // User Management only activates staff with an active software token, so switch it on.
      await call('SetUserMFAPreference', {
        AccessToken: accessToken,
        SoftwareTokenMfaSettings: { Enabled: true, PreferredMfa: true },
      });
      return { kind: 'done', tokens: step.tokens, outcome: 'onboarding' };
    }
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
      ChallengeResponses: { USERNAME: step.username },
    });
    if (response.AuthenticationResult) {
      // Completing MFA_SETUP can leave the verified authenticator registered but not active.
      // User Management only activates staff with an active software token, so switch it on.
      await call('SetUserMFAPreference', {
        AccessToken: response.AuthenticationResult.AccessToken,
        SoftwareTokenMfaSettings: { Enabled: true, PreferredMfa: true },
      });
    }
    return next(step.email, step.username, response, step.afterNewPassword, !step.afterNewPassword);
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
