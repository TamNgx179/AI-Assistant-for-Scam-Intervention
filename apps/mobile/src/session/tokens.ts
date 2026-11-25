import * as SecureStore from 'expo-secure-store';

const KEY = 'fd.refreshToken';
const OPTIONS: SecureStore.SecureStoreOptions = { keychainAccessible: SecureStore.AFTER_FIRST_UNLOCK_THIS_DEVICE_ONLY };

/** The refresh token, in the Android Keystore / iOS Keychain. Never logged. */
export const refreshTokenStore = {
  get: () => SecureStore.getItemAsync(KEY, OPTIONS),
  set: (value: string) => SecureStore.setItemAsync(KEY, value, OPTIONS),
  clear: () => SecureStore.deleteItemAsync(KEY, OPTIONS),
};
