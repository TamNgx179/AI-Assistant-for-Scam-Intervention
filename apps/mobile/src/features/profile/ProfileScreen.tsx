import { zodResolver } from '@hookform/resolvers/zod';
import { useMutation } from '@tanstack/react-query';
import { router } from 'expo-router';
import { AtSign, BellRing, ChevronRight, CreditCard, LogOut, Mail, Pencil, QrCode, ShieldCheck, UserRound, type LucideIcon } from 'lucide-react-native';
import { useState, type ReactNode } from 'react';
import { Controller, useForm } from 'react-hook-form';
import { Alert, Pressable, StyleSheet, View } from 'react-native';
import type { z } from 'zod';

import { messageFor } from '@/api/messages';
import { applyServerErrors } from '@/features/auth/serverErrors';
import { profileSchema } from '@/features/auth/validation';
import { fd, signOut } from '@/session/session';
import { Avatar } from '@/ui/Avatar';
import { Button } from '@/ui/Button';
import { Card } from '@/ui/Card';
import { groupAccount } from '@/ui/format';
import { Screen } from '@/ui/Screen';
import { Notice } from '@/ui/States';
import { Text } from '@/ui/Text';
import { TextField } from '@/ui/TextField';
import { toast } from '@/ui/Toast';
import { colors, minTouch, radius } from '@/ui/theme';

import { useMe, useUpdateName } from '../wallet/queries';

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

function NameEditor({ current, onDone }: { current: string; onDone: () => void }) {
  const update = useUpdateName();
  const [error, setError] = useState<string | null>(null);
  const form = useForm<z.input<typeof profileSchema>, unknown, z.output<typeof profileSchema>>({
    resolver: zodResolver(profileSchema),
    defaultValues: { displayName: current },
  });
  const save = form.handleSubmit((values) =>
    update.mutate(values.displayName, {
      onSuccess: () => {
        toast('Đã cập nhật tên hiển thị');
        onDone();
      },
      onError: (cause) => setError(applyServerErrors(cause, form.setError, ['displayName'])),
    }),
  );
  return (
    <View style={{ marginTop: 16 }}>
      {error && <Notice tone="danger" message={error} />}
      <Controller
        control={form.control}
        name="displayName"
        render={({ field }) => (
          <TextField
            label="Tên hiển thị"
            icon={UserRound}
            autoFocus
            returnKeyType="done"
            onSubmitEditing={save}
            value={field.value}
            onChangeText={field.onChange}
            onBlur={field.onBlur}
            error={form.formState.errors.displayName?.message}
          />
        )}
      />
      <View style={{ flexDirection: 'row', gap: 12 }}>
        <Button title="Huỷ" kind="secondary" onPress={onDone} style={{ flex: 1 }} />
        <Button title="Lưu" onPress={save} loading={update.isPending} style={{ flex: 1 }} />
      </View>
    </View>
  );
}

export function ProfileScreen() {
  const { data: me, refetch, isRefetching } = useMe();
  const [editing, setEditing] = useState(false);
  const [signingOut, setSigningOut] = useState(false);
  const testPush = useMutation({
    mutationFn: fd.sendTestPush,
    onSuccess: () => toast('Đã gửi. Thông báo sẽ hiện trong vài giây.'),
    onError: (cause) => toast(messageFor(cause), 'danger'),
  });

  if (!me) return null;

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
          <Avatar name={me.displayName} size={64} />
          <View style={{ flex: 1 }}>
            <Text variant="title" numberOfLines={2}>
              {me.displayName}
            </Text>
            {me.username && (
              <Text variant="body" color={colors.muted}>
                @{me.username}
              </Text>
            )}
          </View>
          {!editing && (
            <Pressable accessibilityRole="button" accessibilityLabel="Đổi tên hiển thị" onPress={() => setEditing(true)} style={styles.edit}>
              <Pencil size={20} color={colors.primary} />
            </Pressable>
          )}
        </View>
        {editing && <NameEditor current={me.displayName} onDone={() => setEditing(false)} />}
      </Card>

      <Text variant="label" color={colors.muted} style={styles.section}>
        THÔNG TIN TÀI KHOẢN
      </Text>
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

      <Text variant="label" color={colors.muted} style={styles.section}>
        TIỆN ÍCH
      </Text>
      <Card raised={1} style={{ paddingVertical: 4 }}>
        <ActionRow Icon={QrCode} label="Mã QR của tôi" onPress={() => router.push('/my-qr')} />
        <ActionRow Icon={BellRing} label="Gửi thông báo thử" busy={testPush.isPending} onPress={() => testPush.mutate()} />
      </Card>

      <Button
        title="Đăng xuất"
        kind="danger"
        icon={<LogOut size={18} color={colors.danger} />}
        loading={signingOut}
        onPress={confirmSignOut}
        style={{ marginTop: 24 }}
      />
      <Text variant="caption" color={colors.subtle} center style={{ marginTop: 12 }}>
        Fraud Detection 0.1.0
      </Text>
    </Screen>
  );
}

const styles = StyleSheet.create({
  identity: { marginTop: 4 },
  identityRow: { flexDirection: 'row', alignItems: 'center', gap: 14 },
  edit: { width: minTouch, height: minTouch, borderRadius: minTouch / 2, backgroundColor: colors.primarySoft, alignItems: 'center', justifyContent: 'center' },
  section: { marginTop: 22, marginBottom: 8, marginLeft: 4, letterSpacing: 0.6 },
  infoRow: { flexDirection: 'row', alignItems: 'center', gap: 12, paddingVertical: 10 },
  infoIcon: { width: 36, height: 36, borderRadius: 12, backgroundColor: colors.primarySoft, alignItems: 'center', justifyContent: 'center' },
  badge: { paddingHorizontal: 10, paddingVertical: 4, borderRadius: radius.pill, backgroundColor: colors.successSoft },
  actionRow: { flexDirection: 'row', alignItems: 'center', gap: 12, minHeight: 56 },
});
