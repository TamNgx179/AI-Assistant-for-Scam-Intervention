import { StyleSheet, View } from 'react-native';

import { initials } from './format';
import { Text } from './Text';
import { colors } from './theme';

const tones = [
  [colors.primarySoft, colors.primary],
  [colors.accentSoft, colors.accentInk],
  [colors.violetSoft, colors.violet],
  [colors.tealSoft, colors.teal],
  [colors.successSoft, colors.success],
] as const;

/** Initials on a tint chosen from the name, so the same person always gets the same colour. */
export function Avatar({ name, size = 44 }: { name: string; size?: number }) {
  let hash = 0;
  for (const char of name) hash = (hash * 31 + char.charCodeAt(0)) | 0;
  const [bg, fg] = tones[Math.abs(hash) % tones.length];
  return (
    <View
      accessible={false}
      importantForAccessibility="no-hide-descendants"
      style={[styles.circle, { width: size, height: size, borderRadius: size / 2, backgroundColor: bg }]}
    >
      <Text variant="bodyStrong" color={fg} style={{ fontSize: size * 0.36, lineHeight: size * 0.5 }}>
        {initials(name)}
      </Text>
    </View>
  );
}

const styles = StyleSheet.create({ circle: { alignItems: 'center', justifyContent: 'center' } });
