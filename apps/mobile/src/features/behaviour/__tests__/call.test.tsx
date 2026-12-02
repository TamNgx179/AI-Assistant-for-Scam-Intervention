import { act, fireEvent, render, screen, waitFor } from '@testing-library/react-native';
import { Alert, AppState, type AlertButton, PermissionsAndroid, Platform, Pressable, Text } from 'react-native';

import { useCallObservation, type CallState } from '../useCallObservation';

jest.mock('expo-modules-core', () => {
  const bridge = {
    start: jest.fn(async () => ({ state: 'inactive', source: 'telephony' })),
    snapshot: jest.fn(async () => ({ state: 'inactive', source: 'telephony' })),
    stop: jest.fn(async () => undefined),
    addListener: jest.fn(() => ({ remove: jest.fn() })),
  };
  return {
    ...jest.requireActual('expo-modules-core'),
    requireOptionalNativeModule: (name: string) => (name === 'SecureSharkCallObserver' ? bridge : null),
    __bridge: bridge,
  };
});

const bridge = (require('expo-modules-core') as { __bridge: Record<'start' | 'snapshot' | 'stop' | 'addListener', jest.Mock> }).__bridge;

function Probe({ onState }: { onState: (state: CallState) => void }) {
  const call = useCallObservation(onState);
  return (
    <>
      <Text>{'state:' + call.state}</Text>
      <Text>{'available:' + call.available}</Text>
      <Pressable accessibilityRole="button" onPress={() => void call.request()}>
        <Text>Bật</Text>
      </Pressable>
    </>
  );
}

let appState: (state: string) => void = () => undefined;
const os = Platform.OS;
const initialAppState = AppState.currentState;

beforeEach(() => {
  jest.restoreAllMocks();
  Object.values(bridge).forEach((fn) => fn.mockClear());
  AppState.currentState = 'active';
  bridge.start.mockImplementation(async () => ({ state: 'inactive', source: 'telephony' }));
  bridge.snapshot.mockImplementation(async () => ({ state: 'inactive', source: 'telephony' }));
  bridge.addListener.mockImplementation(() => ({ remove: jest.fn() }));
  jest.spyOn(AppState, 'addEventListener').mockImplementation(((_type: string, listener: (state: string) => void) => {
    appState = listener;
    return { remove: jest.fn() };
  }) as never);
});
afterEach(() => {
  Platform.OS = os;
  AppState.currentState = initialAppState;
  jest.useRealTimers();
});

