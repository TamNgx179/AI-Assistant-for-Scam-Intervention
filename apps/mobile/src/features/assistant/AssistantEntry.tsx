import { router } from 'expo-router';
import { Bot, Pin } from 'lucide-react-native';
import { Pressable, StyleSheet, View } from 'react-native';

import { useFeatures } from '@/features/flags/useFeatures';
import { Text } from '@/ui/Text';
import { colors, elevation, radius } from '@/ui/theme';

/** "Trợ lý AI" pinned at the top of the Tin nhắn tab (P19); hidden while the assistant is off. */
export function AssistantRow() {
  const on = useFeatures().isOn('ASSISTANT');
  if (!on) return null;
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel="Trợ lý AI, đã ghim, hỏi đáp về lừa đảo"
      onPress={() => router.push('/assistant')}
      android_ripple={{ color: colors.primarySoft }}
      style={styles.row}
    >
      <View style={styles.icon}><Bot size={26} color={colors.white} /></View>
      <View style={{ flex: 1, gap: 2 }}>
        <View style={styles.title}>
          <Text variant="bodyStrong">Trợ lý AI</Text>
          <View style={styles.pin} accessibilityElementsHidden importantForAccessibility="no-hide-descendants">
            <Pin size={14} color={colors.primary} fill={colors.primary} />
          </View>
        </View>
        <Text variant="label" color={colors.muted} numberOfLines={1}>Hỏi khi nghi bị lừa, tìm hiểu các kiểu lừa đảo</Text>
      </View>
    </Pressable>
  );
}

/**
 * Floating button on Home (P19), bottom-right just above the tab bar like the chat bubbles on
 * websites: one tap opens the assistant chat. Hidden while the assistant is off.
 */
export function AssistantFab() {
  const on = useFeatures().isOn('ASSISTANT');
  if (!on) return null;
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel="Mở trợ lý AI chống lừa đảo"
      onPress={() => router.push('/assistant')}
      style={({ pressed }) => [styles.fab, elevation(3), pressed && { transform: [{ scale: 0.94 }] }]}
    >
      <Bot size={28} color={colors.white} />
      <View style={styles.fabBadge}>
        <Text variant="caption" color={colors.white} style={{ fontSize: 10, lineHeight: 13 }}>AI</Text>
      </View>
    </Pressable>
  );
}

const styles = StyleSheet.create({
  row: { flexDirection: 'row', alignItems: 'center', gap: 12, minHeight: 72, paddingVertical: 10, marginBottom: 8 },
  icon: { width: 52, height: 52, borderRadius: 26, alignItems: 'center', justifyContent: 'center', backgroundColor: colors.primary },
  title: { flexDirection: 'row', alignItems: 'center', gap: 6 },
  pin: { transform: [{ rotate: '45deg' }] },
  fab: { position: 'absolute', right: 16, bottom: 16, width: 60, height: 60, borderRadius: 30, alignItems: 'center',
    justifyContent: 'center', backgroundColor: colors.primary, borderWidth: 3, borderColor: colors.white },
  fabBadge: { position: 'absolute', top: -4, right: -4, minWidth: 22, paddingHorizontal: 4, borderRadius: radius.pill,
    alignItems: 'center', backgroundColor: colors.accentInk, borderWidth: 2, borderColor: colors.white },
});
