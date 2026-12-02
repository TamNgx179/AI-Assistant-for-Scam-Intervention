import { useInfiniteQuery } from '@tanstack/react-query';
import { router, useLocalSearchParams } from 'expo-router';
import { ReceiptText } from 'lucide-react-native';
import { FlatList, Pressable, StyleSheet, View } from 'react-native';

import { messageFor } from '@/api/messages';
import { fd } from '@/session/session';
import { useSession } from '@/session/store';
import { Button } from '@/ui/Button';
import { Card } from '@/ui/Card';
import { formatMoney } from '@/ui/format';
import { Screen } from '@/ui/Screen';
import { EmptyState, Notice } from '@/ui/States';
import { Text } from '@/ui/Text';
import { colors } from '@/ui/theme';

import { dateText, transferLabels } from '../transfer/transferUi';

/** Transfers between the caller and one person (P18), with the normal history visibility. */
export function PairTransfersScreen() {
  const { account, name } = useLocalSearchParams<{ account?: string; name?: string }>();
  const owner = useSession((s) => s.me?.id);
  const query = useInfiniteQuery({
    queryKey: ['pair-history', owner, account],
    initialPageParam: undefined as string | undefined,
    queryFn: ({ pageParam, signal }) => fd.pairTransfers(account!, pageParam, signal),
    getNextPageParam: (last) => last.nextCursor ?? undefined,
    enabled: !!owner && !!account,
  });
  const rows = query.data?.pages.flatMap((page) => page.items) ?? [];
  return (
    <Screen title={name ? `Giao dịch với ${name}` : 'Lịch sử giao dịch'} back scroll={false}>
      {query.isError ? <Notice tone="danger" message={messageFor(query.error)} /> : null}
      <FlatList
        data={rows}
        keyExtractor={(t) => t.id}
        contentContainerStyle={{ gap: 12, paddingBottom: 24, flexGrow: 1 }}
        renderItem={({ item }) => {
          const signed = item.status === 'RELEASED' ? (item.direction === 'IN' ? '+' : '−') : '';
          const label = item.direction === 'IN' && item.status === 'RELEASED' ? 'Nhận tiền thành công' : transferLabels[item.status];
          return (
            <Pressable accessibilityRole="button" accessibilityLabel={`${item.direction === 'IN' ? 'Nhận' : 'Chuyển'} ${formatMoney(item.amountMinor)}, ${label}`}
              onPress={() => router.push({ pathname: '/transfers/[id]', params: { id: item.id } })}>
              <Card style={{ gap: 6 }}>
                <View style={styles.top}>
                  <Text variant="bodyStrong" style={{ flex: 1 }}>{item.direction === 'IN' ? 'Nhận tiền' : 'Chuyển tiền'}</Text>
                  <Text variant="bodyStrong" color={item.status !== 'RELEASED' ? colors.muted : item.direction === 'IN' ? colors.success : colors.ink}>
                    {signed}{formatMoney(item.amountMinor)}
                  </Text>
                </View>
                <Text color={colors.muted}>{label}</Text>
                <Text variant="caption" color={colors.muted}>{dateText(item.createdAt)}</Text>
              </Card>
            </Pressable>
          );
        }}
        ListEmptyComponent={query.isPending ? <Text center color={colors.muted}>Đang tải…</Text> : (
          <EmptyState icon={ReceiptText} title="Chưa có giao dịch" message="Các lần chuyển và nhận tiền giữa hai bạn sẽ hiện ở đây." />
        )}
        ListFooterComponent={query.hasNextPage ? (
          <Button title="Tải thêm" kind="secondary" loading={query.isFetchingNextPage} onPress={() => void query.fetchNextPage()} />
        ) : undefined}
      />
    </Screen>
  );
}

const styles = StyleSheet.create({ top: { flexDirection: 'row', alignItems: 'center', gap: 8 } });