describe('call observation', () => {
  // AC-6
  it('reports an active call only when the native observer says so, once per change', async () => {
    bridge.start.mockResolvedValue({ state: 'active', source: 'telephony' });
    const onState = jest.fn();
    await render(<Probe onState={onState} />);

    expect(await screen.findByText('state:active')).toBeTruthy();
    expect(screen.getByText('available:true')).toBeTruthy();
    expect(onState.mock.calls).toEqual([['active']]);
  });

  // AC-6 / EC-4 lifecycle
  it('falls back to unknown and stops observing when the app leaves the foreground', async () => {
    bridge.start.mockResolvedValue({ state: 'active', source: 'telephony' });
    await render(<Probe onState={jest.fn()} />);
    await screen.findByText('state:active');

    await act(() => appState('background'));
    expect(screen.getByText('state:unknown')).toBeTruthy();
    expect(bridge.stop).toHaveBeenCalled();
  });

  // EC-4
  it('stays unknown when the observer fails', async () => {
    bridge.start.mockRejectedValue(new Error('SecurityException'));
    await render(<Probe onState={jest.fn()} />);
    await act(async () => undefined);
    expect(screen.getByText('state:unknown')).toBeTruthy();
  });

  // AC-1: iOS native events update the UI without waiting for the snapshot timer.
  it('receives CallKit changes once per state and removes the listener on blur', async () => {
    Platform.OS = 'ios';
    let change: (snapshot: { state: CallState; source: string }) => void = () => undefined;
    const remove = jest.fn();
    bridge.addListener.mockImplementation((_event, listener) => {
      change = listener;
      return { remove };
    });
    const onState = jest.fn();
    const view = await render(<Probe onState={onState} />);
    await screen.findByText('state:inactive');

    await act(() => {
      change({ state: 'active', source: 'callkit' });
      change({ state: 'active', source: 'callkit' });
    });
    expect(screen.getByText('state:active')).toBeTruthy();
    expect(onState.mock.calls).toEqual([['inactive'], ['active']]);
    await view.unmount();
    expect(remove).toHaveBeenCalledTimes(1);
  });

  // AC-2 / EC-1: a native promise can finish after the app has left the foreground.
  it('ignores an old start result after background and reads again on return', async () => {
    let finish: (value: { state: CallState; source: string }) => void = () => undefined;
    bridge.start.mockImplementationOnce(() => new Promise(resolve => { finish = resolve; }));
    const onState = jest.fn();
    await render(<Probe onState={onState} />);

    await act(() => appState('background'));
    await act(() => finish({ state: 'active', source: 'callkit' }));
    expect(screen.getByText('state:unknown')).toBeTruthy();
    expect(onState).not.toHaveBeenCalledWith('active');

    await act(() => appState('active'));
    expect(await screen.findByText('state:inactive')).toBeTruthy();
    expect(bridge.start).toHaveBeenCalledTimes(2);
  });

  it('does not observe when the screen mounts while the app is in the background', async () => {
    AppState.currentState = 'background';
    await render(<Probe onState={jest.fn()} />);
    expect(bridge.start).not.toHaveBeenCalled();
    expect(screen.getByText('state:unknown')).toBeTruthy();
    await act(() => appState('active'));
    expect(await screen.findByText('state:inactive')).toBeTruthy();
  });

  it('ignores a previous screen result after a new screen has focused', async () => {
    let finish: (value: { state: CallState; source: string }) => void = () => undefined;
    bridge.start.mockImplementationOnce(() => new Promise(resolve => { finish = resolve; }));
    const onState = jest.fn();
    const view = await render(<Probe key="first" onState={onState} />);
    await view.rerender(<Probe key="second" onState={onState} />);
    await screen.findByText('state:inactive');

    await act(() => finish({ state: 'active', source: 'callkit' }));
    expect(screen.getByText('state:inactive')).toBeTruthy();
    expect(onState).not.toHaveBeenCalledWith('active');
  });

  it('keeps a new CallKit event when an older snapshot finishes afterwards', async () => {
    Platform.OS = 'ios';
    jest.useFakeTimers();
    let finish: (value: { state: CallState; source: string }) => void = () => undefined;
    let change: (snapshot: { state: CallState; source: string }) => void = () => undefined;
    bridge.snapshot.mockImplementationOnce(() => new Promise(resolve => { finish = resolve; }));
    bridge.addListener.mockImplementation((_event, listener) => { change = listener; return { remove: jest.fn() }; });
    await render(<Probe onState={jest.fn()} />);
    await act(async () => jest.advanceTimersByTime(2000));

    await act(() => change({ state: 'active', source: 'callkit' }));
    await act(() => finish({ state: 'inactive', source: 'callkit' }));
    expect(screen.getByText('state:active')).toBeTruthy();
  });

  // AC-3: losing the native signal also invalidates the previous observed state.
  it('reports unknown when reading an active call fails', async () => {
    jest.useFakeTimers();
    bridge.start.mockResolvedValue({ state: 'active', source: 'callkit' });
    bridge.snapshot.mockRejectedValueOnce(new Error('Native observer unavailable'));
    const onState = jest.fn();
    await render(<Probe onState={onState} />);
    await act(async () => jest.advanceTimersByTime(2000));
    expect(screen.getByText('state:unknown')).toBeTruthy();
    expect(onState.mock.calls).toEqual([['active'], ['unknown']]);
  });

  it('grants call observation on iOS without asking for Android phone permission', async () => {
    Platform.OS = 'ios';
    const request = jest.spyOn(PermissionsAndroid, 'request');
    const alert = jest.spyOn(Alert, 'alert');
    await render(<Probe onState={jest.fn()} />);
    await fireEvent.press(screen.getByRole('button'));
    expect(request).not.toHaveBeenCalled();
    expect(alert).not.toHaveBeenCalled();
    expect(bridge.start).toHaveBeenCalledTimes(2);
  });

  // AC-6 permission limited
  it('asks for phone state on Android only after the user agrees, and stays unknown when denied', async () => {
    Platform.OS = 'android';
    const request = jest.spyOn(PermissionsAndroid, 'request').mockResolvedValue(PermissionsAndroid.RESULTS.DENIED);
    let answer = 'Để sau';
    jest.spyOn(Alert, 'alert').mockImplementation((_t, _m, buttons?: AlertButton[]) => {
      buttons?.find((button) => button.text === answer)?.onPress?.();
    });
    await render(<Probe onState={jest.fn()} />);
    await screen.findByText('state:inactive');

    await fireEvent.press(screen.getByRole('button'));
    expect(request).not.toHaveBeenCalled();

    answer = 'Tiếp tục';
    await fireEvent.press(screen.getByRole('button'));
    await waitFor(() => expect(request).toHaveBeenCalledWith(PermissionsAndroid.PERMISSIONS.READ_PHONE_STATE));
    expect(screen.getByText('state:unknown')).toBeTruthy();
    expect(bridge.start).toHaveBeenCalledTimes(1);
  });
});
