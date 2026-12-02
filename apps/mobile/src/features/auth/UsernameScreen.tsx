import { zodResolver } from '@hookform/resolvers/zod';
import { useState } from 'react';
import { Controller, useForm } from 'react-hook-form';
import type { z } from 'zod';

import { fd, loadMe, signOut } from '@/session/session';
import { Button } from '@/ui/Button';
import { Notice } from '@/ui/States';

import { AuthLayout, PrimaryAction } from './AuthLayout';
import { applyServerErrors } from './serverErrors';
import { UsernameField, useUsernameCheck } from './UsernameField';
import { usernameSchema } from './validation';

/** Accounts created with Google start without a username; it is required before the wallet opens. */
export function UsernameScreen() {
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const form = useForm<z.input<typeof usernameSchema>, unknown, z.output<typeof usernameSchema>>({
    resolver: zodResolver(usernameSchema),
    defaultValues: { username: '' },
  });
  const check = useUsernameCheck(form.watch('username'));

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
      title="Chọn username"
      subtitle="Bạn bè tìm và chuyển tiền cho bạn bằng username. Sau này bạn đổi được tối đa 1 lần mỗi 30 ngày."
    >
      {error && <Notice tone="danger" message={error} />}
      <Controller
        control={form.control}
        name="username"
        render={({ field }) => (
          <UsernameField
            check={check}
            returnKeyType="done"
            onSubmitEditing={() => void submit()}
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
