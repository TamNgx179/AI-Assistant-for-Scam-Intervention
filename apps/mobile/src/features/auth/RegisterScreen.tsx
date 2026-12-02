import { zodResolver } from '@hookform/resolvers/zod';
import { router } from 'expo-router';
import { Lock, LockKeyhole, Mail } from 'lucide-react-native';
import { useRef } from 'react';
import { Controller, useForm } from 'react-hook-form';
import { Pressable, StyleSheet, TextInput, View, type TextInputInstance } from 'react-native';
import type { z } from 'zod';

import { messageForCode } from '@/api/messages';
import { useFeatures } from '@/features/flags/useFeatures';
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
import { UsernameField, useUsernameCheck } from './UsernameField';
import { registerSchema } from './validation';

type Input = z.input<typeof registerSchema>;
type Output = z.output<typeof registerSchema>;
const FIELDS = ['username', 'email', 'password'] as const;

export function RegisterScreen() {
  const { busy, error, setError, run, google } = useAuthAction();
  const features = useFeatures();
  const open = features.isOn('REGISTRATION');
  const withGoogle = features.isOn('GOOGLE_SIGN_IN');
  const refs = {
    email: useRef<TextInputInstance>(null),
    password: useRef<TextInputInstance>(null),
    confirm: useRef<TextInputInstance>(null),
  };
  const {
    control,
    handleSubmit,
    setError: setFieldError,
    formState,
    watch,
  } = useForm<Input, unknown, Output>({
    resolver: zodResolver(registerSchema),
    defaultValues: { username: '', email: '', password: '', confirm: '' },
  });
  const check = useUsernameCheck(watch('username'));

  const submit = handleSubmit((values) => {
    if (check === 'taken') {
      setFieldError('username', { message: messageForCode('USERNAME_TAKEN') });
      return;
    }
    return run('form', async () => {
      try {
        await startSession(
          await fd.register({ username: values.username, email: values.email.toLowerCase(), password: values.password }),
        );
      } catch (cause) {
        setError(applyServerErrors(cause, setFieldError, FIELDS));
      }
    });
  });

  return (
    <AuthLayout title="Tạo tài khoản" subtitle="Mở ví Secure Shark trong một phút." back>
      {error && <Notice tone="danger" message={error} />}
      {open ? (
        <>
          <Controller
            control={control}
            name="username"
            render={({ field }) => (
              <UsernameField
                check={check}
                returnKeyType="next"
                onSubmitEditing={() => refs.email.current?.focus()}
                value={field.value}
                onChangeText={field.onChange}
                onBlur={field.onBlur}
                error={formState.errors.username?.message}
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
                onSubmitEditing={() => refs.password.current?.focus()}
                value={field.value}
                onChangeText={field.onChange}
                onBlur={field.onBlur}
                error={formState.errors.email?.message}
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
                returnKeyType="next"
                onSubmitEditing={() => refs.confirm.current?.focus()}
                value={field.value}
                onChangeText={field.onChange}
                onBlur={field.onBlur}
                error={formState.errors.password?.message}
              />
            )}
          />
          <Controller
            control={control}
            name="confirm"
            render={({ field }) => (
              <TextField
                ref={refs.confirm}
                label="Nhập lại mật khẩu"
                icon={LockKeyhole}
                password
                placeholder="Nhập lại mật khẩu ở trên"
                autoComplete="new-password"
                textContentType="newPassword"
                returnKeyType="go"
                onSubmitEditing={() => void submit()}
                value={field.value}
                onChangeText={field.onChange}
                onBlur={field.onBlur}
                error={formState.errors.confirm?.message}
              />
            )}
          />
          <PrimaryAction>
            <Button title="Tạo tài khoản" onPress={submit} loading={busy === 'form'} disabled={busy === 'google'} style={{ marginTop: 4 }} />
          </PrimaryAction>
        </>
      ) : (
        <Notice tone="info" message="Secure Shark đang tạm dừng đăng ký tài khoản mới. Bạn quay lại sau nhé." />
      )}
      <WhenKeyboardClosed>
        {open ? (
          <>
            <View style={styles.policyRow}>
              <Text variant="caption" color={colors.muted} center>
                Khi tạo tài khoản, bạn đồng ý với{' '}
              </Text>
              <Pressable accessibilityRole="link" onPress={() => router.push('/policy')} hitSlop={8}>
                <Text variant="caption" color={colors.primary} style={styles.policyLink}>
                  Chính sách & điều khoản
                </Text>
              </Pressable>
            </View>
          </>
        ) : null}
        {open && withGoogle ? (
          <>
            <Divider label="Hoặc tiếp tục với" />
            <GoogleButton onPress={google} loading={busy === 'google'} disabled={busy === 'form'} />
          </>
        ) : null}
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
  policyRow: { flexDirection: 'row', flexWrap: 'wrap', justifyContent: 'center', alignItems: 'center', marginTop: 12 },
  policyLink: { fontFamily: 'BeVietnamPro_600SemiBold', textDecorationLine: 'underline' },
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
