import type { ReactNode } from 'react';
import { ActivityIndicator, Platform, StyleSheet, View, type StyleProp, type ViewStyle } from 'react-native';

import { PressScale } from './Pressable';
import { Text } from './Text';
import { colors, elevation, minTouch, radius } from './theme';

type Kind = 'primary' | 'secondary' | 'ghost' | 'danger';

/** U+200A: a line-end space for Android's line breaker, so it may hang past the label's width. */
const HAIR_SPACE = '\u200A';

export interface ButtonProps {
  title: string;
  onPress: () => void;
  kind?: Kind;
  loading?: boolean;
  disabled?: boolean;
  icon?: ReactNode;
  style?: StyleProp<ViewStyle>;
  accessibilityHint?: string;
}

const palette: Record<Kind, { bg: string; fg: string; border?: string }> = {
  primary: { bg: colors.primary, fg: colors.white },
  secondary: { bg: colors.surface, fg: colors.ink, border: colors.border },
  ghost: { bg: 'transparent', fg: colors.primary },
  danger: { bg: colors.dangerSoft, fg: colors.danger },
};

export function Button({ title, onPress, kind = 'primary', loading, disabled, icon, style, accessibilityHint }: ButtonProps) {
  const tone = palette[kind];
  const inactive = disabled || loading;
  return (
    <PressScale
      accessibilityRole="button"
      accessibilityLabel={title}
      accessibilityHint={accessibilityHint}
      accessibilityState={{ disabled: !!inactive, busy: !!loading }}
      disabled={inactive}
      onPress={onPress}
      android_ripple={kind === 'ghost' ? undefined : { color: 'rgba(255,255,255,0.18)' }}
      style={[
        styles.base,
        { backgroundColor: tone.bg, borderColor: tone.border ?? tone.bg, borderWidth: tone.border ? 1 : 0 },
        kind === 'primary' && !inactive && elevation(2),
        inactive && { opacity: 0.55 },
        style,
      ]}
    >
      {loading ? (
        <ActivityIndicator color={tone.fg} />
      ) : (
        <View style={styles.content}>
          {icon}
          {/* One line, shrinkable: Android sometimes measured the label a little narrower than it
              draws, moved the last word to a second line and the button clipped it ("Về ví" → "Về"). */}
          {/* P23c: still clipped after a re-layout of a mounted screen. RN lays the text out at
              min(desiredWidth, floor(width)), so a label re-measured at its own rounded width can lose
              a pixel and wrap "ví" onto a hidden second line. A trailing hair space adds ~3 px to the
              measured width; Android lets a line-end space hang past the edge, so the words never wrap. */}
          <Text variant="bodyStrong" color={tone.fg} numberOfLines={1} textBreakStrategy="simple" style={styles.label}>
            {Platform.OS === 'android' ? `${title}${HAIR_SPACE}` : title}
          </Text>
        </View>
      )}
    </PressScale>
  );
}

const styles = StyleSheet.create({
  base: {
    minHeight: 54,
    minWidth: minTouch,
    paddingHorizontal: 20,
    borderRadius: radius.lg,
    alignItems: 'center',
    justifyContent: 'center',
    overflow: 'hidden',
  },
  content: { flexDirection: 'row', alignItems: 'center', gap: 8, maxWidth: '100%' },
  label: { flexShrink: 1 },
});
