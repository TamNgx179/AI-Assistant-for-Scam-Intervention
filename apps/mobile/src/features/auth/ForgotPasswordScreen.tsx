import { zodResolver } from '@hookform/resolvers/zod';
import { router } from 'expo-router';
import { Lock, Mail } from 'lucide-react-native';
import { useCallback, useEffect, useRef, useState } from 'react';
import { Controller, useForm } from 'react-hook-form';
import { BackHandler, Pressable, StyleSheet, TextInput, View, type TextInputInstance } from 'react-native';
import type { z } from 'zod';

import { ApiError } from '@/api/errors';
import { messageFor, messageForCode } from '@/api/messages';
import { fd } from '@/session/session';
import { useSession } from '@/session/store';
import { Button } from '@/ui/Button';
import { OtpInput } from '@/ui/OtpInput';
import { Notice } from '@/ui/States';
import { Text } from '@/ui/Text';
import { TextField } from '@/ui/TextField';
import { colors, minTouch } from '@/ui/theme';

import { AuthLayout, PrimaryAction } from './AuthLayout';
import { applyServerErrors } from './serverErrors';
import { newPasswordSchema, otpEmailSchema } from './validation';
import { useSecureWindow } from '@/features/safety/SafetySignals';

const RESEND_SECONDS = 60;
const CODE_LENGTH = 6;

type Step = 'email' | 'code' | 'password';

function useCountdown() {
  const [left, setLeft] = useState(0);
  useEffect(() => {
    if (left <= 0) return;
    const timer = setTimeout(() => setLeft((value) => value - 1), 1000);
    return () => clearTimeout(timer);
  }, [left]);
  return [left, () => setLeft(RESEND_SECONDS)] as const;
}

/**
 * Three steps, the usual banking-app order: the email (always answered the same way), then the
 * 6-digit code checked with the server right away, and only then the new password.
 */
