import { getToken, onTokenRefresh } from '@react-native-firebase/messaging';
import * as Notifications from 'expo-notifications';
import { Platform } from 'react-native';

import { CHANNEL_ID, registerPush, unregisterPush } from '../push';

const notifications = Notifications as jest.Mocked<typeof Notifications>;

beforeEach(async () => {
  jest.clearAllMocks();
  await unregisterPush(async () => undefined);
  Platform.OS = 'android';
});

// R-3 / AC-7 (client part)
describe('push registration', () => {
  it('creates the transfers channel before asking, then registers the FCM token as ANDROID', async () => {
    const order: string[] = [];
    notifications.setNotificationChannelAsync.mockImplementation(async () => {
      order.push('channel');
      return null;
    });
    notifications.getPermissionsAsync.mockImplementation(async () => {
      order.push('check');
      return { granted: false, canAskAgain: true } as never;
    });
    notifications.requestPermissionsAsync.mockImplementation(async () => {
      order.push('ask');
      return { granted: true, canAskAgain: true } as never;
    });
    const register = jest.fn(async () => undefined);

    await expect(registerPush(register)).resolves.toBe('registered');

    expect(order).toEqual(['channel', 'check', 'ask']);
    expect(notifications.setNotificationChannelAsync).toHaveBeenCalledWith(CHANNEL_ID, expect.objectContaining({ importance: Notifications.AndroidImportance.HIGH }));
    expect(register).toHaveBeenCalledWith('fcm-test-token', 'ANDROID');
  });

  // EC-9
  it('does not request a token when the permission is denied', async () => {
    notifications.getPermissionsAsync.mockResolvedValue({ granted: false, canAskAgain: false } as never);
    const register = jest.fn(async () => undefined);

    await expect(registerPush(register)).resolves.toBe('denied');

    expect(getToken).not.toHaveBeenCalled();
    expect(register).not.toHaveBeenCalled();
  });

  it('sends a rotated token to the backend again', async () => {
    notifications.getPermissionsAsync.mockResolvedValue({ granted: true, canAskAgain: true } as never);
    let rotate: (token: string) => void = () => undefined;
    (onTokenRefresh as jest.Mock).mockImplementation((_m, listener) => {
      rotate = listener;
      return jest.fn();
    });
    const register = jest.fn(async () => undefined);
    await registerPush(register);

    rotate('fcm-rotated');

    expect(register).toHaveBeenLastCalledWith('fcm-rotated', 'ANDROID');
    const unregister = jest.fn(async () => undefined);
    await unregisterPush(unregister);
    expect(unregister).toHaveBeenCalledWith('fcm-rotated');
  });

  it('uses IOS as the platform on iOS', async () => {
    Platform.OS = 'ios';
    notifications.getPermissionsAsync.mockResolvedValue({ granted: true, canAskAgain: true } as never);
    const register = jest.fn(async () => undefined);
    await registerPush(register);
    expect(notifications.setNotificationChannelAsync).not.toHaveBeenCalled();
    expect(register).toHaveBeenCalledWith('fcm-test-token', 'IOS');
  });
});
