import Constants, { ExecutionEnvironment } from 'expo-constants';

/**
 * True when the app runs inside the Expo Go client (branch feat/expo-go). Expo Go has no custom native
 * code: no Firebase, no Google Sign-In, no CallKit module. Those features are skipped, not faked.
 */
export const isExpoGo = Constants.executionEnvironment === ExecutionEnvironment.StoreClient;

/** Expo Go only: EXPO_PUBLIC_SIMULATE_CALL=true reports an active call so the held-transfer flow can be tried. */
export const simulateCall = isExpoGo && process.env.EXPO_PUBLIC_SIMULATE_CALL === 'true';
