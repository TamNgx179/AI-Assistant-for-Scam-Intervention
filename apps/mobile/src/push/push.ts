import * as Notifications from 'expo-notifications';
import { Platform } from 'react-native';

import type { DevicePlatform } from '@/api/types';

import { firebaseMessaging } from './firebase';
import { CHANNEL_ID, ensureChannel, presentPush } from './present';

export { CHANNEL_ID, ensureChannel };

type Register = (token: string, platform: DevicePlatform) => Promise<void>;
type Unregister = (token: string) => Promise<void>;

let currentToken: string | null = null;
let unsubscribers: (() => void)[] = [];

Notifications.setNotificationHandler({
  handleNotification: async () => ({
    shouldShowBanner: true,
    shouldShowList: true,
    shouldPlaySound: true,
    shouldSetBadge: false,
  }),
});

const platform = (): DevicePlatform => (Platform.OS === 'ios' ? 'IOS' : 'ANDROID');

export type PushResult = 'registered' | 'denied';

function allowed(permission: Notifications.NotificationPermissionsStatus): boolean {
  return permission.granted || (Platform.OS === 'ios'
    && permission.ios?.status === Notifications.IosAuthorizationStatus.PROVISIONAL);
}

/**
 * Channel → permission → FCM token → backend; keeps the backend in sync on token rotation and
 * shows pushes that arrive while the app is open. A denied permission never blocks the app.
 */
export async function registerPush(register: Register): Promise<PushResult> {
  const firebase = firebaseMessaging();
  if (!firebase) return 'denied'; // Expo Go: no Firebase, so no push; the app stays usable.
  const { getMessaging, getToken, isDeviceRegisteredForRemoteMessages, onMessage, onTokenRefresh, registerDeviceForRemoteMessages } = firebase;
  await ensureChannel();
  let permission = await Notifications.getPermissionsAsync();
  if (!allowed(permission) && permission.canAskAgain) permission = await Notifications.requestPermissionsAsync();
  if (!allowed(permission)) return 'denied';

  const messaging = getMessaging();
  // Notification authorization and APNs registration are separate steps on iOS. In particular,
  // getToken rejects if the first permission prompt finishes before auto-registration does.
  if (Platform.OS === 'ios' && !isDeviceRegisteredForRemoteMessages(messaging)) {
    await registerDeviceForRemoteMessages(messaging);
  }
  const token = await getToken(messaging);
  await register(token, platform());
  currentToken = token;

  unsubscribers.forEach((unsubscribe) => unsubscribe());
  unsubscribers = [
    onTokenRefresh(messaging, (next) => {
      currentToken = next;
      void register(next, platform()).catch(() => undefined);
    }),
    onMessage(messaging, (message) => void presentPush(message).catch(() => undefined)),
  ];
  return 'registered';
}

/** On sign-out: the backend forgets this device, so the next account here does not get our notices. */
export async function unregisterPush(unregister: Unregister): Promise<void> {
  unsubscribers.forEach((unsubscribe) => unsubscribe());
  unsubscribers = [];
  const token = currentToken;
  currentToken = null;
  if (token) await unregister(token);
}
