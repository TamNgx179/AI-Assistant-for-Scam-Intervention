import { router } from 'expo-router';
import { ChevronDown, ShieldAlert } from 'lucide-react-native';
import { useEffect, useState, type ReactNode } from 'react';
import { Pressable, StyleSheet, View } from 'react-native';
import { SafeAreaInsetsContext, useSafeAreaInsets } from 'react-native-safe-area-context';
import { useFeatures } from '@/features/flags/useFeatures';
import { useSession } from '@/session/store';
import { Text } from '@/ui/Text';
import { colors, minTouch, radius } from '@/ui/theme';
import { useSafetySignals } from './SafetySignals';

export const BANNER_TITLE = 'Màn hình đang được chia sẻ';

/**
 * Mức 1 (P28a, docs/spec.md rule 68): a warning that stays at the top of every screen while the
 * screen is shared or recorded. It never blocks the app. "Tôi hiểu" only shrinks it to a thin bar,
 * which can be opened again; it disappears when sharing stops.
 */
export function SafetyBanner() {
  const { sharing } = useSafetySignals();
  const insets = useSafeAreaInsets();
  const signedIn = useSession((s) => s.status === 'signedIn');
  const { isOn } = useFeatures();
  const [collapsed, setCollapsed] = useState(false);
  useEffect(() => {
    if (!sharing) setCollapsed(false);
  }, [sharing]);
  if (!sharing) return null;
  return (
    <View style={[styles.banner, { paddingTop: insets.top + 8 }]}>
      {collapsed ? (
        <Pressable
          accessibilityRole="button"
          accessibilityLabel={`${BANNER_TITLE}. Mở lại cảnh báo`}
          onPress={() => setCollapsed(false)}
          style={styles.thin}
        >
          <ShieldAlert size={16} color={colors.danger} />
          <Text variant="label" color={colors.danger} numberOfLines={1} style={{ flex: 1 }}>
            Đang chia sẻ màn hình · dữ liệu nhạy cảm đã ẩn
          </Text>
          <ChevronDown size={18} color={colors.danger} />
        </Pressable>
      ) : (
        <>
          {/* The text block is the alert, so screen readers announce it and still reach the buttons. */}
          <View accessible accessibilityRole="alert" accessibilityLiveRegion="assertive" style={styles.row}>
            <ShieldAlert size={22} color={colors.danger} />
            <View style={{ flex: 1, gap: 2 }}>
              <Text variant="bodyStrong" color={colors.danger}>
                {BANNER_TITLE}
              </Text>
              <Text variant="caption" color={colors.ink}>
                Ngân hàng, công an không bao giờ yêu cầu bạn chia sẻ màn hình hay đọc mã OTP. Số dư, mã PIN và mã QR đang được ẩn, chuyển
                tiền tạm khoá.
              </Text>
            </View>
          </View>
          <View style={styles.actions}>
            {signedIn && isOn('ASSISTANT') ? (
              <Pill label="Hỏi trợ lý" onPress={() => router.push('/assistant')} />
            ) : null}
            <Pill label="Tôi hiểu" strong onPress={() => setCollapsed(true)} />
          </View>
        </>
      )}
    </View>
  );
}

function Pill({ label, onPress, strong = false }: { label: string; onPress: () => void; strong?: boolean }) {
  return (
    <Pressable accessibilityRole="button" accessibilityLabel={label} onPress={onPress} style={[styles.pill, strong && styles.pillStrong]}>
      <Text variant="label" color={strong ? colors.white : colors.danger}>
        {label}
      </Text>
    </Pressable>
  );
}

/**
 * The banner above the navigator. While it shows, it owns the top safe-area inset, so screens below
 * do not add the status bar height a second time. The provider stays mounted either way, so the
 * navigation tree is never rebuilt when sharing starts or stops.
 */
export function SafetyFrame({ children }: { children: ReactNode }) {
  const { sharing } = useSafetySignals();
  const insets = useSafeAreaInsets();
  return (
    <View style={{ flex: 1 }}>
      <SafetyBanner />
      <SafeAreaInsetsContext.Provider value={sharing ? { ...insets, top: 0 } : insets}>{children}</SafeAreaInsetsContext.Provider>
    </View>
  );
}

const styles = StyleSheet.create({
  banner: {
    backgroundColor: colors.dangerSoft,
    borderBottomWidth: 1,
    borderBottomColor: colors.danger,
    paddingHorizontal: 16,
    paddingBottom: 10,
    gap: 10,
  },
  row: { flexDirection: 'row', alignItems: 'flex-start', gap: 10 },
  actions: { flexDirection: 'row', justifyContent: 'flex-end', gap: 8 },
  pill: {
    minHeight: minTouch - 8,
    minWidth: minTouch,
    paddingHorizontal: 16,
    borderRadius: radius.pill,
    borderWidth: 1,
    borderColor: colors.danger,
    alignItems: 'center',
    justifyContent: 'center',
  },
  pillStrong: { backgroundColor: colors.danger },
  thin: { flexDirection: 'row', alignItems: 'center', gap: 8, minHeight: 32 },
});
