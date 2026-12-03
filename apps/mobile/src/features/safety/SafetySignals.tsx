import { requireOptionalNativeModule } from 'expo-modules-core';
import { useFocusEffect } from 'expo-router';
import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { AppState, Platform } from 'react-native';
import { callObserver, type CallState } from '@/features/behaviour/useCallObservation';
import { useFeatures } from '@/features/flags/useFeatures';
import { currentFlow } from '@/features/transfer/flow';
import { useSession } from '@/session/store';

/** P28a: whether the screen is shared, recorded or mirrored. "unknown": cannot tell (old Android, Expo Go). */
export type CaptureState = 'on' | 'off' | 'unknown';

interface CaptureBridge {
  start(): Promise<{ state: CaptureState; source: string }>;
  stop(): Promise<void>;
  setSecure(on: boolean): Promise<boolean>;
  addListener(event: 'onChange', listener: (event: { state: CaptureState }) => void): { remove(): void };
}

const captureNative = requireOptionalNativeModule<CaptureBridge>('SecureSharkScreenCapture');

export interface SafetySignals {
  /** Call state for the whole app session; "unknown" when refused, unsupported or switched off. */
  call: CallState;
  capture: CaptureState;
  /** The screen is shared right now: mask sensitive data, lock confirmation (docs/spec.md rule 68). */
  sharing: boolean;
  /** The in-call hint on the amount screen was already shown in this app session (rule 69). */
  callHintShown: boolean;
  markCallHint: () => void;
  /** P29: the screen was shared at some point in this app session (it may have stopped since). */
  sharedEarlier?: boolean;
  /** P29: the balance, the receive QR or the account number was opened during a call in this app session. */
  sensitiveInCall?: boolean;
  /** P29: call when a sensitive screen opens; it only counts while a call is active. */
  markSensitive?: () => void;
}

const idle: SafetySignals = { call: 'unknown', capture: 'unknown', sharing: false, callHintShown: false, markCallHint: () => undefined };

/** Exported so tests and previews can set a state without native modules. */
export const SafetySignalsContext = createContext<SafetySignals>(idle);

export const useSafetySignals = () => useContext(SafetySignalsContext);

/** What the confirm request carries: null when unknown, which never counts as a risk (rule 61). */
export function signalValues(state: Pick<SafetySignals, 'call' | 'capture' | 'sharedEarlier' | 'sensitiveInCall'>) {
  return {
    callActive: state.call === 'unknown' ? null : state.call === 'active',
    screenCaptured: state.capture === 'unknown' ? null : state.capture === 'on',
    // P29 (rule 72): unknown stays null unless the event was actually seen.
    screenSharedEarlier: state.sharedEarlier ? true : state.capture === 'unknown' ? null : false,
    sensitiveInCall: state.sensitiveInCall ? true : state.call === 'unknown' ? null : false,
  };
}

/**
 * Collects the strong signals for the whole session, not per screen (P28a): the call state (polled
 * every 2 s while the app is active, like the per-screen observer did) and the screen capture state
 * (native events, re-read on foreground). Changes are also queued into the transfer flow that is
 * open, so ScoreSession sees them. Metadata only: no number, no capture content, no app list.
 */
