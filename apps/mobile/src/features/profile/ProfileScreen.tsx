import { useMutation } from '@tanstack/react-query';
import { router } from 'expo-router';
import {
  AtSign,
  BellRing,
  ChevronRight,
  CreditCard,
  FileText,
  KeyRound,
  LogOut,
  Mail,
  Pencil,
  QrCode,
  ShieldCheck,
  Trash2,
  type LucideIcon,
} from 'lucide-react-native';
import { useState, type ReactNode } from 'react';
import { Alert, Pressable, StyleSheet, View } from 'react-native';

import { messageFor } from '@/api/messages';
import { fd, signOut } from '@/session/session';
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

export function ProfileScreen() {
  const { data: me, refetch, isRefetching } = useMe();
  const [signingOut, setSigningOut] = useState(false);
  const testPush = useMutation({
    mutationFn: fd.sendTestPush,
    onSuccess: () => toast('Đã gửi. Thông báo sẽ hiện trong vài giây.'),
    onError: (cause) => toast(messageFor(cause), 'danger'),
  });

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
        <InfoRow Icon={ShieldCheck} label="Đăng nhập" value={[me.hasPassword ? 'Mật khẩu' : null, me.googleLinked ? 'Google' : null].filter(Boolean).join(' · ')} />
      </Card>

      <Section title="TIỆN ÍCH" />
      <Card raised={1} style={{ paddingVertical: 4 }}>
        <ActionRow Icon={QrCode} label="Mã QR của tôi" onPress={() => router.push('/my-qr')} />
        <ActionRow Icon={BellRing} label="Gửi thông báo thử" busy={testPush.isPending} onPress={() => testPush.mutate()} />
      </Card>

      <Section title="BẢO MẬT & CHÍNH SÁCH" />
      <Card raised={1} style={{ paddingVertical: 4 }}>
        {/* Google-only accounts have no password to change (rule 7). */}
        {me.hasPassword && <ActionRow Icon={KeyRound} label="Đổi mật khẩu" onPress={() => router.push('/change-password')} />}
        <ActionRow Icon={FileText} label="Chính sách & điều khoản" onPress={() => router.push('/policy')} />
      </Card>

      <Button
        title="Đăng xuất"
        kind="danger"
        icon={<LogOut size={18} color={colors.danger} />}
        loading={signingOut}
        onPress={confirmSignOut}
        style={{ marginTop: 24 }}
      />
      <Card raised={1} style={{ paddingVertical: 4, marginTop: 12 }}>
        <ActionRow Icon={Trash2} label="Xoá tài khoản" tone={colors.danger} onPress={() => router.push('/delete-account')} />
      </Card>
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
