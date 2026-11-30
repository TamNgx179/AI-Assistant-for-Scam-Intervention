import { create } from 'zustand';

import type { Me } from '@/api/types';

/**
 * booting: restoring the session at start. signedOut: show auth. needsUsername: Google account
 * without a username. signedIn: the app. offline: a session exists but the server was unreachable.
 */
export type SessionStatus = 'booting' | 'signedOut' | 'needsUsername' | 'needsPin' | 'signedIn' | 'offline';

interface SessionState {
  status: SessionStatus;
  /** Kept in memory only; the refresh token lives in SecureStore. */
  accessToken: string | null;
  me: Me | null;
  /** One-shot message for the login screen (e.g. "password changed", "session expired"). */
  notice: string | null;
  set: (patch: Partial<Omit<SessionState, 'set'>>) => void;
}

export const useSession = create<SessionState>((set) => ({
  status: 'booting',
  accessToken: null,
  me: null,
  notice: null,
  set: (patch) => set(patch),
}));
