import type { LucideIcon } from 'lucide-react-native';
import { AlertCircle, CheckCircle2, Info, WifiOff } from 'lucide-react-native';
import { useEffect } from 'react';
import { StyleSheet, View, type StyleProp, type ViewStyle } from 'react-native';
import Animated, { useAnimatedStyle, useReducedMotion, useSharedValue, withRepeat, withTiming } from 'react-native-reanimated';

import { Button } from './Button';
import { Text } from './Text';
import { colors, radius } from './theme';

type Tone = 'info' | 'success' | 'danger';
const toneStyle: Record<Tone, { bg: string; fg: string; Icon: LucideIcon }> = {
  info: { bg: colors.primarySoft, fg: colors.primaryDark, Icon: Info },
  success: { bg: colors.successSoft, fg: colors.success, Icon: CheckCircle2 },
  danger: { bg: colors.dangerSoft, fg: colors.danger, Icon: AlertCircle },
};

/** Inline message (form error, success notice). Danger is announced as an alert. */
export function Notice({ tone = 'info', message, style }: { tone?: Tone; message: string; style?: StyleProp<ViewStyle> }) {
  const { bg, fg, Icon } = toneStyle[tone];
  return (
    <View
      accessibilityRole={tone === 'danger' ? 'alert' : undefined}
      accessibilityLiveRegion="polite"
      style={[styles.notice, { backgroundColor: bg }, style]}
    >
      <Icon size={18} color={fg} />
      <Text variant="label" color={fg} style={{ flex: 1 }}>
        {message}
      </Text>
    </View>
  );
}

export function EmptyState({ icon: Icon, title, message, action }: { icon: LucideIcon; title: string; message: string; action?: { title: string; onPress: () => void } }) {
  return (
    <View style={styles.empty}>
      <View style={styles.emptyIcon}>
        <Icon size={30} color={colors.primary} />
      </View>
      <Text variant="heading" center>
        {title}
      </Text>
      <Text variant="body" color={colors.muted} center style={{ marginTop: 6, maxWidth: 300 }}>
        {message}
      </Text>
      {action && <Button title={action.title} onPress={action.onPress} style={{ marginTop: 20, alignSelf: 'stretch' }} />}
    </View>
  );
}

export function ErrorState({ message, onRetry, offline }: { message: string; onRetry: () => void; offline?: boolean }) {
  return (
    <View style={styles.empty}>
      <View style={[styles.emptyIcon, { backgroundColor: colors.dangerSoft }]}>
        {offline ? <WifiOff size={30} color={colors.danger} /> : <AlertCircle size={30} color={colors.danger} />}
      </View>
      <Text variant="heading" center>
        {offline ? 'Mất kết nối' : 'Không tải được dữ liệu'}
      </Text>
      <Text variant="body" color={colors.muted} center style={{ marginTop: 6, maxWidth: 300 }}>
        {message}
      </Text>
      <Button title="Thử lại" kind="secondary" onPress={onRetry} style={{ marginTop: 20, alignSelf: 'stretch' }} />
    </View>
  );
}

/** Pulsing placeholder block while data loads (static when reduced motion is on). */
export function Skeleton({ height = 16, width = '100%', style }: { height?: number; width?: number | `${number}%`; style?: StyleProp<ViewStyle> }) {
  const reduced = useReducedMotion();
  const opacity = useSharedValue(0.55);
  useEffect(() => {
    if (!reduced) opacity.value = withRepeat(withTiming(1, { duration: 700 }), -1, true);
  }, [opacity, reduced]);
  const animated = useAnimatedStyle(() => ({ opacity: opacity.value }));
  return <Animated.View accessibilityLabel="Đang tải" style={[{ height, width, borderRadius: radius.sm, backgroundColor: '#E4EAF7' }, animated, style]} />;
}

const styles = StyleSheet.create({
  notice: { flexDirection: 'row', alignItems: 'center', gap: 10, padding: 12, borderRadius: radius.md, marginBottom: 12 },
  empty: { alignItems: 'center', paddingVertical: 40, paddingHorizontal: 24 },
  emptyIcon: {
    width: 68,
    height: 68,
    borderRadius: 34,
    backgroundColor: colors.primarySoft,
    alignItems: 'center',
    justifyContent: 'center',
    marginBottom: 16,
  },
});
