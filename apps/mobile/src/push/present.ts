import * as Notifications from 'expo-notifications';
import { Platform } from 'react-native';

/** Android channel for transfer and security notices. */
export const CHANNEL_ID = 'transfers';

/** The parts of an FCM message this app reads (react-native-firebase RemoteMessage). */
export interface IncomingPush {
  messageId?: string;
  data?: Record<string, unknown>;
  notification?: { title?: string; body?: string };
}

const text = (value: unknown) => (typeof value === 'string' ? value : undefined);

/** The chat thread on screen (P18): its own new-message notices are not shown again. */
let activeConversation: string | null = null;
export const setActiveConversation = (id: string | null) => {
  activeConversation = id;
};

/** The channel must exist before asking for permission, or Android 13+ shows no prompt. */
export async function ensureChannel(): Promise<void> {
  if (Platform.OS !== 'android') return;
  await Notifications.setNotificationChannelAsync(CHANNEL_ID, {
    name: 'Giao dịch và bảo mật',
    importance: Notifications.AndroidImportance.HIGH,
    vibrationPattern: [0, 200, 120, 200],
    lightColor: '#1F5EFF',
  });
}

/**
 * Shows an incoming push as a local notification carrying the push data. The backend sends Android
 * a data-only message (title / message in data), so the app draws it itself, in the foreground or
 * from the background handler when the app was closed. A tap then reaches expo-notifications with
 * the data intact (transferId), which an OS-drawn notification on a killed app does not guarantee.
 * The event id is the notification id, so a repeated delivery replaces instead of stacking.
 */
export async function presentPush(message: IncomingPush): Promise<void> {
  const data = message.data ?? {};
  const title = text(data.title) ?? message.notification?.title;
  if (!title) return;
  if (activeConversation && text(data.conversationId) === activeConversation) return;
  const body = text(data.message) ?? message.notification?.body ?? '';
  await ensureChannel();
  await Notifications.scheduleNotificationAsync({
    identifier: text(data.eventId) ?? message.messageId,
    content: { title, body, data },
    trigger: Platform.OS === 'android' ? { channelId: CHANNEL_ID } : null,
  });
}
