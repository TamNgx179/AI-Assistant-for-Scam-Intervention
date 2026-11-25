import { CheckCircle2, AlertCircle } from 'lucide-react-native';
import { useEffect } from 'react';
import { StyleSheet, View } from 'react-native';
import Animated, { FadeInUp, FadeOutUp } from 'react-native-reanimated';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { create } from 'zustand';

import { Text } from './Text';
import { colors, elevation, radius } from './theme';

interface ToastState {
  message: string | null;
  tone: 'success' | 'danger';
  key: number;
  show: (message: string, tone?: 'success' | 'danger') => void;
  hide: () => void;
}

export const useToast = create<ToastState>((set) => ({
  message: null,
  tone: 'success',
  key: 0,
  show: (message, tone = 'success') => set((state) => ({ message, tone, key: state.key + 1 })),
  hide: () => set({ message: null }),
}));

export const toast = (message: string, tone: 'success' | 'danger' = 'success') => useToast.getState().show(message, tone);

/** Short confirmation at the top of the screen, gone after 2.5 s. Announced to screen readers. */
export function ToastHost() {
  const { message, tone, key, hide } = useToast();
  const insets = useSafeAreaInsets();
  useEffect(() => {
    if (!message) return;
    const timer = setTimeout(hide, 2500);
    return () => clearTimeout(timer);
  }, [message, key, hide]);
  if (!message) return null;
  const Icon = tone === 'success' ? CheckCircle2 : AlertCircle;
  return (
    <View pointerEvents="none" style={[StyleSheet.absoluteFill, { paddingTop: insets.top + 8, alignItems: 'center' }]}>
      <Animated.View key={key} entering={FadeInUp.duration(220)} exiting={FadeOutUp.duration(180)} style={[styles.toast, elevation(3)]}>
        <Icon size={18} color={tone === 'success' ? colors.success : colors.danger} />
        <Text variant="label" accessibilityLiveRegion="polite" accessibilityRole="alert" style={{ flexShrink: 1 }}>
          {message}
        </Text>
      </Animated.View>
    </View>
  );
}

const styles = StyleSheet.create({
  toast: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 8,
    maxWidth: '90%',
    paddingHorizontal: 16,
    paddingVertical: 12,
    borderRadius: radius.pill,
    backgroundColor: colors.surface,
  },
});
