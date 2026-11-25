import type { ReactNode } from 'react';
import { StyleSheet, View, type StyleProp, type ViewStyle } from 'react-native';

import { colors, elevation, radius } from './theme';

export function Card({ children, style, raised = 1 }: { children: ReactNode; style?: StyleProp<ViewStyle>; raised?: 0 | 1 | 2 | 3 }) {
  return <View style={[styles.card, raised > 0 && elevation(raised as 1 | 2 | 3), style]}>{children}</View>;
}

const styles = StyleSheet.create({
  card: { backgroundColor: colors.surface, borderRadius: radius.lg, padding: 16 },
});
