import { useMutation, useQueryClient } from '@tanstack/react-query';
import { router } from 'expo-router';
import {
  AtSign,
  PhoneCall,
  ChevronRight,
  CreditCard,
  FileText,
  LockKeyhole,
  RectangleEllipsis,
  ShieldCheck,
  ShieldQuestionMark,
  LogOut,
  Mail,
  Pencil,
  QrCode,
  Trash2,
  type LucideIcon,
} from 'lucide-react-native';
import { useState, type ReactNode } from 'react';

import { callObservationAvailable, requestCallPermission } from '@/features/behaviour/useCallObservation';
import { Alert, Pressable, StyleSheet, Switch, View } from 'react-native';

import { messageFor } from '@/api/messages';
import { SCAN_KEY, useChatScan } from '@/features/chat/ScanNotice';
import { fd, signOut } from '@/session/session';
import { useSession } from '@/session/store';
import { Avatar } from '@/ui/Avatar';
import { Button } from '@/ui/Button';
import { Card } from '@/ui/Card';
import { groupAccount } from '@/ui/format';
import { Screen } from '@/ui/Screen';
import { Text } from '@/ui/Text';
import { toast } from '@/ui/Toast';
import { colors, radius } from '@/ui/theme';

import { useMe } from '../wallet/queries';

function InfoRow({ Icon, label, value, right }: { Icon: LucideIcon; label: string; value: string; right?: ReactNode }) {
  return (
    <View style={styles.infoRow} accessible accessibilityLabel={`${label}: ${value}`}>
      <View style={styles.infoIcon}>
        <Icon size={18} color={colors.primary} />
      </View>
      <View style={{ flex: 1 }}>
        <Text variant="caption" color={colors.muted}>
          {label}
        </Text>
        <Text variant="bodyStrong" numberOfLines={1}>
          {value}
        </Text>
      </View>
      {right}
    </View>
  );
}

function ActionRow({ Icon, label, onPress, tone = colors.ink, busy }: { Icon: LucideIcon; label: string; onPress: () => void; tone?: string; busy?: boolean }) {
  return (
    <Pressable accessibilityRole="button" accessibilityLabel={label} accessibilityState={{ busy: !!busy }} disabled={busy} onPress={onPress} android_ripple={{ color: colors.primarySoft }} style={styles.actionRow}>
      <Icon size={20} color={tone} />
      <Text variant="bodyStrong" color={tone} style={{ flex: 1 }}>
        {label}
      </Text>
      <ChevronRight size={20} color={colors.subtle} />
    </Pressable>
  );
}

function Section({ title }: { title: string }) {
  return (
    <Text variant="label" color={colors.muted} style={styles.section} accessibilityRole="header">
      {title}
    </Text>
  );
}

/** P18: chat scanning switch (on by default; analysis needs both members on). */
function ScanRow() {
  const owner = useSession((state) => state.me?.id);
  const client = useQueryClient();
  const scan = useChatScan();
  const change = useMutation({
    mutationFn: async (enabled: boolean) => {
      await fd.chatScanNotice();
      return fd.setChatScan(enabled);
    },
    onSuccess: (settings) => client.setQueryData([SCAN_KEY, owner], settings),
    onError: (cause) => toast(messageFor(cause), 'danger'),
  });
  const on = scan.data ? scan.data.enabled && scan.data.noticeSeen : false;
  return (
    <View style={styles.actionRow}>
      <ShieldCheck size={20} color={colors.ink} />
      <View style={{ flex: 1 }}>
        <Text variant="bodyStrong">Quét tin nhắn lừa đảo</Text>
        <Text variant="caption" color={colors.muted}>Cảnh báo khi tin nhắn có dấu hiệu lừa đảo</Text>
      </View>
      <Switch
        accessibilityLabel="Quét tin nhắn lừa đảo"
        value={change.isPending ? !!change.variables : on}
        disabled={!scan.data || change.isPending}
        onValueChange={(value) => change.mutate(value)}
        trackColor={{ true: colors.primary, false: colors.border }}
        thumbColor={colors.white}
      />
    </View>
  );
}

