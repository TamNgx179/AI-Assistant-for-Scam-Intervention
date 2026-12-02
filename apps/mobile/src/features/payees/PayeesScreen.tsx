import { router } from 'expo-router';
import { ChevronLeft, Trash2, UserPlus, UsersRound } from 'lucide-react-native';
import { Alert, FlatList, Pressable, RefreshControl, StyleSheet, View } from 'react-native';
import Animated from 'react-native-reanimated';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

import { ApiError } from '@/api/errors';
import { messageFor } from '@/api/messages';
import type { Payee } from '@/api/types';
import { Avatar } from '@/ui/Avatar';
import { Button } from '@/ui/Button';
import { maskAccount } from '@/ui/format';
import { enter } from '@/ui/motion';
import { EmptyState, ErrorState, Skeleton } from '@/ui/States';
import { Text } from '@/ui/Text';
import { toast } from '@/ui/Toast';
import { colors, elevation, minTouch, radius } from '@/ui/theme';

import { usePayees, useRemovePayee } from '../wallet/queries';

function PayeeRow({ payee, index }: { payee: Payee; index: number }) {
  const remove = useRemovePayee();
  const handle = payee.username ? `@${payee.username}` : `STK ${maskAccount(payee.accountNumber)}`;
  const name = payee.nickname ?? handle;
  const confirm = () =>
    Alert.alert('Xoá khỏi danh bạ?', `${name} sẽ không còn trong danh bạ của bạn.`, [
      { text: 'Huỷ', style: 'cancel' },
      {
        text: 'Xoá',
        style: 'destructive',
        onPress: () =>
          remove.mutate(payee.id, {
            onSuccess: () => toast('Đã xoá khỏi danh bạ'),
            onError: (cause) => toast(messageFor(cause), 'danger'),
          }),
      },
    ]);
  return (
    <Animated.View entering={enter(Math.min(index, 6))} style={[styles.row, elevation(1)]}>
      <Avatar name={payee.username ?? payee.accountNumber} uri={payee.avatarUrl} />
      <Pressable accessibilityRole="button" accessibilityLabel={'Chuyển tiền đến '+name} onPress={()=>router.push({pathname:'/transfer/amount',params:{account:payee.accountNumber}})} style={{flex:1,paddingVertical:8}}>
        <Text variant="bodyStrong" numberOfLines={1}>
          {name}
        </Text>
        {payee.nickname && payee.username ? (
          <Text variant="caption" color={colors.muted} numberOfLines={1}>
            @{payee.username}
          </Text>
        ) : null}
        <Text variant="caption" color={colors.muted} numberOfLines={1}>
          STK {maskAccount(payee.accountNumber)}
        </Text>
      </Pressable>
      <Pressable accessibilityRole="button" accessibilityLabel={`Xoá ${name} khỏi danh bạ`} onPress={confirm} disabled={remove.isPending} style={styles.delete}>
        <Trash2 size={20} color={colors.danger} />
      </Pressable>
    </Animated.View>
  );
}

export function PayeesScreen() {
  const insets = useSafeAreaInsets();
  const { data, isPending, isError, error, refetch, isRefetching } = usePayees();
  const offline = error instanceof ApiError && error.isNetwork;

  return (
    <View style={[styles.page, { paddingTop: insets.top + 8 }]}>
      <View style={styles.header}>
        {/* Danh bạ is a stacked screen since P18 (the tab went to Tin nhắn). */}
        <Pressable accessibilityRole="button" accessibilityLabel="Quay lại" onPress={() => router.back()} style={styles.back}>
          <ChevronLeft size={26} color={colors.ink} />
        </Pressable>
        <Text variant="title" accessibilityRole="header" style={{ flex: 1 }}>
          Danh bạ
        </Text>
        <Pressable accessibilityRole="button" accessibilityLabel="Thêm người nhận" onPress={() => router.push('/find')} style={styles.add}>
          <UserPlus size={22} color={colors.white} />
        </Pressable>
      </View>
      {isPending ? (
        <View style={{ paddingHorizontal: 20, gap: 12 }}>
          {[0, 1, 2].map((key) => (
            <Skeleton key={key} height={72} style={{ borderRadius: radius.lg }} />
          ))}
        </View>
      ) : isError ? (
        <ErrorState offline={offline} message={messageFor(error)} onRetry={() => void refetch()} />
      ) : (
        <FlatList
          data={data}
          keyExtractor={(payee) => payee.id}
          renderItem={({ item, index }) => <PayeeRow payee={item} index={index} />}
          contentContainerStyle={{ paddingHorizontal: 20, paddingBottom: 24, gap: 10, flexGrow: 1 }}
          refreshControl={<RefreshControl refreshing={isRefetching} onRefresh={() => void refetch()} colors={[colors.primary]} />}
          ListHeaderComponent={
            data && data.length > 0 ? (
              <Text variant="label" color={colors.muted} style={{ marginBottom: 4 }}>
                {data.length}/50 người nhận đã lưu
              </Text>
            ) : undefined
          }
          ListEmptyComponent={
            <EmptyState
              icon={UsersRound}
              title="Danh bạ trống"
              message="Lưu người nhận quen để lần sau tìm nhanh hơn. Lưu vào danh bạ không làm họ thành người đáng tin."
              action={{ title: 'Thêm người nhận', onPress: () => router.push('/find') }}
            />
          }
        />
      )}
      {data && data.length > 0 && (
        <View style={{ paddingHorizontal: 20, paddingBottom: 12 }}>
          <Button title="Thêm người nhận" kind="secondary" icon={<UserPlus size={18} color={colors.ink} />} onPress={() => router.push('/find')} />
        </View>
      )}
    </View>
  );
}

const styles = StyleSheet.create({
  page: { flex: 1, backgroundColor: colors.background },
  header: { flexDirection: 'row', alignItems: 'center', gap: 4, paddingLeft: 4, paddingRight: 20, marginBottom: 12, minHeight: 56 },
  back: { width: minTouch, height: minTouch, alignItems: 'center', justifyContent: 'center' },
  add: { width: minTouch, height: minTouch, borderRadius: minTouch / 2, backgroundColor: colors.primary, alignItems: 'center', justifyContent: 'center' },
  row: { flexDirection: 'row', alignItems: 'center', gap: 12, padding: 14, borderRadius: radius.lg, backgroundColor: colors.surface },
  delete: { width: minTouch, height: minTouch, alignItems: 'center', justifyContent: 'center', borderRadius: minTouch / 2 },
});