export function SafetySignalsProvider({ children }: { children: ReactNode }) {
  const { isOn } = useFeatures();
  const callOn = isOn('SIGNAL_CALL');
  const captureOn = isOn('SIGNAL_SCREEN_CAPTURE');
  const owner = useSession((s) => s.me?.id);
  const [call, setCall] = useState<CallState>('unknown');
  const [capture, setCapture] = useState<CaptureState>('unknown');
  const [callHintShown, setCallHintShown] = useState(false);
  const [sharedEarlier, setSharedEarlier] = useState(false);
  const [sensitiveInCall, setSensitiveInCall] = useState(false);
  const callNow = useRef<CallState>('unknown');
  callNow.current = call;

  useEffect(() => {
    const native = callObserver();
    if (!callOn || !native) {
      setCall('unknown');
      return;
    }
    let alive = true;
    const read = async (start = false) => {
      try {
        const result = await (start ? native.start() : native.snapshot());
        if (alive) setCall(result?.state ?? 'unknown');
      } catch {
        if (alive) setCall('unknown');
      }
    };
    void read(true);
    const timer = setInterval(() => {
      if (AppState.currentState === 'active') void read();
    }, 2000);
    const sub = AppState.addEventListener('change', (state) => {
      if (state === 'active') void read(true);
    });
    return () => {
      alive = false;
      clearInterval(timer);
      sub.remove();
      void native.stop().catch(() => undefined);
    };
  }, [callOn]);

  useEffect(() => {
    if (!captureOn || !captureNative) {
      setCapture('unknown');
      return;
    }
    let alive = true;
    const listener = captureNative.addListener('onChange', (event) => {
      if (alive) setCapture(event?.state ?? 'unknown');
    });
    const read = async () => {
      try {
        const result = await captureNative.start();
        if (alive) setCapture(result?.state ?? 'unknown');
      } catch {
        if (alive) setCapture('unknown');
      }
    };
    void read();
    const sub = AppState.addEventListener('change', (state) => {
      if (state === 'active') void read();
    });
    return () => {
      alive = false;
      listener.remove();
      sub.remove();
      void captureNative.stop().catch(() => undefined);
    };
  }, [captureOn]);

  // Queue transitions into the open transfer flow (P28a, docs/spec.md rule 70).
  const lastCall = useRef<CallState>('unknown');
  useEffect(() => {
    const previous = lastCall.current;
    lastCall.current = call;
    if (owner && call === 'active' && previous !== 'active') currentFlow(owner)?.add('call_active', { active: 1 });
  }, [call, owner]);
  const lastCapture = useRef<CaptureState>('unknown');
  useEffect(() => {
    const previous = lastCapture.current;
    lastCapture.current = capture;
    if (!owner) return;
    if (capture === 'on') setSharedEarlier(true);
    if (capture === 'on' && previous !== 'on') currentFlow(owner)?.add('screen_captured_on');
    if (capture === 'off' && previous === 'on') currentFlow(owner)?.add('screen_captured_off');
  }, [capture, owner]);

  const markCallHint = useCallback(() => setCallHintShown(true), []);
  const markSensitive = useCallback(() => {
    if (callNow.current === 'active') setSensitiveInCall(true);
  }, []);
  // A new account starts clean.
  useEffect(() => {
    setSharedEarlier(false);
    setSensitiveInCall(false);
  }, [owner]);
  const value = useMemo<SafetySignals>(
    () => ({ call, capture, sharing: capture === 'on', callHintShown, markCallHint, sharedEarlier, sensitiveInCall, markSensitive }),
    [call, capture, callHintShown, markCallHint, sharedEarlier, sensitiveInCall, markSensitive],
  );
  return <SafetySignalsContext.Provider value={value}>{children}</SafetySignalsContext.Provider>;
}

/** Android 15 (API 35) and newer report sharing; older versions only get FLAG_SECURE. */
const CAN_DETECT_ON_ANDROID = 35;

/**
 * Keeps a focused sensitive screen out of screenshots and shares where sharing cannot be detected
 * (Android 14 or lower): FLAG_SECURE while focused (docs/spec.md rule 68). No-op elsewhere.
 */
export function useSecureWindow() {
  const { isOn } = useFeatures();
  const needed =
    Platform.OS === 'android' && !!captureNative && Number(Platform.Version) < CAN_DETECT_ON_ANDROID && isOn('SIGNAL_SCREEN_CAPTURE');
  useFocusEffect(
    useCallback(() => {
      if (!needed) return undefined;
      void captureNative?.setSecure(true).catch(() => undefined);
      return () => {
        void captureNative?.setSecure(false).catch(() => undefined);
      };
    }, [needed]),
  );
}
