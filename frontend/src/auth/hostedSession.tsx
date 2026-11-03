import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { ApiError, configureTransport, newId, onSessionInvalid, setAccessToken } from '@/api/http';
import { userManagement, type UserResponse, type UserRole } from '@/api/user-management';
import { createCognitoProvider, cognitoProviderConfig, ProviderError, type AuthProvider } from '@/auth/hostedProvider';
import { describeError } from '@/lib/errors';
import { returnPathFor } from '@/lib/routeAccess';
import type { RuntimeConfig } from '@/runtime-config';

// The hosted-login session boundary. It is driven by the real provider adapter and the
// authoritative `GET /api/v1/me` profile: role, account status and session validity are always read
// from that profile and the live backend decision, never from storage, token claims or a preset.

export type SessionStatus =
  | 'loading'
  | 'authenticating'
  | 'onboarding'
  | 'setup-check'
  | 'mfa-recovery'
  | 'credential-transition'
  | 'authenticated'
  | 'anonymous'
  | 'expired'
  | 'disabled'
  | 'dependency-error'
  | 'error';

const KNOWN_ROLES = new Set<UserRole>(['AGENT', 'ADMIN', 'ROOT_ADMIN']);

/**
 * The one account refusal the caller can settle themselves, and the only one the service names.
 * Without it a blocked sign-in is indistinguishable from a pending account, and the only route
 * that could settle the marker (the completion endpoint) is never offered.
 */
function isCredentialTransition(error: unknown): boolean {
  return error instanceof ApiError && error.status === 403 && error.code === 'credential-transition-active';
}

// A same-tab navigation hint, never proof of identity. Tokens and roles remain memory-only;
// resuming always requires a new provider exchange and the authoritative backend profile.
const RESUME_HINT = 'crm.resume-session';

function rememberSession(present: boolean) {
  try {
    if (present) globalThis.sessionStorage?.setItem(RESUME_HINT, '1');
    else globalThis.sessionStorage?.removeItem(RESUME_HINT);
  } catch {
    // Storage may be unavailable. Manual sign-in remains available in that case.
  }
}

function canResumeSession(): boolean {
  try {
    return globalThis.sessionStorage?.getItem(RESUME_HINT) === '1';
  } catch {
    return false;
  }
}

export interface SessionContextValue {
  status: SessionStatus;
  error: string | null;
  /** The signed-in CRM user, from the authoritative profile. Null until authenticated. */
  currentUser: UserResponse | null;
  /** True when sign-in can be started (the provider is configured for this environment). */
  signInAvailable: boolean;
  /** True when the last sign-out could not be confirmed with the server (local access was still cleared). */
  signOutUnconfirmed: boolean;
  /** True after this tab signed out, until the next sign-in. The next person keeps no return path. */
  signedOut: boolean;
  /** Starts provider sign-in and navigates the browser to the provider. */
  beginSignIn: (returnTo: string, options?: { reauthenticate?: boolean }) => Promise<void>;
  /** Completes a provider callback and loads the authoritative profile. Returns the saved return path. */
  completeSignIn: (callbackUrl: string) => Promise<{ returnTo: string }>;
  /** Completes CRM onboarding for a pending user after provider password/TOTP setup. */
  completeOnboarding: () => Promise<void>;
  /** Re-reads the authoritative current-user profile (after a self-service name change). */
  reloadProfile: () => Promise<void>;
  /** Accept an updated server profile for the currently authenticated subject only. */
  acceptProfile: (profile: UserResponse) => void;
  /** Ends the CRM session family and the provider session, then clears local state. */
  signOut: () => Promise<void>;
  /** Clears local credentials after a completed public reset, without making another provider request. */
  clearSession: () => Promise<void>;
  /** Re-checks the session after a dependency outage. */
  retrySession: () => void;
}

const SessionContext = createContext<SessionContextValue | null>(null);

