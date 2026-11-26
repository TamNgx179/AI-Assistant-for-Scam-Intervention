import { zodResolver } from '@hookform/resolvers/zod';
import { Link } from 'expo-router';
import { Lock, Mail } from 'lucide-react-native';
import { useRef } from 'react';
import { Controller, useForm } from 'react-hook-form';
import { Pressable, StyleSheet, TextInput, View } from 'react-native';

import { useFeatures } from '@/features/flags/useFeatures';
import { fd, startSession } from '@/session/session';
import { useSession } from '@/session/store';
import { Button } from '@/ui/Button';
import { Notice } from '@/ui/States';
import { Text } from '@/ui/Text';
import { TextField } from '@/ui/TextField';
import { colors, minTouch } from '@/ui/theme';

import { AuthLayout, Divider, PrimaryAction, WhenKeyboardClosed } from './AuthLayout';
import { GoogleButton } from './GoogleButton';
import { applyServerErrors } from './serverErrors';
import { useAuthAction } from './useAuthAction';
import { loginSchema, type LoginForm } from './validation';

export function LoginScreen() {
  const { busy, error, setError, run, google } = useAuthAction();
  const withGoogle = useFeatures().isOn('GOOGLE_SIGN_IN');
  const notice = useSession((state) => state.notice);
  const passwordRef = useRef<TextInput>(null);
  const {
    control,
    handleSubmit,
    setError: setFieldError,
    formState,
  } = useForm<LoginForm>({
    resolver: zodResolver(loginSchema),
    defaultValues: { email: '', password: '' },
  });

  const submit = handleSubmit((values) =>
    run('form', async () => {
      // The notice ("password changed", "session expired") is shown until the next attempt.
      useSession.getState().set({ notice: null });
      try {
        await startSession(
          await fd.login({
            email: values.email.toLowerCase(),
            password: values.password,
          }),
        );
      } catch (cause) {
        setError(applyServerErrors(cause, setFieldError, ['email', 'password']));
      }
    }),
  );

  return (
    <AuthLayout title="Chào mừng trở lại" subtitle="Đăng nhập để quản lý ví và chuyển tiền an toàn.">
      {notice && <Notice tone="info" message={notice} />}
      {error && <Notice tone="danger" message={error} />}
      <Controller
        control={control}
        name="email"
        render={({ field }) => (
          <TextField
            label="Email"
            icon={Mail}
            placeholder="ban@example.com"
            keyboardType="email-address"
            autoCapitalize="none"
            autoComplete="email"
            textContentType="emailAddress"
            returnKeyType="next"
            onSubmitEditing={() => passwordRef.current?.focus()}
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
            ref={passwordRef}
            label="Mật khẩu"
            icon={Lock}
            password
            placeholder="Nhập mật khẩu"
            autoComplete="current-password"
            textContentType="password"
            returnKeyType="go"
            onSubmitEditing={submit}
            value={field.value}
            onChangeText={field.onChange}
            onBlur={field.onBlur}
            error={formState.errors.password?.message}
          />
        )}
      />
      <Link href="/forgot" asChild>
        <Pressable accessibilityRole="link" style={styles.forgot}>
          <Text variant="label" color={colors.primary}>
            Quên mật khẩu?
          </Text>
        </Pressable>
      </Link>
      <PrimaryAction>
        <Button title="Đăng nhập" onPress={submit} loading={busy === 'form'} disabled={busy === 'google'} />
      </PrimaryAction>
      <WhenKeyboardClosed>
        {withGoogle ? (
          <>
            <Divider label="Hoặc tiếp tục với" />
            <GoogleButton onPress={google} loading={busy === 'google'} disabled={busy === 'form'} />
          </>
        ) : null}
        <View style={styles.switchRow}>
          <Text variant="body" color={colors.muted}>
            Chưa có tài khoản?
          </Text>
          <Link href="/register" asChild>
            <Pressable accessibilityRole="link" style={styles.switchAction}>
              <Text variant="bodyStrong" color={colors.primary}>
                Đăng ký
              </Text>
            </Pressable>
          </Link>
        </View>
      </WhenKeyboardClosed>
    </AuthLayout>
  );
}

const styles = StyleSheet.create({
  forgot: {
    alignSelf: 'flex-end',
    minHeight: minTouch,
    justifyContent: 'center',
    marginTop: -6,
    marginBottom: 6,
  },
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
