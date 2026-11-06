import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { API_MODE, ApiError, getRuntimeConfig, newId, onSessionInvalid, setAccessToken } from '@/api/http';
import { joinUrl } from '@/api/url';
import type { CrmUser } from '@/api/types';
import { userManagement } from '@/api/userManagement';
import { PAGE_HIDDEN_PATH, watchPageHide } from './pageHide';
import { identityProvider, type SignInOutcome, type Tokens } from './provider';

const TOKEN_KEY = 'precision-ledger-tokens';
const CREDENTIAL_TRANSITION_KEY = 'precision-ledger-credential-transition';

export type SignOutReason = 'logout' | 'expired' | 'password-changed' | 'mfa-recovered';

type SessionState = { status: 'loading' } | { status: 'signedOut'; reason?: SignOutReason } | { status: 'signedIn'; user: CrmUser };

interface SessionContextValue {
  state: SessionState;
  user: CrmUser | null;
  completeSignIn(tokens: Tokens, outcome: SignInOutcome): Promise<'signedIn' | 'reauthRequired'>;
  replaceTokens(tokens: Tokens): void;
  signOut(reason?: SignOutReason): Promise<void>;
  setUser(user: CrmUser): void;
  markCredentialTransition(email: string): void;
}

const SessionContext = createContext<SessionContextValue | null>(null);

function readTokens(): Tokens | null {
  try {
    const raw = sessionStorage.getItem(TOKEN_KEY);
    return raw ? (JSON.parse(raw) as Tokens) : null;
  } catch {
    return null;
  }
}

export function SessionProvider({ children }: { children: ReactNode }) {
  const queryClient = useQueryClient();
  const [state, setState] = useState<SessionState>({ status: 'loading' });
  const tokensRef = useRef<Tokens | null>(null);
  // Mirrors tokensRef so every token change reschedules the refresh timer.
  const [tokenExpiresAt, setTokenExpiresAt] = useState<number | null>(null);

  const storeTokens = useCallback((tokens: Tokens | null) => {
    tokensRef.current = tokens;
    setTokenExpiresAt(tokens?.expiresAt ?? null);
    setAccessToken(tokens?.accessToken ?? null);
    if (tokens) sessionStorage.setItem(TOKEN_KEY, JSON.stringify(tokens));
    else sessionStorage.removeItem(TOKEN_KEY);
  }, []);

  const clearLocal = useCallback(
    (reason?: SignOutReason) => {
      storeTokens(null);
      queryClient.clear();
      setState({ status: 'signedOut', reason });
    },
    [queryClient, storeTokens],
  );

  useEffect(() => {
    const stored = readTokens();
    const canRefresh = API_MODE !== 'mock' && !!stored?.refreshToken;
    if (!stored || (stored.expiresAt < Date.now() && !canRefresh)) {
      storeTokens(null);
      setState({ status: 'signedOut' });
      return;
    }
    const restored = stored.expiresAt < Date.now() ? identityProvider.refresh(stored) : Promise.resolve(stored);
    restored
      .then((tokens) => {
        storeTokens(tokens);
        return userManagement.me();
      })
      .then((user) => setState({ status: 'signedIn', user }))
      .catch(() => clearLocal('expired'));
  }, [clearLocal, storeTokens]);

  useEffect(() => onSessionInvalid(() => clearLocal('expired')), [clearLocal]);

  useEffect(() => {
    if (state.status !== 'signedIn' || API_MODE === 'mock' || typeof window === 'undefined') return;
    return watchPageHide(window, () => tokensRef.current?.accessToken ?? null, joinUrl(getRuntimeConfig().apiBaseUrl, PAGE_HIDDEN_PATH));
  }, [state.status]);

  // Token refresh keeps the access token valid but never counts as user activity;
  // the server alone decides when the CRM session ends.
  useEffect(() => {
    if (state.status !== 'signedIn' || API_MODE === 'mock' || tokenExpiresAt === null) return;
    const tokens = tokensRef.current;
    if (!tokens?.refreshToken) return;
    const delay = Math.max(5_000, tokenExpiresAt - Date.now() - 60_000);
    const timer = setTimeout(() => {
      identityProvider
        .refresh(tokens)
        .then(storeTokens)
        .catch(() => clearLocal('expired'));
    }, delay);
    return () => clearTimeout(timer);
  }, [state.status, tokenExpiresAt, storeTokens, clearLocal]);

  const completeSignIn = useCallback<SessionContextValue['completeSignIn']>(
    async (tokens, outcome) => {
      storeTokens(tokens);
      const onboard = async () => {
        const user = await userManagement.completeOnboarding({ idempotencyKey: newId() });
        setState({ status: 'signedIn', user });
        return 'signedIn' as const;
      };
      if (outcome === 'onboarding') return onboard();
      if (outcome === 'mfaRecovery') {
        try {
          await userManagement.completeMfaRecovery();
        } catch (e) {
          // A pending user whose onboarding was interrupted after the password step also
          // lands here: Cognito asks for TOTP setup again without a new-password challenge.
          if (e instanceof ApiError && e.status === 409) return onboard();
          throw e;
        }
        clearLocal('mfa-recovered');
        return 'reauthRequired';
      }
      let user: CrmUser;
      try {
        user = await userManagement.me(true);
      } catch (e) {
        // A pending user who enrolled TOTP but never reached onboarding completion.
        if (e instanceof ApiError && e.status === 403) {
          // Setup that is not finished (no authenticator yet) is reported as such, so the page can
          // offer to register one; any other refusal keeps the original answer.
          return onboard().catch((onboardError: unknown) =>
            Promise.reject(
              onboardError instanceof ApiError && onboardError.status === 409 && onboardError.code === 'ONBOARDING_INCOMPLETE'
                ? onboardError
                : e,
            ),
          );
        }
        throw e;
      }
      if (localStorage.getItem(CREDENTIAL_TRANSITION_KEY) === user.email) {
        await userManagement.completeCredentialTransition().catch(() => undefined);
        localStorage.removeItem(CREDENTIAL_TRANSITION_KEY);
      }
      setState({ status: 'signedIn', user });
      return 'signedIn';
    },
    [clearLocal, storeTokens],
  );

  const signOut = useCallback<SessionContextValue['signOut']>(
    async (reason = 'logout') => {
      if (reason === 'logout') {
        await userManagement.logout({ idempotencyKey: newId() }).catch(() => undefined);
      }
      clearLocal(reason);
    },
    [clearLocal],
  );

  const value = useMemo<SessionContextValue>(
    () => ({
      state,
      user: state.status === 'signedIn' ? state.user : null,
      completeSignIn,
      replaceTokens: storeTokens,
      signOut,
      setUser: (user) => setState({ status: 'signedIn', user }),
      markCredentialTransition: (email) => localStorage.setItem(CREDENTIAL_TRANSITION_KEY, email),
    }),
    [state, completeSignIn, storeTokens, signOut],
  );

  return <SessionContext.Provider value={value}>{children}</SessionContext.Provider>;
}

export function useSession() {
  const ctx = useContext(SessionContext);
  if (!ctx) throw new Error('useSession must be used inside SessionProvider');
  return ctx;
}

export function useCurrentUser(): CrmUser {
  const { user } = useSession();
  if (!user) throw new Error('useCurrentUser requires a signed-in user');
  return user;
}
