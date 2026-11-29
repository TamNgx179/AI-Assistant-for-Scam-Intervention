import { act, fireEvent, render, screen, waitFor } from '@testing-library/react-native';
import { Alert, AppState, type AlertButton, PermissionsAndroid, Platform, Pressable, Text } from 'react-native';

import { useCallObservation, type CallState } from '../useCallObservation';

jest.mock('expo-modules-core', () => {
  const bridge = {
    start: jest.fn(async () => ({ state: 'inactive', source: 'telephony' })),
    snapshot: jest.fn(async () => ({ state: 'inactive', source: 'telephony' })),
    stop: jest.fn(async () => undefined),
  };
  return {
    ...jest.requireActual('expo-modules-core'),
    requireOptionalNativeModule: (name: string) => (name === 'SecureSharkCallObserver' ? bridge : null),
    __bridge: bridge,
  };
});

const bridge = (require('expo-modules-core') as { __bridge: Record<'start' | 'snapshot' | 'stop', jest.Mock> }).__bridge;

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

beforeEach(() => {
  jest.restoreAllMocks();
  Object.values(bridge).forEach((fn) => fn.mockClear());
  bridge.start.mockImplementation(async () => ({ state: 'inactive', source: 'telephony' }));
  jest.spyOn(AppState, 'addEventListener').mockImplementation(((_type: string, listener: (state: string) => void) => {
    appState = listener;
    return { remove: jest.fn() };
  }) as never);
});
afterEach(() => {
  Platform.OS = os;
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
