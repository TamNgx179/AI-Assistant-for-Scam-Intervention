import { TransferNotifications } from '@/push/TransferNotifications';
import {
  BeVietnamPro_400Regular,
  BeVietnamPro_500Medium,
  BeVietnamPro_600SemiBold,
  BeVietnamPro_700Bold,
  useFonts,
} from '@expo-google-fonts/be-vietnam-pro';
import { QueryClientProvider, focusManager } from '@tanstack/react-query';
import { Stack } from 'expo-router';
import * as SplashScreen from 'expo-splash-screen';
import { StatusBar } from 'expo-status-bar';
import { useEffect } from 'react';
import { AppState, View } from 'react-native';
import { GestureHandlerRootView } from 'react-native-gesture-handler';
import { SafeAreaProvider } from 'react-native-safe-area-context';

import { SafetyFrame } from '@/features/safety/SafetyBanner';
import { SafetySignalsProvider } from '@/features/safety/SafetySignals';
import { OfflineScreen } from '@/features/session/OfflineScreen';
import { AppUpdate } from '@/features/update/AppUpdate';
import { queryClient } from '@/session/queryClient';
import { bootstrap } from '@/session/session';
import { useSession } from '@/session/store';
import { colors } from '@/ui/theme';
import { ToastHost } from '@/ui/Toast';

void SplashScreen.preventAutoHideAsync().catch(() => undefined);

// Refetch stale queries when the app comes back to the foreground.
AppState.addEventListener('change', (state) => focusManager.setFocused(state === 'active'));

export default function RootLayout() {
  const [fontsLoaded] = useFonts({ BeVietnamPro_400Regular, BeVietnamPro_500Medium, BeVietnamPro_600SemiBold, BeVietnamPro_700Bold });
  const status = useSession((state) => state.status);

  useEffect(() => {
    void bootstrap();
  }, []);

  const ready = fontsLoaded && status !== 'booting';
  useEffect(() => {
    if (ready) void SplashScreen.hideAsync().catch(() => undefined);
  }, [ready]);

  if (!ready) return <View style={{ flex: 1, backgroundColor: colors.primary }} />;

  return (
    <GestureHandlerRootView style={{ flex: 1 }}>
      <SafeAreaProvider>
        <QueryClientProvider client={queryClient}>
          <StatusBar style="dark" />
          {/* P28a: session-wide call / screen-share signals and the Mức 1 warning above every screen. */}
          <SafetySignalsProvider>
          <SafetyFrame>
          {status === 'offline' ? (
            <OfflineScreen />
          ) : (
            <Stack screenOptions={{ headerShown: false, contentStyle: { backgroundColor: colors.background }, animation: 'slide_from_right' }}>
              <Stack.Protected guard={status === 'signedOut'}>
                <Stack.Screen name="(auth)" />
              </Stack.Protected>
              <Stack.Protected guard={status === 'needsUsername'}>
                <Stack.Screen name="username" />
              </Stack.Protected>
              <Stack.Protected guard={status === 'needsPin'}>
                <Stack.Screen name="create-pin" />
              </Stack.Protected>
              <Stack.Protected guard={status === 'signedIn'}>
                <Stack.Screen name="(app)" />
              </Stack.Protected>
              {/* Reached from Register (signed out) and Profile (signed in). Guarded, so while a
                  username or PIN is still missing the router opens that step and not this page. */}
              <Stack.Protected guard={status === 'signedOut' || status === 'signedIn'}>
                <Stack.Screen name="policy" />
              </Stack.Protected>
            </Stack>
          )}
          </SafetyFrame>
          </SafetySignalsProvider>
          <TransferNotifications />
          <AppUpdate />
          <ToastHost />
        </QueryClientProvider>
      </SafeAreaProvider>
    </GestureHandlerRootView>
  );
}
