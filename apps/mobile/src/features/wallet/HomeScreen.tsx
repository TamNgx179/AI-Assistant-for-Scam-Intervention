import * as Clipboard from 'expo-clipboard';
import * as Haptics from 'expo-haptics';
import { LinearGradient } from 'expo-linear-gradient';
import { router } from 'expo-router';
import { Copy, Eye, EyeOff, QrCode, ScanLine, Send, ShieldCheck, UsersRound, type LucideIcon } from 'lucide-react-native';
import { useState } from 'react';
import { Pressable, RefreshControl, ScrollView, StyleSheet, View } from 'react-native';
import Animated from 'react-native-reanimated';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

import { messageFor } from '@/api/messages';
import { Avatar } from '@/ui/Avatar';
import { Card } from '@/ui/Card';
import { formatMoney, greeting, groupAccount } from '@/ui/format';
import { enter } from '@/ui/motion';
import { PressScale } from '@/ui/Pressable';
import { ErrorState, Skeleton } from '@/ui/States';
import { Text } from '@/ui/Text';
import { toast } from '@/ui/Toast';
import { colors, heroGradient, minTouch, radius } from '@/ui/theme';

import { useMe } from './queries';

interface Action {
  label: string;
  Icon: LucideIcon;
  bg: string;
  fg: string;
  onPress: () => void;
}

const ACTIONS: Action[] = [
  { label: 'Chuyển tiền', Icon: Send, bg: colors.primarySoft, fg: colors.primary, onPress: () => router.push('/find') },
  { label: 'Quét QR', Icon: ScanLine, bg: colors.accentSoft, fg: colors.accentInk, onPress: () => router.push('/scan') },
  { label: 'Mã QR của tôi', Icon: QrCode, bg: colors.violetSoft, fg: colors.violet, onPress: () => router.push('/my-qr') },
  { label: 'Danh bạ', Icon: UsersRound, bg: colors.tealSoft, fg: colors.teal, onPress: () => router.push('/payees') },
];

