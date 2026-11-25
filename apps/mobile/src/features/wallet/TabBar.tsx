import type { Tabs } from 'expo-router';
import { House, ReceiptText, ScanLine, UserRound, UsersRound, type LucideIcon } from 'lucide-react-native';
import type { ComponentProps } from 'react';
import { Pressable, StyleSheet, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

import { PressScale } from '@/ui/Pressable';
import { Text } from '@/ui/Text';
import { colors, elevation } from '@/ui/theme';

type BottomTabBarProps = Parameters<NonNullable<ComponentProps<typeof Tabs>['tabBar']>>[0];

const TABS: Record<string, { label: string; Icon: LucideIcon }> = {
  index: { label: 'Trang chủ', Icon: House },
  history: { label: 'Lịch sử', Icon: ReceiptText },
  payees: { label: 'Danh bạ', Icon: UsersRound },
  scan: { label: 'Quét QR', Icon: ScanLine },
  profile: { label: 'Hồ sơ', Icon: UserRound },
};

/** MoMo-style bar: two tabs, a raised round "scan" action in the middle, two tabs. */
export function TabBar({ state, navigation }: BottomTabBarProps) {
  const insets = useSafeAreaInsets();
  return (
    <View style={[styles.bar, elevation(3), { paddingBottom: Math.max(insets.bottom, 8) }]}>
      {state.routes.map((route, index) => {
        const tab = TABS[route.name];
        if (!tab) return null;
        const focused = state.index === index;
        const go = () => {
          const event = navigation.emit({ type: 'tabPress', target: route.key, canPreventDefault: true });
          if (!focused && !event.defaultPrevented) navigation.navigate(route.name);
        };
        if (route.name === 'scan') {
          return (
            <View key={route.key} style={styles.slot}>
              <PressScale accessibilityRole="button" accessibilityLabel="Quét mã QR" onPress={go} style={[styles.scan, elevation(3)]}>
                <tab.Icon size={28} color={colors.white} />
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
            <View style={[styles.pill, focused && { backgroundColor: colors.primarySoft }]}>
              <tab.Icon size={22} color={focused ? colors.primary : colors.subtle} strokeWidth={focused ? 2.4 : 2} />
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
  pill: { width: 52, height: 30, borderRadius: 15, alignItems: 'center', justifyContent: 'center' },
  activeLabel: { fontFamily: 'BeVietnamPro_600SemiBold' },
  scan: {
    width: 60,
    height: 60,
    borderRadius: 30,
    marginTop: -30,
    backgroundColor: colors.primary,
    borderWidth: 4,
    borderColor: colors.surface,
    alignItems: 'center',
    justifyContent: 'center',
  },
  scanLabel: { marginTop: 2 },
});
