import { zodResolver } from '@hookform/resolvers/zod';
import { router } from 'expo-router';
import { KeyRound, Lock, LockKeyhole } from 'lucide-react-native';
import { useRef, useState } from 'react';
import { Controller, useForm } from 'react-hook-form';
import type { TextInputInstance } from 'react-native';
import type { z } from 'zod';

import { applyServerErrors } from '@/features/auth/serverErrors';
import { changePasswordSchema } from '@/features/auth/validation';
import { fd, startSession } from '@/session/session';
import { Button } from '@/ui/Button';
import { Screen } from '@/ui/Screen';
import { Notice } from '@/ui/States';
import { Text } from '@/ui/Text';
import { TextField } from '@/ui/TextField';
import { toast } from '@/ui/Toast';
import { colors } from '@/ui/theme';

import { useMe } from '../wallet/queries';

type Input = z.input<typeof changePasswordSchema>;
type Output = z.output<typeof changePasswordSchema>;

/** Change the password with the current one. Other phones are signed out; this one keeps a new session. */
export function ChangePasswordScreen() {
  const { data: me } = useMe();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const next = useRef<TextInputInstance>(null);
  const confirm = useRef<TextInputInstance>(null);
  const form = useForm<Input, unknown, Output>({
    resolver: zodResolver(changePasswordSchema),
    defaultValues: { current: '', password: '', confirm: '' },
  });

  const submit = form.handleSubmit(async (values) => {
    setBusy(true);
    setError(null);
    try {
      await startSession(await fd.changePassword({ currentPassword: values.current, newPassword: values.password }));
      toast('Đã đổi mật khẩu. Các máy khác đã được đăng xuất.');
      router.back();
    } catch (cause) {
      setError(applyServerErrors(cause, form.setError, ['current', 'password']));
    } finally {
      setBusy(false);
    }
  });

  if (me && !me.hasPassword) {
    return (
      <Screen title="Đổi mật khẩu" back>
        <Notice tone="info" message="Tài khoản này đăng nhập bằng Google nên không có mật khẩu để đổi." />
      </Screen>
    );
  }

  return (
    <Screen title="Đổi mật khẩu" back>
      <Text variant="body" color={colors.muted} style={{ marginBottom: 16 }}>
        Sau khi đổi, các máy khác đang đăng nhập tài khoản này sẽ bị đăng xuất.
      </Text>
      {error && <Notice tone="danger" message={error} />}
      <Controller
        control={form.control}
        name="current"
        render={({ field }) => (
          <TextField
            label="Mật khẩu hiện tại"
            icon={KeyRound}
            password
            autoComplete="current-password"
            textContentType="password"
            returnKeyType="next"
            onSubmitEditing={() => next.current?.focus()}
            value={field.value}
            onChangeText={field.onChange}
            onBlur={field.onBlur}
            error={form.formState.errors.current?.message}
          />
        )}
      />
      <Controller
        control={form.control}
        name="password"
        render={({ field }) => (
          <TextField
            ref={next}
            label="Mật khẩu mới"
            icon={Lock}
            password
            placeholder="Ít nhất 8 ký tự, có chữ và số"
            autoComplete="new-password"
            textContentType="newPassword"
            returnKeyType="next"
            onSubmitEditing={() => confirm.current?.focus()}
            value={field.value}
            onChangeText={field.onChange}
            onBlur={field.onBlur}
            error={form.formState.errors.password?.message}
          />
        )}
      />
      <Controller
        control={form.control}
        name="confirm"
        render={({ field }) => (
          <TextField
            ref={confirm}
            label="Nhập lại mật khẩu mới"
            icon={LockKeyhole}
            password
            autoComplete="new-password"
            textContentType="newPassword"
            returnKeyType="go"
            onSubmitEditing={() => void submit()}
            value={field.value}
            onChangeText={field.onChange}
            onBlur={field.onBlur}
            error={form.formState.errors.confirm?.message}
          />
        )}
      />
      <Button title="Đổi mật khẩu" onPress={submit} loading={busy} style={{ marginTop: 4 }} />
    </Screen>
  );
}