/** Wallet home, MoMo-like: blue header with the balance, quick actions, then what protects the user. */
export function HomeScreen() {
  const insets = useSafeAreaInsets();
  const { data: me, isPending, isError, error, refetch, isRefetching } = useMe();
  const [showBalance, setShowBalance] = useState(false);

  const copyAccount = async () => {
    if (!me) return;
    await Clipboard.setStringAsync(me.accountNumber);
    void Haptics.selectionAsync().catch(() => undefined);
    toast('Đã sao chép số tài khoản');
  };

  return (
    <ScrollView
      style={{ flex: 1, backgroundColor: colors.background }}
      contentContainerStyle={{ paddingBottom: 32 }}
      refreshControl={<RefreshControl refreshing={isRefetching} onRefresh={() => void refetch()} tintColor={colors.white} colors={[colors.primary]} />}
    >
      <LinearGradient colors={heroGradient} start={{ x: 0, y: 0 }} end={{ x: 1, y: 1 }} style={[styles.header, { paddingTop: insets.top + 12 }]}>
        <View style={styles.topRow}>
          <View style={{ flex: 1 }}>
            <Text variant="label" color="rgba(255,255,255,0.8)">
              {greeting()}
            </Text>
            {me ? (
              <Text variant="heading" color={colors.white} numberOfLines={1}>
                {me.displayName}
              </Text>
            ) : (
              <Skeleton width={140} height={20} style={{ marginTop: 4, backgroundColor: 'rgba(255,255,255,0.25)' }} />
            )}
          </View>
          {me && (
            <Pressable accessibilityRole="button" accessibilityLabel="Mở hồ sơ" onPress={() => router.push('/profile')} style={styles.avatarButton}>
              <Avatar name={me.displayName} size={42} />
            </Pressable>
          )}
        </View>

        <Animated.View entering={enter(0)} style={styles.balanceCard}>
          <View style={styles.balanceRow}>
            <Text variant="label" color="rgba(255,255,255,0.85)">
              Số dư ví
            </Text>
            <Pressable
              accessibilityRole="button"
              accessibilityLabel={showBalance ? 'Ẩn số dư' : 'Hiện số dư'}
              onPress={() => setShowBalance((value) => !value)}
              style={styles.eye}
            >
              {showBalance ? <EyeOff size={20} color={colors.white} /> : <Eye size={20} color={colors.white} />}
            </Pressable>
          </View>
          {me ? (
            <Text variant="money" color={colors.white} accessibilityLabel={showBalance ? `Số dư ${formatMoney(me.balanceMinor)}` : 'Số dư đang ẩn'}>
              {showBalance ? formatMoney(me.balanceMinor) : '••••••• ₫'}
            </Text>
          ) : (
            <Skeleton width={200} height={36} style={{ backgroundColor: 'rgba(255,255,255,0.25)' }} />
          )}
          {me && (
            <Pressable accessibilityRole="button" accessibilityLabel={`Sao chép số tài khoản ${me.accountNumber}`} onPress={() => void copyAccount()} style={styles.accountChip}>
              <Text variant="label" color={colors.white}>
                STK {groupAccount(me.accountNumber)}
              </Text>
              <Copy size={14} color={colors.white} />
            </Pressable>
          )}
        </Animated.View>
      </LinearGradient>

      <View style={styles.body}>
        {isError && !me ? (
          <ErrorState message={messageFor(error)} onRetry={() => void refetch()} />
        ) : (
          <>
            <Animated.View entering={enter(1)}>
              <Card raised={2} style={styles.actions}>
                {ACTIONS.map((action) => (
                  <PressScale key={action.label} accessibilityRole="button" accessibilityLabel={action.label} onPress={action.onPress} style={styles.action}>
                    <View style={[styles.actionIcon, { backgroundColor: action.bg }]}>
                      <action.Icon size={24} color={action.fg} />
                    </View>
                    <Text variant="caption" center color={colors.ink} style={{ fontFamily: 'BeVietnamPro_500Medium' }}>
                      {action.label}
                    </Text>
                  </PressScale>
                ))}
              </Card>
            </Animated.View>

            <Animated.View entering={enter(2)}>
              <View style={styles.shieldCard}>
                <View style={styles.shieldIcon}>
                  <ShieldCheck size={26} color={colors.white} />
                </View>
                <View style={{ flex: 1 }}>
                  <Text variant="bodyStrong" color={colors.white}>
                    AI bảo vệ mọi lần chuyển tiền
                  </Text>
                  <Text variant="caption" color="rgba(255,255,255,0.9)" style={{ marginTop: 2 }}>
                    Nếu có dấu hiệu bạn đang bị dụ dỗ hay ép chuyển tiền, lệnh sẽ được giữ lại và trợ lý AI hỏi vài câu trước khi tiền đi.
                  </Text>
                </View>
              </View>
            </Animated.View>

            <Animated.View entering={enter(3)}>
              <Text variant="heading" style={{ marginTop: 24, marginBottom: 10 }}>
                Mẹo an toàn
              </Text>
              {[
                ['Không chia sẻ mã OTP', 'Ngân hàng, công an hay nhân viên Fraud Detection không bao giờ hỏi mã OTP của bạn.'],
                ['Kiểm tra người nhận', 'Xem kỹ tên và username trước khi chuyển. Người lạ hối thúc chuyển gấp là dấu hiệu lừa đảo.'],
              ].map(([title, text]) => (
                <Card key={title} raised={1} style={styles.tip}>
                  <Text variant="bodyStrong">{title}</Text>
                  <Text variant="label" color={colors.muted} style={{ marginTop: 4 }}>
                    {text}
                  </Text>
                </Card>
              ))}
            </Animated.View>
          </>
        )}
        {isPending && !me && <Skeleton height={110} style={{ borderRadius: radius.lg }} />}
      </View>
    </ScrollView>
  );
}

const styles = StyleSheet.create({
  header: { paddingHorizontal: 20, paddingBottom: 64, borderBottomLeftRadius: 28, borderBottomRightRadius: 28 },
  topRow: { flexDirection: 'row', alignItems: 'center', gap: 12 },
  avatarButton: { width: minTouch, height: minTouch, alignItems: 'center', justifyContent: 'center' },
  balanceCard: {
    marginTop: 20,
    padding: 18,
    borderRadius: radius.lg,
    backgroundColor: 'rgba(255,255,255,0.14)',
    borderWidth: 1,
    borderColor: 'rgba(255,255,255,0.22)',
  },
  balanceRow: { flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between' },
  eye: { width: minTouch, height: 36, alignItems: 'flex-end', justifyContent: 'center' },
  accountChip: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 6,
    alignSelf: 'flex-start',
    marginTop: 12,
    minHeight: 36,
    paddingHorizontal: 12,
    borderRadius: radius.pill,
    backgroundColor: 'rgba(255,255,255,0.18)',
  },
  body: { paddingHorizontal: 20, marginTop: -44 },
  actions: { flexDirection: 'row', justifyContent: 'space-between', paddingVertical: 18, paddingHorizontal: 8 },
  action: { flex: 1, alignItems: 'center', gap: 8, minHeight: 76 },
  actionIcon: { width: 52, height: 52, borderRadius: 18, alignItems: 'center', justifyContent: 'center' },
  shieldCard: {
    flexDirection: 'row',
    gap: 14,
    alignItems: 'center',
    marginTop: 16,
    padding: 16,
    borderRadius: radius.lg,
    backgroundColor: colors.primaryDark,
  },
  shieldIcon: { width: 48, height: 48, borderRadius: 16, backgroundColor: 'rgba(255,255,255,0.16)', alignItems: 'center', justifyContent: 'center' },
  tip: { marginBottom: 10 },
});
