import { EyeOff } from 'lucide-react-native';
import type { ReactNode } from 'react';
import { StyleSheet, View, type StyleProp, type ViewStyle } from 'react-native';
import { Text } from '@/ui/Text';
import { colors, radius } from '@/ui/theme';
import { useSafetySignals } from './SafetySignals';

export const MASK_LABEL = 'Đã ẩn khi chia sẻ màn hình';

/**
 * Mức 1 (P28a, docs/spec.md rule 68): while the screen is shared, the children (balance, PIN or
 * OTP boxes, receive QR) are not rendered at all, so they cannot reach the shared stream.
 */
export function SensitiveMask({ children, style, onDark = false }: { children: ReactNode; style?: StyleProp<ViewStyle>; onDark?: boolean }) {
  const { sharing } = useSafetySignals();
  if (!sharing) return <>{children}</>;
  const tint = onDark ? colors.white : colors.muted;
  return (
    <View accessible accessibilityLabel={MASK_LABEL} style={[styles.mask, onDark && styles.dark, style]}>
      <EyeOff size={18} color={tint} />
      <Text variant="label" color={tint}>
        {MASK_LABEL}
      </Text>
    </View>
  );
}

const styles = StyleSheet.create({
  mask: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'center',
    gap: 8,
    minHeight: 56,
    paddingHorizontal: 12,
    borderRadius: radius.md,
    backgroundColor: colors.border,
  },
  dark: { backgroundColor: 'rgba(255,255,255,0.18)' },
});
