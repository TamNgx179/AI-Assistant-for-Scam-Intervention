import { useInfiniteQuery } from '@tanstack/react-query';
import { router } from 'expo-router';
import { ArrowDownLeft, ArrowUpRight, ReceiptText } from 'lucide-react-native';
import { useState } from 'react';
import { FlatList, Pressable, StyleSheet, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

import { messageFor } from '@/api/messages';
import type { Transfer } from '@/api/transferTypes';
import { fd } from '@/session/session';
import { useSession } from '@/session/store';
import { Button } from '@/ui/Button';
import { Card } from '@/ui/Card';
import { formatMoney } from '@/ui/format';
import { EmptyState, Notice } from '@/ui/States';
import { Text } from '@/ui/Text';
import { colors, minTouch, radius } from '@/ui/theme';

import { dateText, transferLabels } from '../transfer/transferUi';

type Filter = 'all' | 'out' | 'in';

const FILTERS: { key: Filter; label: string }[] = [
  { key: 'all', label: 'Tất cả' },
  { key: 'out', label: 'Chuyển đi' },
  { key: 'in', label: 'Nhận về' },
];

const EMPTY: Record<Filter, { title: string; message: string }> = {
  all: { title: 'Chưa có giao dịch', message: 'Các lần chuyển và nhận tiền của bạn sẽ hiện ở đây, kể cả lệnh đang được kiểm tra.' },
  out: { title: 'Chưa chuyển tiền lần nào', message: 'Khi bạn chuyển tiền, lệnh và trạng thái (đã chuyển, đang giữ, đã huỷ) sẽ hiện ở đây.' },
  in: { title: 'Chưa nhận tiền lần nào', message: 'Tiền người khác chuyển cho bạn sẽ hiện ở đây.' },
};

const statusText = (transfer: Transfer) =>
  transfer.direction === 'IN' && transfer.status === 'RELEASED' ? 'Nhận tiền thành công' : transferLabels[transfer.status];

const matches = (filter: Filter, transfer: Transfer) =>
  filter === 'all' || (filter === 'out' ? transfer.direction === 'OUT' : transfer.direction === 'IN');

/**
 * The caller's transfers from the server, newest first, in cursor pages. The filter only narrows
 * the pages already loaded, so when nothing loaded matches but more pages exist the screen says so
 * and offers to load more instead of claiming there is nothing.
 */
export function HistoryScreen() {
  const insets = useSafeAreaInsets();
  const owner = useSession((s) => s.me?.id);
  const [filter, setFilter] = useState<Filter>('all');
  const query = useInfiniteQuery({
    queryKey: ['history', owner],
    initialPageParam: undefined as string | undefined,
    queryFn: ({ pageParam, signal }) => fd.history(pageParam, signal),
    getNextPageParam: (last) => last.nextCursor ?? undefined,
    enabled: !!owner,
  });
  const rows = (query.data?.pages.flatMap((page) => page.items) ?? []).filter((t) => matches(filter, t));
  const empty = EMPTY[filter];

  const emptyView = query.isPending ? (
    <Text center color={colors.muted}>Đang tải giao dịch…</Text>
  ) : query.isError && !query.data ? undefined : query.hasNextPage ? (
    <Text center color={colors.muted}>Chưa có giao dịch phù hợp trong phần đã tải. Hãy tải thêm.</Text>
  ) : (
    <EmptyState
      icon={ReceiptText}
      title={empty.title}
      message={empty.message}
      action={filter === 'in' ? undefined : { title: 'Tìm người nhận', onPress: () => router.push('/find') }}
    />
  );

  return (
    <View style={[styles.page, { paddingTop: insets.top + 8 }]}>
      <View style={styles.header}>
        <Text variant="title" accessibilityRole="header">
          Lịch sử giao dịch
        </Text>
      </View>
      <View style={styles.filters} accessibilityRole="tablist">
        {FILTERS.map(({ key, label }) => {
          const selected = key === filter;
          const Icon = key === 'out' ? ArrowUpRight : key === 'in' ? ArrowDownLeft : null;
          return (
            <Pressable
              key={key}
              accessibilityRole="tab"
              accessibilityState={{ selected }}
              onPress={() => setFilter(key)}
              style={[styles.chip, selected && styles.chipSelected]}
            >
              {Icon ? <Icon size={16} color={selected ? colors.white : colors.muted} /> : null}
              <Text variant="label" color={selected ? colors.white : colors.muted}>
                {label}
              </Text>
            </Pressable>
          );
        })}
      </View>
      {query.isError ? (
        <View style={styles.notice}>
          <Notice tone="danger" message={messageFor(query.error)} />
        </View>
      ) : null}
      <FlatList
        data={rows}
        keyExtractor={(t) => t.id}
        refreshing={query.isRefetching && !query.isFetchingNextPage}
        onRefresh={() => void query.refetch()}
        contentContainerStyle={styles.body}
        renderItem={({ item }) => (
          <Pressable
            accessibilityRole="button"
            accessibilityLabel={`${item.direction === 'IN' ? 'Nhận' : 'Chuyển'} ${formatMoney(item.amountMinor)}, ${statusText(item)}`}
            onPress={() => router.push({ pathname: '/transfers/[id]', params: { id: item.id } })}
          >
            <Card style={styles.row}>
              <View style={styles.rowTop}>
                <Text variant="bodyStrong" style={{ flex: 1 }} numberOfLines={1}>
                  {item.counterparty.username ? '@' + item.counterparty.username : 'Tài khoản không còn tên'}
                </Text>
                {/* Only a completed transfer moved money: held, cancelled and expired ones carry no sign. */}
                <Text
                  variant="bodyStrong"
                  color={item.status !== 'RELEASED' ? colors.muted : item.direction === 'IN' ? colors.success : colors.ink}
                >
                  {item.status === 'RELEASED' ? (item.direction === 'IN' ? '+' : '−') : ''}
                  {formatMoney(item.amountMinor)}
                </Text>
              </View>
              <Text color={item.status === 'HELD' ? colors.accentInk : colors.muted}>{statusText(item)}</Text>
              <Text variant="caption" color={colors.muted}>
                {dateText(item.createdAt)}
              </Text>
            </Card>
          </Pressable>
        )}
        ListEmptyComponent={emptyView}
        ListFooterComponent={
          query.hasNextPage ? (
            <Button
              title="Tải thêm giao dịch"
              kind="secondary"
              loading={query.isFetchingNextPage}
              onPress={() => void query.fetchNextPage()}
            />
          ) : query.isError ? (
            <Button title="Thử tải lại" kind="secondary" onPress={() => void query.refetch()} />
          ) : undefined
        }
      />
    </View>
  );
}

const styles = StyleSheet.create({
  page: { flex: 1, backgroundColor: colors.background },
  header: { paddingHorizontal: 20, minHeight: 56, justifyContent: 'center' },
  filters: { flexDirection: 'row', gap: 8, paddingHorizontal: 20, marginBottom: 8 },
  chip: {
    minHeight: minTouch - 8,
    flexDirection: 'row',
    alignItems: 'center',
    gap: 6,
    paddingHorizontal: 14,
    borderRadius: radius.pill,
    backgroundColor: colors.surface,
    borderWidth: 1,
    borderColor: colors.border,
  },
  chipSelected: { backgroundColor: colors.primary, borderColor: colors.primary },
  notice: { paddingHorizontal: 20, marginBottom: 8 },
  body: { flexGrow: 1, gap: 12, paddingHorizontal: 20, paddingBottom: 24 },
  row: { gap: 6 },
  rowTop: { flexDirection: 'row', justifyContent: 'space-between', gap: 8 },
});
