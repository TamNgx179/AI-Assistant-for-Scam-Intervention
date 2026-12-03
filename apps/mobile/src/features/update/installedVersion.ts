import Constants, { ExecutionEnvironment } from 'expo-constants';
import { Platform } from 'react-native';

import { config } from '@/config';

/**
 * Whether this app can install an APK update: an Android release build talking to a server.
 * iOS updates through its own channel (P24); Expo Go and development builds have nothing to install.
 */
export function updatesSupported(): boolean {
  if (Platform.OS !== 'android' || __DEV__ || !config.apiUrl) return false;
  return Constants.executionEnvironment !== ExecutionEnvironment.StoreClient;
}

/**
 * The installed build number. app.config.ts copies android.versionCode into extra.buildNumber, so
 * both come from the same value in the same build (see the D-4 note in docs/mobile-release.md).
 */
export function installedVersionCode(): number | null {
  const value = (Constants.expoConfig?.extra as { buildNumber?: unknown } | undefined)?.buildNumber;
  return typeof value === 'number' && Number.isInteger(value) && value > 0 ? value : null;
}
