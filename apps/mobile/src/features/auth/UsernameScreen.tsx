import { zodResolver } from '@hookform/resolvers/zod';
import { AtSign } from 'lucide-react-native';
import { useState } from 'react';
import { Controller, useForm } from 'react-hook-form';
import type { z } from 'zod';

import { fd, loadMe, signOut } from '@/session/session';
import { useSession } from '@/session/store';
import { Button } from '@/ui/Button';
import { Notice } from '@/ui/States';
import { TextField } from '@/ui/TextField';

import { AuthLayout, PrimaryAction } from './AuthLayout';
import { applyServerErrors } from './serverErrors';
import { usernameSchema } from './validation';

/** Accounts created with Google start without a username; it is required before the wallet opens. */
export function UsernameScreen() {
  const me = useSession((state) => state.me);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const form = useForm<z.input<typeof usernameSchema>, unknown, z.output<typeof usernameSchema>>({
    resolver: zodResolver(usernameSchema),
    defaultValues: { username: '' },
  });

  const submit = form.handleSubmit(async (values) => {
    setBusy(true);
    setError(null);
    try {
      await fd.setUsername(values.username);
      await loadMe();
    } catch (cause) {
      setError(applyServerErrors(cause, form.setError, ['username']));
    } finally {
      setBusy(false);
    }
  });

  return (
    <AuthLayout
      title={`Chào ${me?.displayName ?? 'bạn'}!`}
      subtitle="Chọn username để bạn bè tìm và chuyển tiền cho bạn. Username chỉ đặt được một lần."
    >
      {error && <Notice tone="danger" message={error} />}
      <Controller
        control={form.control}
        name="username"
        render={({ field }) => (
          <TextField
            label="Username"
            icon={AtSign}
            placeholder="vd: minh.tam"
            autoCapitalize="none"
            returnKeyType="done"
            hint="3–30 ký tự: chữ thường, số, dấu chấm, gạch dưới; bắt đầu bằng chữ."
            onSubmitEditing={submit}
            value={field.value}
            onChangeText={field.onChange}
            onBlur={field.onBlur}
            error={form.formState.errors.username?.message}
          />
        )}
      />
      <PrimaryAction>
        <Button title="Tiếp tục" onPress={submit} loading={busy} />
      </PrimaryAction>
      <Button title="Đăng xuất" kind="ghost" onPress={() => void signOut()} disabled={busy} style={{ marginTop: 8 }} />
    </AuthLayout>
  );
}