export function SessionProvider({ config, children }: { config: RuntimeConfig; children: ReactNode }) {
  const queryClient = useQueryClient();

  const provider = useMemo<AuthProvider | null>(() => {
    if (!config.cognitoClientId || !config.cognitoDomain) return null;
    return createCognitoProvider({ config: cognitoProviderConfig(config, globalThis.location?.origin ?? '') });
  }, [config]);

  // Cross-tab session coordination. The message carries no data (tokens are memory-only); it only
  // tells other tabs to re-check so a signed-out tab cannot keep the previous user's protected data.
  const channel = useMemo<BroadcastChannel | null>(
    () => (typeof BroadcastChannel === 'undefined' ? null : new BroadcastChannel('crm-session')),
    [],
  );

  const [status, setStatus] = useState<SessionStatus>('loading');
  const [error, setError] = useState<string | null>(null);
  const [currentUser, setCurrentUser] = useState<UserResponse | null>(null);
  const [signOutUnconfirmed, setSignOutUnconfirmed] = useState(false);
  const [signedOut, setSignedOut] = useState(false);
  const restoring = useRef(false);

  configureTransport(config);

  // Cancels in-flight work and drops every user-scoped artifact so a late response cannot repopulate
  // the previous user's data.
  const clearUserState = useCallback(async () => {
    rememberSession(false);
    await queryClient.cancelQueries();
    queryClient.clear();
    setAccessToken(null);
    setCurrentUser(null);
    provider?.clear();
  }, [queryClient, provider]);

  // A denied session may be recovering rather than disabled. This endpoint reveals only the
  // validated token subject's recovery requirement and never grants a profile or business access.
  const checkMfaRecovery = useCallback(async (): Promise<'none' | 'mfa-recovery' | 'dependency-error'> => {
    try {
      const recovery = await userManagement.me.mfaRecoveryStatus();
      if (!recovery.required) return 'none';
      rememberSession(false);
      await queryClient.cancelQueries();
      queryClient.clear();
      setCurrentUser(null);
      setStatus('mfa-recovery');
      return 'mfa-recovery';
    } catch (err) {
      if (err instanceof ApiError && (err.status === 401 || err.status === 403)) return 'none';
      setError(describeError(err).message);
      setStatus('dependency-error');
      return 'dependency-error';
    }
  }, [queryClient]);

  // A blocked transition keeps its token: this caller is the only one allowed to settle the
  // marker, and only protected data is dropped.
  const enterCredentialTransition = useCallback(async () => {
    rememberSession(false);
    await queryClient.cancelQueries();
    queryClient.clear();
    setCurrentUser(null);
    setStatus('credential-transition');
  }, [queryClient]);

  const applyProfile = useCallback((me: UserResponse) => {
    setCurrentUser(me);
    if (!KNOWN_ROLES.has(me.role)) {
      rememberSession(false);
      setStatus('disabled'); // An unknown role never falls back to Agent access.
      return me;
    }
    rememberSession(me.status === 'ACTIVE');
    if (me.status === 'PENDING') setStatus('onboarding');
    else if (me.status === 'ACTIVE') setStatus('authenticated');
    else setStatus('disabled');
    return me;
  }, []);

  const loadCurrentUser = useCallback(async () => {
    return applyProfile(await userManagement.me.profile());
  }, [applyProfile]);

  const acceptProfile = useCallback(
    (me: UserResponse) => {
      if (!currentUser || currentUser.id !== me.id || status !== 'authenticated') {
        throw new Error('An updated profile must belong to the current authenticated account.');
      }
      applyProfile(me);
    },
    [currentUser, status, applyProfile],
  );

  const loadSession = useCallback(async () => {
    if (!provider) {
      // No provider is configured for this environment. Send the visitor to the sign-in screen, which
      // explains that sign-in is unavailable, rather than showing a protected-content error state.
      setStatus('anonymous');
      return;
    }
    setStatus('loading');
    setError(null);
    // Recover tokens from memory first. A full document navigation needs a new provider exchange.
    const recovered = await provider.recover();
    if (!recovered) {
      if (restoring.current) return;
      const path = globalThis.location?.pathname ?? '';
      if (canResumeSession() && (path === '/app' || path.startsWith('/app/'))) {
        restoring.current = true;
        rememberSession(false); // One attempt only; a failed callback cannot create a redirect loop.
        setStatus('authenticating');
        try {
          const { authorizeUrl } = await provider.beginSignIn(`${path}${globalThis.location?.search ?? ''}`, { silent: true });
          globalThis.location.assign(authorizeUrl);
        } catch (err) {
          restoring.current = false;
          setStatus('error');
          setError(describeError(err).message);
        }
        return;
      }
      setStatus('anonymous');
      return;
    }
    setAccessToken(provider.accessToken());
    try {
      await loadCurrentUser();
    } catch (err) {
      if (err instanceof ApiError && (err.status === 401 || err.status === 403)) {
        if ((await checkMfaRecovery()) !== 'none') return;
      }
      if (isCredentialTransition(err)) {
        await enterCredentialTransition();
        return;
      }
      if (err instanceof ApiError && err.status === 401) {
        await clearUserState();
        setStatus('expired');
        return;
      }
      if (err instanceof ApiError && err.status === 403) {
        await clearUserState();
        setStatus('disabled');
        return;
      }
      if (err instanceof ApiError && (err.status === 0 || err.status >= 500)) {
        // A dependency outage must not masquerade as authentication success or a signed-out user.
        setStatus('dependency-error');
        setError(describeError(err).message);
        return;
      }
      setStatus('error');
      setError(describeError(err).message);
    }
  }, [provider, loadCurrentUser, clearUserState, checkMfaRecovery, enterCredentialTransition]);

  // biome-ignore lint/correctness/useExhaustiveDependencies: reload only when the resolved configuration changes
  useEffect(() => {
    void loadSession();
  }, [config]);

  useEffect(
    () =>
      onSessionInvalid(() => {
        void (async () => {
          if ((await checkMfaRecovery()) !== 'none') return;
          await clearUserState();
          setStatus('expired');
        })();
      }),
    [clearUserState, checkMfaRecovery],
  );

  // Observe server-side revocation even when the user leaves the app idle. Background checks
  // deliberately omit userInitiated so they never extend the session's inactivity deadline.
  useEffect(() => {
    if (status !== 'authenticated') return;
    let stopped = false;
    let pending: AbortController | null = null;
    const check = async () => {
      if (document.visibilityState === 'hidden' || pending) return;
      const controller = new AbortController();
      pending = controller;
      try {
        const me = await userManagement.me.profile(controller.signal);
        if (stopped) return;
        if (!KNOWN_ROLES.has(me.role) || me.status !== 'ACTIVE') {
          await clearUserState();
          if (!stopped) setStatus('disabled');
        } else {
          setCurrentUser(me);
        }
      } catch (err) {
        if (stopped) return;
        if (isCredentialTransition(err)) {
          await enterCredentialTransition();
          return;
        }
        if (err instanceof ApiError && (err.status === 401 || err.status === 403)) {
          if ((await checkMfaRecovery()) !== 'none' || stopped) return;
          await clearUserState();
          if (!stopped) setStatus(err.status === 401 ? 'expired' : 'disabled');
        } else {
          setError(describeError(err).message);
          setStatus('dependency-error');
        }
      } finally {
        pending = null;
      }
    };
    const onVisible = () => void check();
    const timer = window.setInterval(onVisible, 5_000);
    window.addEventListener('focus', onVisible);
    document.addEventListener('visibilitychange', onVisible);
    return () => {
      stopped = true;
      window.clearInterval(timer);
      window.removeEventListener('focus', onVisible);
      document.removeEventListener('visibilitychange', onVisible);
      pending?.abort();
    };
  }, [status, clearUserState, checkMfaRecovery, enterCredentialTransition]);

  useEffect(() => {
    if (!channel) return;
    const onMessage = () => {
      void (async () => {
        await clearUserState();
        setStatus('anonymous');
      })();
    };
    channel.addEventListener('message', onMessage);
    return () => channel.removeEventListener('message', onMessage);
  }, [channel, clearUserState]);

  const beginSignIn = useCallback(
    async (returnTo: string, options?: { reauthenticate?: boolean }) => {
      if (!provider) throw new Error('Sign-in is not configured for this environment.');
      const { authorizeUrl } = await provider.beginSignIn(returnTo, options);
      globalThis.location?.assign(authorizeUrl);
    },
    [provider],
  );

  const completeSignIn = useCallback(
    async (callbackUrl: string) => {
      if (!provider) throw new Error('Sign-in is not configured for this environment.');
      rememberSession(false);
      setSignedOut(false);
      setStatus('authenticating');
      setError(null);
      let returnTo: string;
      let silent: boolean;
      try {
        ({ returnTo, silent } = await provider.completeSignIn(callbackUrl));
      } catch (err) {
        if (err instanceof ProviderError && err.code === 'login-required') {
          await clearUserState();
          setStatus('anonymous');
        }
        throw err;
      }
      setAccessToken(provider.accessToken());
      setSignOutUnconfirmed(false);
      let me: UserResponse;
      try {
        me = await loadCurrentUser();
      } catch (err) {
        if (!(err instanceof ApiError) || (err.status !== 403 && err.status !== 401)) throw err;
        const recovery = await checkMfaRecovery();
        if (recovery !== 'none') return { returnTo: recovery === 'mfa-recovery' ? '/mfa-recovery' : '/app' };
        if (isCredentialTransition(err)) {
          await enterCredentialTransition();
          return { returnTo: '/credential-transition' };
        }
        if (err.status === 401) {
          await clearUserState();
          setStatus('expired');
          throw err;
        }
        // Pending accounts cannot read /me. A 403 alone does not prove pending status:
        // offer only the backend's setup check, without granting a role or app access.
        await queryClient.cancelQueries();
        queryClient.clear();
        setCurrentUser(null);
        setStatus('setup-check');
        return { returnTo: '/onboarding' };
      }
      channel?.postMessage({ type: 'session-changed' });
      // A silent resume reopens the page this user just loaded, where a role refusal explains itself. An
      // interactive sign-in's saved path may be a page of whoever signed out last in this browser.
      return { returnTo: silent ? returnTo : returnPathFor(me.role, returnTo) };
    },
    [provider, loadCurrentUser, channel, queryClient, clearUserState, checkMfaRecovery, enterCredentialTransition],
  );

  const completeOnboarding = useCallback(async () => {
    await userManagement.me.completeOnboarding(newId());
    const me = await loadCurrentUser();
    if (me.status !== 'ACTIVE' || !KNOWN_ROLES.has(me.role)) {
      throw new ApiError({ status: 403, title: 'Your account cannot be activated.' });
    }
  }, [loadCurrentUser]);

  const reloadProfile = useCallback(async () => {
    await loadCurrentUser();
  }, [loadCurrentUser]);

  const clearSession = useCallback(async () => {
    await clearUserState();
    setStatus('anonymous');
    channel?.postMessage({ type: 'signed-out' });
  }, [clearUserState, channel]);

  const signOut = useCallback(async () => {
    let unconfirmed = false;
    try {
      if (provider?.isAuthenticated()) {
        await userManagement.me.logout(newId());
      }
    } catch {
      // Local access is cleared regardless; the user is told the server logout was not confirmed.
      unconfirmed = true;
    }
    const logoutUrl = provider?.providerLogoutUrl();
    await clearUserState();
    setSignOutUnconfirmed(unconfirmed);
    setSignedOut(true);
    setStatus('anonymous');
    channel?.postMessage({ type: 'signed-out' });
    if (logoutUrl) globalThis.location?.assign(logoutUrl);
  }, [provider, clearUserState, channel]);

  const value = useMemo<SessionContextValue>(
    () => ({
      status,
      error,
      currentUser,
      signInAvailable: provider !== null,
      signOutUnconfirmed,
      signedOut,
      beginSignIn,
      completeSignIn,
      completeOnboarding,
      reloadProfile,
      acceptProfile,
      signOut,
      clearSession,
      retrySession: () => void loadSession(),
    }),
    [
      status,
      error,
      currentUser,
      provider,
      signOutUnconfirmed,
      signedOut,
      beginSignIn,
      completeSignIn,
      completeOnboarding,
      reloadProfile,
      acceptProfile,
      signOut,
      clearSession,
      loadSession,
    ],
  );

  return <SessionContext.Provider value={value}>{children}</SessionContext.Provider>;
}

export function useSession(): SessionContextValue {
  const ctx = useContext(SessionContext);
  if (!ctx) throw new Error('useSession must be used inside SessionProvider');
  return ctx;
}
