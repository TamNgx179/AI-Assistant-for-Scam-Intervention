import { useInfiniteQuery } from '@tanstack/react-query';
import { router, useFocusEffect } from 'expo-router';
import { MessageCircle, MessageSquarePlus, ShieldAlert } from 'lucide-react-native';
import { useCallback, useState } from 'react';
import { FlatList, Pressable, ScrollView, StyleSheet, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

import type { Conversation } from '@/api/chatTypes';
import { messageFor } from '@/api/messages';
import { AssistantRow } from '@/features/assistant/AssistantEntry';
import { useFeatures } from '@/features/flags/useFeatures';
import { usePayees } from '@/features/wallet/queries';
import { fd } from '@/session/session';
import { useSession } from '@/session/store';
import { Avatar } from '@/ui/Avatar';
import { EmptyState, Notice } from '@/ui/States';
import { Text } from '@/ui/Text';
import { toast } from '@/ui/Toast';
import { colors, elevation, minTouch, radius } from '@/ui/theme';

import { CONVERSATIONS_KEY, chatTime, openChat, peerName } from './chatUi';
import { ScanNotice } from './ScanNotice';

function Row({ item }: { item: Conversation }) {
  const name = peerName(item.peer);
  const risky = item.risk === 'HIGH' || item.risk === 'MEDIUM';
  const preview = item.lastMessage ? (item.lastMessage.fromMe ? 'Bạn: ' : '') + item.lastMessage.preview : 'Bắt đầu trò chuyện';
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={`${name}, ${preview}${item.unread ? `, ${item.unread} tin chưa đọc` : ''}${risky ? ', có cảnh báo lừa đảo' : ''}`}
      onPress={() => router.push({ pathname: '/chat/[id]', params: { id: item.id } })}
      android_ripple={{ color: colors.primarySoft }}
      style={styles.row}
    >
      <Avatar name={item.peer.username ?? item.peer.accountNumber ?? '?'} uri={item.peer.avatarUrl} size={52} />
      <View style={{ flex: 1, gap: 2 }}>
        <View style={styles.rowTop}>
          <Text variant="bodyStrong" numberOfLines={1} style={{ flex: 1 }}>
            {name}
          </Text>
          {item.lastMessage ? (
            <Text variant="caption" color={colors.muted}>
              {chatTime(item.lastMessage.createdAt)}
            </Text>
          ) : null}
        </View>
        <View style={styles.rowTop}>
          {risky ? <ShieldAlert size={16} color={colors.danger} /> : null}
          <Text numberOfLines={1} style={{ flex: 1 }} color={item.unread ? colors.ink : colors.muted} variant={item.unread ? 'bodyStrong' : 'body'}>
            {preview}
          </Text>
          {item.unread ? (
            <View style={styles.badge}>
              <Text variant="caption" color={colors.white}>
                {item.unread > 99 ? '99+' : item.unread}
              </Text>
            </View>
          ) : null}
        </View>
      </View>
    </Pressable>
  );
}

