import { isExpoGo } from '@/runtime';

type Messaging = typeof import('@react-native-firebase/messaging');

/**
 * React Native Firebase loaded on demand: importing it in Expo Go throws, so Expo Go gets null and
 * every caller skips push. Dev and release builds get the real module.
 */
export function firebaseMessaging(): Messaging | null {
  if (isExpoGo) return null;
  return require('@react-native-firebase/messaging') as Messaging;
}
