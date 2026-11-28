import { useSyncExternalStore } from 'react';

import { refreshSession, setAccessToken, setSessionLostHandler, webLogin, webLogout, type UserSummary } from '../api/client';

export type SessionStatus = 'loading' | 'signedIn' | 'signedOut';

export interface SessionState {
  status: SessionStatus;
  user: UserSummary | null;
  /** Shown on the login page after the session ended (expired, signed out elsewhere). */
  notice: string | null;
}

let state: SessionState = { status: 'loading', user: null, notice: null };
const listeners = new Set<() => void>();

function set(next: Partial<SessionState>) {
  state = { ...state, ...next };
  listeners.forEach((listener) => listener());
}

/** Allows the query cache boundary to clear private data synchronously on a session change. */
export function subscribeSession(listener: () => void) {
  listeners.add(listener);
  return () => { listeners.delete(listener); };
}

export function getSession() {
  return state;
}

export function useSession() {
  return useSyncExternalStore(
    (listener) => {
      listeners.add(listener);
      return () => listeners.delete(listener);
    },
    () => state,
  );
}

setSessionLostHandler(() => set({ status: 'signedOut', user: null, notice: 'Phiên đã hết hạn. Hãy đăng nhập lại.' }));

/** On load: the HttpOnly cookie (if any) restores the session without showing the login page. */
export async function bootstrap() {
  try {
    const session = await refreshSession();
    set({ status: 'signedIn', user: session.user, notice: null });
  } catch {
    setAccessToken(null);
    set({ status: 'signedOut', user: null });
  }
}

export async function signIn(email: string, password: string) {
  const session = await webLogin(email, password);
  set({ status: 'signedIn', user: session.user, notice: null });
}

export async function signOut() {
  set({ status: 'signedOut', user: null, notice: 'Bạn đã đăng xuất.' });
  try {
    await webLogout();
  } catch {
    // Offline: the cookie stays until it expires, but this tab forgets the session either way.
  }
}

/** Test helper. */
export function resetSession(next: Partial<SessionState> = {}) {
  setAccessToken(null);
  state = { status: 'loading', user: null, notice: null, ...next };
  listeners.forEach((listener) => listener());
}