export function ProfileScreen() {
  const { data: me, refetch, isRefetching } = useMe();
  const [signingOut, setSigningOut] = useState(false);
  const callSetup = async () => {
    const result = await requestCallPermission();
    if (result === 'granted') toast('Đã bật nhận biết cuộc gọi khi chuyển tiền');
    else if (result === 'denied') toast('Chưa có quyền. Bạn có thể bật lại trong Cài đặt của máy.', 'danger');
  };

  if (!me) return null;
  const handle = me.username ? `@${me.username}` : me.email;

  const confirmSignOut = () =>
    Alert.alert('Đăng xuất?', 'Máy này sẽ ngừng nhận thông báo của tài khoản.', [
      { text: 'Huỷ', style: 'cancel' },
      {
        text: 'Đăng xuất',
        style: 'destructive',
        onPress: () => {
          setSigningOut(true);
          void signOut().finally(() => setSigningOut(false));
        },
      },
    ]);

  return (
    <Screen title="Hồ sơ" refreshing={isRefetching} onRefresh={() => void refetch()}>
      <Card raised={2} style={styles.identity}>
        <View style={styles.identityRow}>
          <Avatar name={me.username ?? me.email} uri={me.avatarUrl} size={64} />
          <View style={{ flex: 1 }}>
            <Text variant="title" numberOfLines={1}>
              {handle}
            </Text>
            <Text variant="label" color={colors.muted} numberOfLines={1}>
              STK {groupAccount(me.accountNumber)}
            </Text>
          </View>
        </View>
        <Button
          title="Chỉnh sửa thông tin"
          kind="secondary"
          icon={<Pencil size={18} color={colors.ink} />}
          onPress={() => router.push('/profile-edit')}
          style={{ marginTop: 16 }}
        />
      </Card>

      <Section title="THÔNG TIN TÀI KHOẢN" />
      <Card raised={1} style={{ paddingVertical: 4 }}>
        <InfoRow Icon={CreditCard} label="Số tài khoản" value={groupAccount(me.accountNumber)} />
        <InfoRow Icon={AtSign} label="Username" value={me.username ? `@${me.username}` : 'Chưa đặt'} />
        <InfoRow
          Icon={Mail}
          label="Email"
          value={me.email}
          right={
            me.emailVerified ? (
              <View style={styles.badge}>
                <Text variant="caption" color={colors.success}>
                  Đã xác minh
                </Text>
              </View>
            ) : undefined
          }
        />
      </Card>

      <Section title="TIỆN ÍCH" />
      <Card raised={1} style={{ paddingVertical: 4 }}>
        <ActionRow Icon={QrCode} label="Mã QR của tôi" onPress={() => router.push('/my-qr')} />
        {callObservationAvailable() && <ActionRow Icon={PhoneCall} label="Nhận biết cuộc gọi" onPress={() => void callSetup()} />}
        <ScanRow />
      </Card>

      <Section title="BẢO MẬT & CHÍNH SÁCH" />
      <Card raised={1} style={{ paddingVertical: 4 }}>
        <ActionRow Icon={RectangleEllipsis} label="Đổi mã PIN" onPress={() => router.push('/pin-security')} />
        <ActionRow Icon={ShieldQuestionMark} label="Quên mã PIN" onPress={() => router.push({pathname:'/pin-security',params:{mode:'reset'}})} />
        {/* Google-only accounts have no password to change (rule 7). */}
        {me.hasPassword && <ActionRow Icon={LockKeyhole} label="Đổi mật khẩu" onPress={() => router.push('/change-password')} />}
        <ActionRow Icon={FileText} label="Chính sách & điều khoản" onPress={() => router.push('/policy')} />
      </Card>

      <Card raised={1} style={{ paddingVertical: 4, marginTop: 24 }}>
        <ActionRow Icon={Trash2} label="Xoá tài khoản" tone={colors.danger} onPress={() => router.push('/delete-account')} />
      </Card>
      <Button
        title="Đăng xuất"
        kind="danger"
        icon={<LogOut size={18} color={colors.danger} />}
        loading={signingOut}
        onPress={confirmSignOut}
        style={{ marginTop: 12 }}
      />
      <Text variant="caption" color={colors.subtle} center style={{ marginTop: 12 }}>
        Secure Shark 0.1.0
      </Text>
    </Screen>
  );
}

const styles = StyleSheet.create({
  identity: { marginTop: 4 },
  identityRow: { flexDirection: 'row', alignItems: 'center', gap: 14 },
  section: { marginTop: 22, marginBottom: 8, marginLeft: 4, letterSpacing: 0.6 },
  infoRow: { flexDirection: 'row', alignItems: 'center', gap: 12, paddingVertical: 10 },
  infoIcon: { width: 36, height: 36, borderRadius: 12, backgroundColor: colors.primarySoft, alignItems: 'center', justifyContent: 'center' },
  badge: { paddingHorizontal: 10, paddingVertical: 4, borderRadius: radius.pill, backgroundColor: colors.successSoft },
  actionRow: { flexDirection: 'row', alignItems: 'center', gap: 12, minHeight: 56 },
});
