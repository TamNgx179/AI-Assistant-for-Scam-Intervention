import { zodResolver } from '@hookform/resolvers/zod';
import { router } from 'expo-router';
import { AtSign, Lock, Mail, UserRound } from 'lucide-react-native';
import { useRef } from 'react';
import { Controller, useForm } from 'react-hook-form';
import { Pressable, StyleSheet, TextInput, View } from 'react-native';
import type { z } from 'zod';

import { fd, startSession } from '@/session/session';
import { Button } from '@/ui/Button';
import { Notice } from '@/ui/States';
import { Text } from '@/ui/Text';
import { TextField } from '@/ui/TextField';
import { colors, minTouch } from '@/ui/theme';

import { AuthLayout, Divider, PrimaryAction, WhenKeyboardClosed } from './AuthLayout';
import { GoogleButton } from './GoogleButton';
import { applyServerErrors } from './serverErrors';
import { useAuthAction } from './useAuthAction';
import { registerSchema } from './validation';

type Input = z.input<typeof registerSchema>;
type Output = z.output<typeof registerSchema>;
const FIELDS = ['displayName', 'email', 'username', 'password'] as const;

export function RegisterScreen() {
  const { busy, error, setError, run, google } = useAuthAction();
  const refs = {
    email: useRef<TextInput>(null),
    username: useRef<TextInput>(null),
    password: useRef<TextInput>(null),
  };
  const {
    control,
    handleSubmit,
    setError: setFieldError,
    formState,
  } = useForm<Input, unknown, Output>({
    resolver: zodResolver(registerSchema),
    defaultValues: { displayName: '', email: '', username: '', password: '' },
  });

  const submit = handleSubmit((values) =>
    run('form', async () => {
      try {
        await startSession(await fd.register({ ...values, email: values.email.toLowerCase() }));
      } catch (cause) {
        setError(applyServerErrors(cause, setFieldError, FIELDS));
      }
    }),
  );

  return (
    <AuthLayout title="Tạo tài khoản" subtitle="Mở ví Fraud Detection trong một phút." back>
      {error && <Notice tone="danger" message={error} />}
      <Controller
        control={control}
        name="displayName"
        render={({ field }) => (
          <TextField
            label="Tên hiển thị"
            icon={UserRound}
            placeholder="Nguyễn Văn A"
            autoComplete="name"
            textContentType="name"
            returnKeyType="next"
            onSubmitEditing={() => refs.email.current?.focus()}
            value={field.value}
            onChangeText={field.onChange}
            onBlur={field.onBlur}
            error={formState.errors.displayName?.message}
          />
        )}
      />
      <Controller
        control={control}
        name="email"
        render={({ field }) => (
          <TextField
            ref={refs.email}
            label="Email"
            icon={Mail}
            placeholder="ban@example.com"
            keyboardType="email-address"
            autoCapitalize="none"
            autoComplete="email"
            textContentType="emailAddress"
            returnKeyType="next"
            onSubmitEditing={() => refs.username.current?.focus()}
            value={field.value}
            onChangeText={field.onChange}
            onBlur={field.onBlur}
            error={formState.errors.email?.message}
          />
        )}
      />
      <Controller
        control={control}
        name="username"
        render={({ field }) => (
          <TextField
            ref={refs.username}
            label="Username"
            icon={AtSign}
            placeholder="vd: minh.tam"
            autoCapitalize="none"
            autoComplete="username-new"
            returnKeyType="next"
            hint="Người khác tìm và chuyển tiền cho bạn bằng tên này. Không đổi được."
            onSubmitEditing={() => refs.password.current?.focus()}
            value={field.value}
            onChangeText={field.onChange}
            onBlur={field.onBlur}
            error={formState.errors.username?.message}
          />
        )}
      />
      <Controller
        control={control}
        name="password"
        render={({ field }) => (
          <TextField
            ref={refs.password}
            label="Mật khẩu"
            icon={Lock}
            password
            placeholder="Ít nhất 8 ký tự, có chữ và số"
            autoComplete="new-password"
            textContentType="newPassword"
            returnKeyType="go"
            onSubmitEditing={submit}
            value={field.value}
            onChangeText={field.onChange}
            onBlur={field.onBlur}
            error={formState.errors.password?.message}
          />
        )}
      />
      <PrimaryAction>
        <Button title="Tạo tài khoản" onPress={submit} loading={busy === 'form'} disabled={busy === 'google'} style={{ marginTop: 4 }} />
      </PrimaryAction>
      <WhenKeyboardClosed>
        <Divider label="Hoặc tiếp tục với" />
        <GoogleButton onPress={google} loading={busy === 'google'} disabled={busy === 'form'} />
        <View style={styles.switchRow}>
          <Text variant="body" color={colors.muted}>
            Đã có tài khoản?
          </Text>
          <Pressable
            accessibilityRole="link"
            style={styles.switchAction}
            onPress={() => (router.canGoBack() ? router.back() : router.replace('/login'))}
          >
            <Text variant="bodyStrong" color={colors.primary}>
              Đăng nhập
            </Text>
          </Pressable>
        </View>
      </WhenKeyboardClosed>
    </AuthLayout>
  );
}

const styles = StyleSheet.create({
  switchRow: {
    flexDirection: 'row',
    justifyContent: 'center',
    alignItems: 'center',
    marginTop: 16,
    gap: 2,
  },
  switchAction: {
    minHeight: minTouch,
    justifyContent: 'center',
    paddingHorizontal: 6,
  },
});