export function ForgotPasswordScreen() {
  useSecureWindow(); // P28a rule 68: FLAG_SECURE where sharing cannot be detected
  const [step, setStep] = useState<Step>('email');
  const [email, setEmail] = useState('');
  const [code, setCode] = useState('');
  const [codeError, setCodeError] = useState<string | undefined>();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [cooldown, startCooldown] = useCountdown();
  const confirmRef = useRef<TextInputInstance>(null);

  const emailForm = useForm<z.input<typeof otpEmailSchema>, unknown, z.output<typeof otpEmailSchema>>({
    resolver: zodResolver(otpEmailSchema),
    defaultValues: { email: '' },
  });
  const passwordForm = useForm<z.input<typeof newPasswordSchema>, unknown, z.output<typeof newPasswordSchema>>({
    resolver: zodResolver(newPasswordSchema),
    defaultValues: { password: '', confirm: '' },
  });

  const goTo = useCallback((next: Step) => {
    setError(null);
    setStep(next);
  }, []);

  // Android back walks back through the steps before leaving the screen.
  useEffect(() => {
    if (step === 'email') return;
    const sub = BackHandler.addEventListener('hardwareBackPress', () => {
      goTo(step === 'password' ? 'code' : 'email');
      return true;
    });
    return () => sub.remove();
  }, [step, goTo]);

  async function sendCode(target: string) {
    setBusy(true);
    setError(null);
    try {
      await fd.requestOtp(target);
      setEmail(target);
      setCode('');
      setCodeError(undefined);
      startCooldown();
      goTo('code');
    } catch (cause) {
      setError(messageFor(cause));
    } finally {
      setBusy(false);
    }
  }

  async function checkCode(value: string) {
    if (value.length !== CODE_LENGTH) {
      setCodeError(`Nhập đủ ${CODE_LENGTH} chữ số.`);
      return;
    }
    setBusy(true);
    setError(null);
    setCodeError(undefined);
    try {
      await fd.verifyOtp({ email, otp: value });
      goTo('password');
    } catch (cause) {
      if (cause instanceof ApiError && cause.code === 'OTP_INVALID') setCodeError(messageForCode('OTP_INVALID'));
      else setError(messageFor(cause));
    } finally {
      setBusy(false);
    }
  }

  const submitEmail = emailForm.handleSubmit((values) => sendCode(values.email.toLowerCase()));

  const submitPassword = passwordForm.handleSubmit(async (values) => {
    setBusy(true);
    setError(null);
    try {
      await fd.resetPassword({ email, otp: code, newPassword: values.password });
      useSession.getState().set({ notice: 'Đã đổi mật khẩu. Hãy đăng nhập bằng mật khẩu mới.' });
      if (router.canGoBack()) router.back();
      else router.replace('/login');
    } catch (cause) {
      if (cause instanceof ApiError && cause.code === 'OTP_INVALID') {
        // The code expired or was used up while the user typed the password: ask for it again.
        setCode('');
        setCodeError('Mã đã hết hạn hoặc không còn dùng được. Hãy gửi lại mã mới.');
        goTo('code');
        return;
      }
      setError(applyServerErrors(cause, passwordForm.setError, ['password']));
    } finally {
      setBusy(false);
    }
  });

  if (step === 'email') {
    return (
      // Keys: each step mounts its own inputs, so a field never stays bound to the previous step's form.
      <AuthLayout
        key="email-step"
        title="Quên mật khẩu"
        subtitle="Nhập email đã đăng ký, chúng tôi sẽ gửi mã 6 số để đặt lại mật khẩu."
        back
      >
        {error && <Notice tone="danger" message={error} />}
        <Controller
          control={emailForm.control}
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
              returnKeyType="send"
              onSubmitEditing={() => void submitEmail()}
              value={field.value}
              onChangeText={field.onChange}
              onBlur={field.onBlur}
              error={emailForm.formState.errors.email?.message}
            />
          )}
        />
        <PrimaryAction>
          <Button title="Gửi mã" onPress={submitEmail} loading={busy} />
        </PrimaryAction>
      </AuthLayout>
    );
  }

  if (step === 'code') {
    return (
      <AuthLayout
        key="code-step"
        title="Nhập mã xác minh"
        subtitle={`Nếu ${email} đã đăng ký, mã 6 số vừa được gửi tới hộp thư (kiểm tra cả mục Spam). Mã dùng được 10 phút.`}
        onBack={() => goTo('email')}
      >
        {error && <Notice tone="danger" message={error} />}
        <OtpInput
          value={code}
          onChange={(value) => {
            // Ignored while checking, but the input stays editable: disabling it would close the
            // keyboard, and after a wrong code the user should be able to retype straight away.
            if (busy) return;
            setCode(value);
            if (codeError) setCodeError(undefined);
          }}
          onComplete={(value) => {
            if (!busy) void checkCode(value);
          }}
          error={codeError}
          autoFocus
        />
        <PrimaryAction>
          <Button title="Xác nhận mã" onPress={() => void checkCode(code)} loading={busy} disabled={code.length !== CODE_LENGTH} />
        </PrimaryAction>
        <View style={styles.resendRow}>
          <Text variant="body" color={colors.muted}>
            Chưa nhận được mã?
          </Text>
          <Pressable
            accessibilityRole="button"
            accessibilityState={{ disabled: cooldown > 0 || busy }}
            disabled={cooldown > 0 || busy}
            onPress={() => void sendCode(email)}
            style={styles.resend}
          >
            <Text variant="bodyStrong" color={cooldown > 0 ? colors.subtle : colors.primary}>
              {cooldown > 0 ? `Gửi lại sau ${cooldown}s` : 'Gửi lại mã'}
            </Text>
          </Pressable>
        </View>
      </AuthLayout>
    );
  }

  return (
    <AuthLayout
      key="password-step"
      title="Đặt mật khẩu mới"
      subtitle="Mã đã được xác minh. Chọn mật khẩu mới cho tài khoản của bạn."
      onBack={() => goTo('code')}
    >
      {error && <Notice tone="danger" message={error} />}
      <Controller
        control={passwordForm.control}
        name="password"
        render={({ field }) => (
          <TextField
            label="Mật khẩu mới"
            icon={Lock}
            password
            placeholder="Ít nhất 8 ký tự, có chữ và số"
            autoComplete="new-password"
            textContentType="newPassword"
            autoFocus
            returnKeyType="next"
            onSubmitEditing={() => confirmRef.current?.focus()}
            value={field.value}
            onChangeText={field.onChange}
            onBlur={field.onBlur}
            error={passwordForm.formState.errors.password?.message}
          />
        )}
      />
      <Controller
        control={passwordForm.control}
        name="confirm"
        render={({ field }) => (
          <TextField
            ref={confirmRef}
            label="Nhập lại mật khẩu mới"
            icon={Lock}
            password
            placeholder="Nhập lại mật khẩu"
            autoComplete="new-password"
            textContentType="newPassword"
            returnKeyType="go"
            onSubmitEditing={() => void submitPassword()}
            value={field.value}
            onChangeText={field.onChange}
            onBlur={field.onBlur}
            error={passwordForm.formState.errors.confirm?.message}
          />
        )}
      />
      <PrimaryAction>
        <Button title="Đổi mật khẩu" onPress={submitPassword} loading={busy} />
      </PrimaryAction>
    </AuthLayout>
  );
}

const styles = StyleSheet.create({
  resendRow: { flexDirection: 'row', justifyContent: 'center', alignItems: 'center', marginTop: 12, gap: 2 },
  resend: { minHeight: minTouch, justifyContent: 'center', paddingHorizontal: 6 },
});
