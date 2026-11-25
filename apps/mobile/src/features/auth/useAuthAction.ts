import { useRef, useState } from 'react';

import { ApiError } from '@/api/errors';
import { messageFor } from '@/api/messages';
import type { TokenResponse } from '@/api/types';
import { startSession } from '@/session/session';

import { GoogleCancelled, signInWithGoogle } from './google';

/** Busy flag + one-at-a-time guard for auth buttons, and the Google flow shared by login and register. */
export function useAuthAction() {
  const [busy, setBusy] = useState<'form' | 'google' | null>(null);
  const [error, setError] = useState<string | null>(null);
  const lock = useRef(false);

  async function run(kind: 'form' | 'google', action: () => Promise<void>) {
    if (lock.current) return;
    lock.current = true;
    setBusy(kind);
    setError(null);
    try {
      await action();
    } finally {
      lock.current = false;
      setBusy(null);
    }
  }

  const google = () =>
    run('google', async () => {
      try {
        const tokens: TokenResponse = await signInWithGoogle();
        await startSession(tokens);
      } catch (cause) {
        if (cause instanceof GoogleCancelled) return;
        setError(messageFor(cause instanceof ApiError ? cause : new ApiError(503, 'GOOGLE_UNAVAILABLE')));
      }
    });

  return { busy, error, setError, run, google };
}
