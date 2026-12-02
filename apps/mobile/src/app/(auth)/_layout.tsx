import { Stack } from 'expo-router';

export const unstable_settings = { anchor: 'login' };

export default function AuthGroupLayout() {
  return <Stack screenOptions={{ headerShown: false, animation: 'fade' }} />;
}
