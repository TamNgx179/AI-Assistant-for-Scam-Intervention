import { AtSign, KeyRound, TriangleAlert } from 'lucide-react-native';
import { useState } from 'react';
import { Alert, StyleSheet, View } from 'react-native';

import { ApiError } from '@/api/errors';
import { messageFor, messageForCode } from '@/api/messages';
import { clearLocal, fd } from '@/session/session';
import { Button } from '@/ui/Button';
import { Card } from '@/ui/Card';
import { Screen } from '@/ui/Screen';
import { Notice } from '@/ui/States';
import { Text } from '@/ui/Text';
import { TextField } from '@/ui/TextField';
import { colors, radius } from '@/ui/theme';

import { useMe } from '../wallet/queries';

const CONSEQUENCES = [
  'Số dư trong ví (tiền demo) và lịch sử giao dịch sẽ mất.',
  'Danh bạ người nhận của bạn bị xoá; bạn cũng biến mất khỏi danh bạ của người khác.',
  'Số tài khoản bị khoá vĩnh viễn, không cấp lại cho ai. Username bị giữ 30 ngày.',
  'Không thể khôi phục. Bạn có thể tạo tài khoản mới bằng email này sau.',
];

/** Permanent deletion, confirmed with the password (or the username for Google-only accounts). */
export function DeleteAccountScreen() {
  const { data: me } = useMe();
  const [value, setValue] = useState('');
  const [fieldError, setFieldError] = useState<string | undefined>();
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  if (!me) return null;

  const withPassword = me.hasPassword;
  const expected = me.username ?? me.email;

  const run = async () => {
    setBusy(true);
    setError(null);
    try {
      await fd.deleteAccount(withPassword ? { password: value } : { confirmation: value });
      await clearLocal('Tài khoản của bạn đã được xoá.');
    } catch (cause) {
      if (cause instanceof ApiError && cause.code === 'DELETION_CONFIRMATION_INVALID') {
        setFieldError(withPassword ? 'Mật khẩu không đúng.' : messageForCode(cause.code));
      } else {
        setError(messageFor(cause));
      }
    } finally {
      setBusy(false);
    }
  };

  const submit = () => {
    setFieldError(undefined);
    if (!value.trim()) {
      setFieldError(withPassword ? 'Nhập mật khẩu để xác nhận.' : `Gõ ${me.username ? `@${expected}` : expected} để xác nhận.`);
      return;
    }
    Alert.alert('Xoá vĩnh viễn tài khoản?', 'Thao tác này không thể hoàn tác.', [
      { text: 'Huỷ', style: 'cancel' },
      { text: 'Xoá tài khoản', style: 'destructive', onPress: () => void run() },
    ]);
  };

  return (
    <Screen title="Xoá tài khoản" back>
      <Card raised={1} style={styles.warning}>
        <View style={styles.warningHead}>
          <TriangleAlert size={22} color={colors.danger} />
          <Text variant="bodyStrong" color={colors.danger} style={{ flex: 1 }}>
            Khi xoá tài khoản:
          </Text>
        </View>
        {CONSEQUENCES.map((line) => (
          <View key={line} style={styles.bullet}>
            <View style={styles.dot} />
            <Text variant="label" color={colors.ink} style={{ flex: 1 }}>
              {line}
            </Text>
          </View>
        ))}
      </Card>
      {error && <Notice tone="danger" message={error} />}
      <TextField
        label={withPassword ? 'Mật khẩu hiện tại' : `Gõ ${me.username ? `@${expected}` : expected} để xác nhận`}
        icon={withPassword ? KeyRound : AtSign}
        password={withPassword}
        autoCapitalize="none"
        autoComplete={withPassword ? 'current-password' : 'off'}
        returnKeyType="done"
        onSubmitEditing={submit}
        value={value}
        onChangeText={(text) => {
          setValue(text);
          setFieldError(undefined);
        }}
        error={fieldError}
      />
      <Button title="Xoá vĩnh viễn tài khoản" kind="danger" onPress={submit} loading={busy} />
    </Screen>
  );
}

const styles = StyleSheet.create({
  warning: { gap: 10, marginBottom: 16, borderWidth: 1, borderColor: colors.dangerSoft, borderRadius: radius.lg },
  warningHead: { flexDirection: 'row', alignItems: 'center', gap: 10 },
  bullet: { flexDirection: 'row', gap: 10, alignItems: 'flex-start' },
  dot: { width: 6, height: 6, borderRadius: 3, marginTop: 8, backgroundColor: colors.danger },
});
