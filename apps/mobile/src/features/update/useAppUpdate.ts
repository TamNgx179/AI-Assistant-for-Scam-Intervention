import { useCallback, useEffect, useRef, useState } from 'react';
import { AppState } from 'react-native';

import { config } from '@/config';

import { decide, fetchLatest, NO_UPDATE, shouldCheck, type UpdateDecision } from './checkForUpdate';
import { installedVersionCode, updatesSupported } from './installedVersion';

// Process memory on purpose: "Để sau" lasts until the app is opened again, and the 6-hour limit
// restarts with the process (spec rule 7).
let lastCheckedAt: number | null = null;
let dismissedVersionCode: number | null = null;

/** Test hook: forget the last check and the dismissed version. */
export function resetUpdateState(): void {
  lastCheckedAt = null;
  dismissedVersionCode = null;
}

/**
 * Checks /app/latest.json when the app opens and whenever it returns to the foreground, at most
 * once every 6 hours (always while an update is required). A failed check changes nothing.
 */
export function useAppUpdate(): { decision: UpdateDecision; dismiss: () => void } {
  const [decision, setDecision] = useState<UpdateDecision>(NO_UPDATE);
  const current = useRef<UpdateDecision>(NO_UPDATE);

  const apply = useCallback((next: UpdateDecision) => {
    current.current = next;
    setDecision(next);
  }, []);

  const check = useCallback(async () => {
    if (!updatesSupported()) return;
    const installed = installedVersionCode();
    if (installed === null) return;
    const now = Date.now();
    if (!shouldCheck(now, lastCheckedAt, current.current.kind === 'required')) return;
    lastCheckedAt = now;
    const release = await fetchLatest(config.apiUrl);
    if (!release) return;
    const next = decide(installed, release);
    apply(next.kind === 'optional' && next.release.versionCode === dismissedVersionCode ? NO_UPDATE : next);
  }, [apply]);

  useEffect(() => {
    void check();
    const subscription = AppState.addEventListener('change', (state) => {
      if (state === 'active') void check();
    });
    // The jest-expo AppState mock returns no subscription.
    return () => subscription?.remove();
  }, [check]);

  const dismiss = useCallback(() => {
    if (current.current.kind !== 'optional') return;
    dismissedVersionCode = current.current.release.versionCode;
    apply(NO_UPDATE);
  }, [apply]);

  return { decision, dismiss };
}
