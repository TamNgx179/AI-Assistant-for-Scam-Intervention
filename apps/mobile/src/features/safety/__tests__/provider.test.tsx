import { act, screen, waitFor } from '@testing-library/react-native';
import { Platform, Text } from 'react-native';
import { fakeServer } from '@/test/fakeServer';
import { renderScreen } from '@/test/render';
import { SafetySignalsProvider, useSafetySignals, useSecureWindow } from '../SafetySignals';

/* P28a: the session-wide provider over mocked native modules (call observer and screen capture). */
jest.mock('expo-modules-core', () => {
  const listeners: ((event: { state: string }) => void)[] = [];
  const capture = {
    start: jest.fn(async () => ({ state: 'off', source: 'recording-callback' })),
    stop: jest.fn(async () => undefined),
    setSecure: jest.fn(async () => true),
    addListener: jest.fn((_name: string, listener: (event: { state: string }) => void) => {
      listeners.push(listener);
      return { remove: jest.fn() };
    }),
  };
  const call = {
    start: jest.fn(async () => ({ state: 'active', source: 'phone' })),
    snapshot: jest.fn(async () => ({ state: 'active', source: 'phone' })),
    stop: jest.fn(async () => undefined),
  };
  return {
    ...jest.requireActual('expo-modules-core'),
    requireOptionalNativeModule: (name: string) =>
      name === 'SecureSharkScreenCapture' ? capture : name === 'SecureSharkCallObserver' ? call : null,
    __capture: capture,
    __listeners: listeners,
  };
});
const mocked = require('expo-modules-core') as {
  __capture: Record<'start' | 'stop' | 'setSecure', jest.Mock>;
  __listeners: ((event: { state: string }) => void)[];
};

function Probe() {
  const s = useSafetySignals();
  return <Text>{`call:${s.call} capture:${s.capture} sharing:${s.sharing}`}</Text>;
}

beforeEach(() => {
  fakeServer().install().on('GET', '/v1/features', { status: 200, body: { features: {} } });
  mocked.__listeners.length = 0;
  mocked.__capture.start.mockClear();
  mocked.__capture.setSecure.mockClear();
});

describe('SafetySignalsProvider', () => {
  // AC-1 / AC-2: native change events drive "sharing" without remounting anything
  it('follows the call and the screen capture state for the whole session', async () => {
    await renderScreen(
      <SafetySignalsProvider>
        <Probe />
      </SafetySignalsProvider>,
    );
    expect(await screen.findByText('call:active capture:off sharing:false')).toBeTruthy();
    await act(async () => {mocked.__listeners.forEach((listener) => listener({ state: 'on' }));});
    expect(await screen.findByText('call:active capture:on sharing:true')).toBeTruthy();
    await act(async () => {mocked.__listeners.forEach((listener) => listener({ state: 'off' }));});
    expect(await screen.findByText('call:active capture:off sharing:false')).toBeTruthy();
  });

  // EC-7: a failing native call is unknown, never a crash and never a lock
  it('reports unknown when the native module fails', async () => {
    mocked.__capture.start.mockRejectedValueOnce(new Error('no window'));
    await renderScreen(
      <SafetySignalsProvider>
        <Probe />
      </SafetySignalsProvider>,
    );
    expect(await screen.findByText('call:active capture:unknown sharing:false')).toBeTruthy();
  });
});

describe('useSecureWindow', () => {
  function Sensitive() {
    useSecureWindow();
    return <Text>số dư</Text>;
  }
  const original = { os: Platform.OS, version: Platform.Version };
  afterEach(() => {
    Object.defineProperty(Platform, 'OS', { value: original.os, configurable: true });
    Object.defineProperty(Platform, 'Version', { value: original.version, configurable: true });
  });

  // AC-7: Android 14 cannot detect sharing, so the focused sensitive screen gets FLAG_SECURE
  it('sets FLAG_SECURE on Android 14 and clears it when the screen goes away', async () => {
    Object.defineProperty(Platform, 'OS', { value: 'android', configurable: true });
    Object.defineProperty(Platform, 'Version', { value: 34, configurable: true });
    const view = await renderScreen(<Sensitive />);
    await waitFor(() => expect(mocked.__capture.setSecure).toHaveBeenCalledWith(true));
    await view.unmount();
    expect(mocked.__capture.setSecure).toHaveBeenLastCalledWith(false);
  });

  it('leaves the window alone on Android 15, which detects sharing instead', async () => {
    Object.defineProperty(Platform, 'OS', { value: 'android', configurable: true });
    Object.defineProperty(Platform, 'Version', { value: 35, configurable: true });
    await renderScreen(<Sensitive />);
    expect(mocked.__capture.setSecure).not.toHaveBeenCalled();
  });
});
