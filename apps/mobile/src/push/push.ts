import { getMessaging, getToken, onMessage, onTokenRefresh } from '@react-native-firebase/messaging';
import * as Notifications from 'expo-notifications';
import { Platform } from 'react-native';

import type { DevicePlatform } from '@/api/types';

/** Android channel the backend targets (FCM android.notification.channel_id). */
export const CHANNEL_ID = 'transfers';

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

/** The channel must exist before asking, or Android 13+ shows no permission prompt. */
export async function ensureChannel(): Promise<void> {
  if (Platform.OS !== 'android') return;
  await Notifications.setNotificationChannelAsync(CHANNEL_ID, {
    name: 'Giao dịch và bảo mật',
    importance: Notifications.AndroidImportance.HIGH,
    vibrationPattern: [0, 200, 120, 200],
    lightColor: '#1F5EFF',
  });
}

export type PushResult = 'registered' | 'denied';

/**
 * Channel → permission → FCM token → backend; keeps the backend in sync on token rotation and
 * shows pushes that arrive while the app is open. A denied permission never blocks the app.
 */
export async function registerPush(register: Register): Promise<PushResult> {
  await ensureChannel();
  let permission = await Notifications.getPermissionsAsync();
  if (!permission.granted && permission.canAskAgain) permission = await Notifications.requestPermissionsAsync();
  if (!permission.granted) return 'denied';

  const messaging = getMessaging();
  const token = await getToken(messaging);
  await register(token, platform());
  currentToken = token;

  unsubscribers.forEach((unsubscribe) => unsubscribe());
  unsubscribers = [
    onTokenRefresh(messaging, (next) => {
      currentToken = next;
      void register(next, platform()).catch(() => undefined);
    }),
    onMessage(messaging, (message) => {
      const title = message.notification?.title;
      if (!title) return;
      void Notifications.scheduleNotificationAsync({
        content: { title, body: message.notification?.body ?? '', data: message.data ?? {} },
        trigger: null,
      });
    }),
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
