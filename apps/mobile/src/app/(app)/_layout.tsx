import { Stack } from 'expo-router';
import { useEffect } from 'react';

import { registerPush } from '@/push/push';
import { fd } from '@/session/session';
import { colors } from '@/ui/theme';

export default function AppGroupLayout() {
  useEffect(() => {
    // Best effort: a refused permission or a missing Play Services never blocks the wallet.
    void registerPush((token, platform) => fd.registerDevice(token, platform)).catch(() => undefined);
  }, []);

  return (
    <Stack screenOptions={{ headerShown: false, contentStyle: { backgroundColor: colors.background }, animation: 'slide_from_right' }}>
      <Stack.Screen name="(tabs)" />
      <Stack.Screen name="my-qr" options={{ animation: 'slide_from_bottom' }} />
      <Stack.Screen name="find" />
    </Stack>
  );
}
