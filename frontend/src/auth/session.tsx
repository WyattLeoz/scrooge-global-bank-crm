import { createContext, useContext, useMemo, type ReactNode } from 'react';
import { API_MODE, newId } from '@/api/http';
import type { CrmUser } from '@/api/types';
import { userManagement } from '@/api/userManagement';
import { getRuntimeConfig, type RuntimeConfig } from '@/runtime-config';
import type { SignInOutcome, Tokens } from './provider';
import { SessionProvider as PasswordSessionProvider, useSession as usePasswordSession, type SignOutReason } from './passwordSession';
import {
  SessionProvider as HostedSessionProvider,
  useSession as useHostedSession,
  type SessionContextValue as HostedSession,
  type SessionStatus,
} from './hostedSession';

export type { SignOutReason } from './passwordSession';
export type { SessionStatus } from './hostedSession';

type PasswordSession = ReturnType<typeof usePasswordSession>;

export interface SessionContextValue extends Omit<HostedSession, 'completeSignIn' | 'signOut' | 'acceptProfile'> {
  authFlow: 'password' | 'hosted';
  state: PasswordSession['state'];
  user: CrmUser | null;
  completeSignIn(callbackUrl: string): Promise<{ returnTo: string }>;
  completeSignIn(tokens: Tokens, outcome: SignInOutcome): Promise<'signedIn' | 'reauthRequired'>;
  signOut(reason?: SignOutReason): Promise<void>;
  replaceTokens: PasswordSession['replaceTokens'];
  setUser: PasswordSession['setUser'];
  markCredentialTransition: PasswordSession['markCredentialTransition'];
}

const SessionContext = createContext<SessionContextValue | null>(null);

function unsupportedFlow(): never {
  throw new Error('This operation belongs to the other sign-in flow. Return to the configured sign-in page.');
}

function PasswordSessionBridge({ children }: { children: ReactNode }) {
  const session = usePasswordSession();
  const value = useMemo<SessionContextValue>(() => {
    function completeSignIn(callbackUrl: string): Promise<{ returnTo: string }>;
    function completeSignIn(tokens: Tokens, outcome: SignInOutcome): Promise<'signedIn' | 'reauthRequired'>;
    async function completeSignIn(
      input: string | Tokens,
      outcome?: SignInOutcome,
    ): Promise<{ returnTo: string } | 'signedIn' | 'reauthRequired'> {
      if (typeof input === 'string' || outcome === undefined) return unsupportedFlow();
      return session.completeSignIn(input, outcome);
    }
    const status: SessionStatus =
      session.state.status === 'signedIn' ? 'authenticated' : session.state.status === 'loading' ? 'loading' : 'anonymous';
    const reloadProfile = async () => session.setUser(await userManagement.me(false));
    return {
      ...session,
      authFlow: 'password',
      status,
      currentUser: session.user,
      error: null,
      signInAvailable: false,
      signOutUnconfirmed: false,
      signedOut: session.state.status === 'signedOut' && session.state.reason === 'logout',
      beginSignIn: async () => unsupportedFlow(),
      completeSignIn,
      completeOnboarding: async () => {
        session.setUser(await userManagement.completeOnboarding({ idempotencyKey: newId() }));
      },
      reloadProfile,
      clearSession: () => session.signOut('expired'),
      retrySession: () => {
        void reloadProfile().catch(() => session.signOut('expired'));
      },
    };
  }, [session]);
  return <SessionContext.Provider value={value}>{children}</SessionContext.Provider>;
}

function HostedSessionBridge({ children }: { children: ReactNode }) {
  const session = useHostedSession();
  const value = useMemo<SessionContextValue>(() => {
    function completeSignIn(callbackUrl: string): Promise<{ returnTo: string }>;
    function completeSignIn(tokens: Tokens, outcome: SignInOutcome): Promise<'signedIn' | 'reauthRequired'>;
    async function completeSignIn(input: string | Tokens): Promise<{ returnTo: string } | 'signedIn' | 'reauthRequired'> {
      if (typeof input !== 'string') return unsupportedFlow();
      return session.completeSignIn(input);
    }
    const user: CrmUser | null =
      session.status === 'authenticated' && session.currentUser
        ? { ...session.currentUser, onboardingCompletedAt: session.currentUser.onboardingCompletedAt ?? null }
        : null;
    const state: PasswordSession['state'] =
      session.status === 'loading' || session.status === 'authenticating'
        ? { status: 'loading' }
        : user
          ? { status: 'signedIn', user }
          : { status: 'signedOut', reason: session.status === 'expired' ? 'expired' : undefined };
    return {
      ...session,
      authFlow: 'hosted',
      state,
      user,
      completeSignIn,
      // Password-login widgets must not inject tokens into the hosted provider.
      replaceTokens: unsupportedFlow,
      setUser: session.acceptProfile,
      markCredentialTransition: unsupportedFlow,
    };
  }, [session]);
  return <SessionContext.Provider value={value}>{children}</SessionContext.Provider>;
}

/** Keep main's session unless gateway configuration explicitly supplies a hosted-login domain. */
export function SessionProvider({ config, children }: { config?: RuntimeConfig; children: ReactNode }) {
  const resolvedConfig = config ?? getRuntimeConfig();
  if (API_MODE === 'gateway' && resolvedConfig.cognitoDomain) {
    return (
      <HostedSessionProvider config={resolvedConfig}>
        <HostedSessionBridge>{children}</HostedSessionBridge>
      </HostedSessionProvider>
    );
  }
  return (
    <PasswordSessionProvider>
      <PasswordSessionBridge>{children}</PasswordSessionBridge>
    </PasswordSessionProvider>
  );
}

export function useSession(): SessionContextValue {
  const session = useContext(SessionContext);
  if (!session) throw new Error('useSession must be used inside SessionProvider');
  return session;
}

export function useCurrentUser(): CrmUser {
  const { user } = useSession();
  if (!user) throw new Error('useCurrentUser requires a signed-in user');
  return user;
}