/** "Tin nhắn" tab (P18): the assistant pinned first (P19), saved payees, then conversations newest first with unread and warnings. */
export function ChatListScreen() {
  const insets = useSafeAreaInsets();
  const owner = useSession((s) => s.me?.id);
  const chatOn = useFeatures().isOn('CHAT');
  const payees = usePayees();
  const [opening, setOpening] = useState<string | null>(null);
  const query = useInfiniteQuery({
    queryKey: [CONVERSATIONS_KEY, owner],
    initialPageParam: undefined as string | undefined,
    queryFn: ({ pageParam, signal }) => fd.conversations(pageParam, signal),
    getNextPageParam: (last) => last.nextCursor ?? undefined,
    enabled: !!owner && chatOn,
  });
  // Fresh unread counts whenever the tab comes back into view (pushes cover the time away).
  useFocusEffect(useCallback(() => {
    if (owner && chatOn) void query.refetch();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [owner, chatOn]));
  const items = query.data?.pages.flatMap((page) => page.items) ?? [];

  const start = async (account: string) => {
    if (opening) return;
    setOpening(account);
    try {
      await openChat(account);
    } catch (cause) {
      toast(messageFor(cause), 'danger');
    } finally {
      setOpening(null);
    }
  };

  const header = (
    <View>
      <AssistantRow />
      {(payees.data?.length ?? 0) > 0 && (
        <View style={styles.section}>
          <View style={styles.sectionHead}>
            <Text variant="heading">Danh bạ</Text>
            <Pressable accessibilityRole="button" accessibilityLabel="Xem tất cả danh bạ" onPress={() => router.push('/payees')} style={styles.link}>
              <Text variant="label" color={colors.primary}>
                Xem tất cả
              </Text>
            </Pressable>
          </View>
          <ScrollView horizontal showsHorizontalScrollIndicator={false} contentContainerStyle={{ gap: 16, paddingRight: 8 }}>
            {payees.data!.map((payee) => {
              const label = payee.nickname || (payee.username ? '@' + payee.username : payee.accountNumber);
              return (
                <Pressable key={payee.id} accessibilityRole="button" accessibilityLabel={`Nhắn tin cho ${label}`}
                  accessibilityState={{ busy: opening === payee.accountNumber }}
                  onPress={() => void start(payee.accountNumber)} style={styles.person}>
                  <Avatar name={payee.username ?? payee.accountNumber} uri={payee.avatarUrl} size={56} />
                  <Text variant="label" center numberOfLines={1}>
                    {label}
                  </Text>
                </Pressable>
              );
            })}
          </ScrollView>
        </View>
      )}
      {query.isError ? <Notice tone="danger" message={messageFor(query.error)} /> : null}
      {items.length > 0 ? (
        <Text variant="heading" style={{ marginTop: 8, marginBottom: 4 }}>
          Trò chuyện
        </Text>
      ) : null}
    </View>
  );

  return (
    <View style={[styles.page, { paddingTop: insets.top + 8 }]}>
      <View style={styles.header}>
        <Text variant="title" accessibilityRole="header" style={{ flex: 1 }}>
          Tin nhắn
        </Text>
        {chatOn && (
          <Pressable accessibilityRole="button" accessibilityLabel="Nhắn tin mới" onPress={() => router.push({ pathname: '/find', params: { purpose: 'chat' } })} style={styles.add}>
            <MessageSquarePlus size={22} color={colors.white} />
          </Pressable>
        )}
      </View>
      {!chatOn ? (
        <View style={styles.body}>
          <AssistantRow />
          <EmptyState icon={MessageCircle} title="Nhắn tin đang tạm tắt" message="Bạn vẫn chuyển tiền và xem lịch sử như bình thường." />
        </View>
      ) : (
        <FlatList
          data={items}
          keyExtractor={(item) => item.id}
          renderItem={({ item }) => <Row item={item} />}
          ListHeaderComponent={header}
          ItemSeparatorComponent={() => <View style={styles.separator} />}
          contentContainerStyle={styles.body}
          refreshing={query.isRefetching && !query.isFetchingNextPage}
          onRefresh={() => void query.refetch()}
          onEndReached={() => {
            if (query.hasNextPage && !query.isFetchingNextPage) void query.fetchNextPage();
          }}
          ListEmptyComponent={query.isPending ? (
            <Text center color={colors.muted}>Đang tải tin nhắn…</Text>
          ) : query.isError ? undefined : (
            <EmptyState
              icon={MessageCircle}
              title="Chưa có cuộc trò chuyện"
              message="Tìm theo username hoặc số tài khoản để bắt đầu trò chuyện."
              action={{ title: 'Tìm người để nhắn', onPress: () => router.push({ pathname: '/find', params: { purpose: 'chat' } }) }}
            />
          )}
        />
      )}
      {chatOn && <ScanNotice />}
    </View>
  );
}

const styles = StyleSheet.create({
  page: { flex: 1, backgroundColor: colors.background },
  header: { flexDirection: 'row', alignItems: 'center', paddingHorizontal: 20, minHeight: 56, marginBottom: 8 },
  add: { width: minTouch, height: minTouch, borderRadius: minTouch / 2, backgroundColor: colors.primary, alignItems: 'center', justifyContent: 'center', ...elevation(1) },
  body: { flexGrow: 1, paddingHorizontal: 20, paddingBottom: 120 },
  section: { gap: 12, marginBottom: 16 },
  sectionHead: { flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between' },
  link: { minHeight: minTouch, justifyContent: 'center' },
  person: { width: 72, alignItems: 'center', gap: 6 },
  row: { flexDirection: 'row', alignItems: 'center', gap: 12, minHeight: 72, paddingVertical: 10 },
  rowTop: { flexDirection: 'row', alignItems: 'center', gap: 6 },
  badge: { minWidth: 22, height: 22, borderRadius: 11, paddingHorizontal: 6, alignItems: 'center', justifyContent: 'center', backgroundColor: colors.danger },
  separator: { height: StyleSheet.hairlineWidth, backgroundColor: colors.border, marginLeft: 64 },
});
