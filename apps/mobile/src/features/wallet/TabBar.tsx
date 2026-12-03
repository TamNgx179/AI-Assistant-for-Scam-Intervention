import { LinearGradient } from 'expo-linear-gradient';
import type { Tabs } from 'expo-router';
import { House, MessageCircle, ReceiptText, ScanLine, UserRound, type LucideIcon } from 'lucide-react-native';
import type { ComponentProps } from 'react';
import { Pressable, StyleSheet, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

import { PressScale } from '@/ui/Pressable';
import { Text } from '@/ui/Text';
import { colors, elevation, heroGradient } from '@/ui/theme';

type BottomTabBarProps = Parameters<NonNullable<ComponentProps<typeof Tabs>['tabBar']>>[0];

const TABS: Record<string, { label: string; Icon: LucideIcon }> = {
  index: { label: 'Trang chủ', Icon: House },
  history: { label: 'Lịch sử', Icon: ReceiptText },
  chat: { label: 'Tin nhắn', Icon: MessageCircle },
  scan: { label: 'Quét QR', Icon: ScanLine },
  profile: { label: 'Hồ sơ', Icon: UserRound },
};

/** MoMo-style bar: two tabs, a raised round "scan" action in the middle, two tabs. */
export function TabBar({ state, emitter, navigateToTab }: BottomTabBarProps) {
  const insets = useSafeAreaInsets();
  return (
    <View style={[styles.bar, elevation(3), { paddingBottom: Math.max(insets.bottom, 8) }]}>
      {state.routes.map((route, index) => {
        const tab = TABS[route.name];
        if (!tab) return null;
        const focused = state.index === index;
        const go = () => {
          const event = emitter.emit({ type: 'tabPress', target: route.key, canPreventDefault: true });
          if (!focused && !event.defaultPrevented) navigateToTab(route.key);
        };
        if (route.name === 'scan') {
          return (
            <View key={route.key} style={styles.slot}>
              {/* MoMo-style raised centre action: gradient disc in a white ring, opens the scanner. */}
              <PressScale accessibilityRole="button" accessibilityLabel="Quét mã QR" onPress={go} style={[styles.scan, elevation(3)]}>
                <LinearGradient colors={heroGradient} start={{ x: 0, y: 0 }} end={{ x: 1, y: 1 }} style={styles.scanDisc}>
                  <tab.Icon size={28} color={colors.white} />
                </LinearGradient>
              </PressScale>
              <Text variant="caption" color={focused ? colors.primary : colors.muted} style={styles.scanLabel}>
                {tab.label}
              </Text>
            </View>
          );
        }
        return (
          <Pressable
            key={route.key}
            accessibilityRole="tab"
            accessibilityState={{ selected: focused }}
            accessibilityLabel={tab.label}
            onPress={go}
            style={styles.slot}
          >
            <View style={styles.iconSlot}>
              <tab.Icon size={24} color={focused ? colors.primary : colors.subtle} strokeWidth={focused ? 2.2 : 1.8} />
            </View>
            <Text variant="caption" color={focused ? colors.primary : colors.muted} style={focused ? styles.activeLabel : undefined}>
              {tab.label}
            </Text>
          </Pressable>
        );
      })}
    </View>
  );
}

const styles = StyleSheet.create({
  bar: {
    flexDirection: 'row',
    backgroundColor: colors.surface,
    borderTopLeftRadius: 24,
    borderTopRightRadius: 24,
    paddingTop: 8,
  },
  slot: { flex: 1, alignItems: 'center', justifyContent: 'flex-end', minHeight: 56, gap: 2 },
  iconSlot: { height: 30, alignItems: 'center', justifyContent: 'center' },
  activeLabel: { fontFamily: 'BeVietnamPro_600SemiBold' },
  scan: {
    width: 64,
    height: 64,
    borderRadius: 32,
    marginTop: -32,
    padding: 4,
    backgroundColor: colors.surface,
  },
  scanDisc: { flex: 1, borderRadius: 28, alignItems: 'center', justifyContent: 'center' },
  scanLabel: { marginTop: 2 },
});
