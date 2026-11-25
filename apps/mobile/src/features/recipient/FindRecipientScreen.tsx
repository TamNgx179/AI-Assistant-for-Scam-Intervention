import { useMutation } from '@tanstack/react-query';
import { router, useLocalSearchParams } from 'expo-router';
import { ScanLine, Search } from 'lucide-react-native';
import { useEffect, useState } from 'react';
import { StyleSheet, View } from 'react-native';

import { ApiError } from '@/api/errors';
import { messageFor } from '@/api/messages';
import { fd } from '@/session/session';
import { Button } from '@/ui/Button';
import { Screen } from '@/ui/Screen';
import { EmptyState, Notice } from '@/ui/States';
import { Text } from '@/ui/Text';
import { TextField } from '@/ui/TextField';
import { colors } from '@/ui/theme';

import { RecipientCard } from './RecipientCard';

/** Find who to pay: by username, @username, account number, or a scanned QR payload (param `q`). */
export function FindRecipientScreen() {
  const params = useLocalSearchParams<{ q?: string }>();
  const fromScan = typeof params.q === 'string' && params.q.length > 0;
  const [query, setQuery] = useState('');
  const lookup = useMutation({ mutationFn: (q: string) => fd.lookup(q.trim()) });

  useEffect(() => {
    if (fromScan) lookup.mutate(params.q as string);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [params.q]);

  const search = () => {
    if (query.trim().length > 0) lookup.mutate(query);
  };

  const error = lookup.error;
  const notFound = error instanceof ApiError && error.code === 'ACCOUNT_NOT_FOUND';
  const badQr = fromScan && error instanceof ApiError && error.code === 'LOOKUP_QUERY_INVALID';

  return (
    <Screen title="Tìm người nhận" back>
      <Text variant="body" color={colors.muted} style={{ marginBottom: 16 }}>
        Nhập username hoặc số tài khoản 10 số của người nhận trong Fraud Detection.
      </Text>
      <View style={styles.searchRow}>
        <View style={{ flex: 1 }}>
          <TextField
            label="Username hoặc số tài khoản"
            icon={Search}
            placeholder="@minh.tam hoặc 1234567890"
            autoCapitalize="none"
            returnKeyType="search"
            value={query}
            onChangeText={setQuery}
            onSubmitEditing={search}
          />
        </View>
      </View>
      <View style={styles.buttons}>
        <Button title="Tìm" onPress={search} loading={lookup.isPending} disabled={query.trim().length === 0} style={{ flex: 1 }} />
        <Button title="Quét QR" kind="secondary" icon={<ScanLine size={18} color={colors.ink} />} onPress={() => router.push('/scan')} style={{ flex: 1 }} />
      </View>

      {badQr && <Notice tone="danger" message="Mã QR này không phải mã nhận tiền của Fraud Detection." style={{ marginTop: 16 }} />}
      {error && !notFound && !badQr && <Notice tone="danger" message={messageFor(error)} style={{ marginTop: 16 }} />}
      {notFound && <EmptyState icon={Search} title="Không tìm thấy tài khoản" message="Kiểm tra lại username hoặc số tài khoản, hoặc nhờ người nhận gửi mã QR." />}
      {lookup.data && !lookup.isPending && <RecipientCard key={lookup.data.accountNumber} recipient={lookup.data} />}
    </Screen>
  );
}

const styles = StyleSheet.create({
  searchRow: { flexDirection: 'row' },
  buttons: { flexDirection: 'row', gap: 12 },
});
