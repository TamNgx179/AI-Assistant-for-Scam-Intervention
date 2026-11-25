import { router } from 'expo-router';
import { ArrowDownLeft, ArrowUpRight, ReceiptText } from 'lucide-react-native';
import { useState } from 'react';
import { Pressable, ScrollView, StyleSheet, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

import { EmptyState } from '@/ui/States';
import { Text } from '@/ui/Text';
import { colors, minTouch, radius } from '@/ui/theme';

type Filter = 'all' | 'out' | 'in';

const FILTERS: { key: Filter; label: string }[] = [
  { key: 'all', label: 'Tất cả' },
  { key: 'out', label: 'Chuyển đi' },
  { key: 'in', label: 'Nhận về' },
];

const EMPTY: Record<Filter, { title: string; message: string }> = {
  all: { title: 'Chưa có giao dịch', message: 'Các lần chuyển và nhận tiền của bạn sẽ hiện ở đây, kể cả lệnh đang được AI kiểm tra.' },
  out: { title: 'Chưa chuyển tiền lần nào', message: 'Khi bạn chuyển tiền, lệnh và trạng thái (đã chuyển, đang giữ, đã huỷ) sẽ hiện ở đây.' },
  in: { title: 'Chưa nhận tiền lần nào', message: 'Tiền người khác chuyển cho bạn sẽ hiện ở đây.' },
};

/**
 * Transaction history. Transfers arrive with the transfer part of the platform; until then the
 * list is always empty, so the screen shows the filters and an honest empty state.
 */
export function HistoryScreen() {
  const insets = useSafeAreaInsets();
  const [filter, setFilter] = useState<Filter>('all');
  const empty = EMPTY[filter];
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
      <ScrollView contentContainerStyle={styles.body}>
        <EmptyState
          icon={ReceiptText}
          title={empty.title}
          message={empty.message}
          action={filter === 'in' ? undefined : { title: 'Tìm người nhận', onPress: () => router.push('/find') }}
        />
      </ScrollView>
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
  body: { flexGrow: 1, paddingHorizontal: 20, paddingBottom: 24, justifyContent: 'center' },
});
