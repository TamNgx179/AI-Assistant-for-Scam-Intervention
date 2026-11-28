import { keepPreviousData, useMutation, useQuery } from '@tanstack/react-query';
import { useLocalSearchParams } from 'expo-router';
import { ChevronRight, Search, UserSearch } from 'lucide-react-native';
import { useEffect, useState } from 'react';
import { ActivityIndicator, Pressable, StyleSheet, View } from 'react-native';
import Animated from 'react-native-reanimated';

import { ApiError } from '@/api/errors';
import { messageFor } from '@/api/messages';
import type { Recipient, SearchResult } from '@/api/types';
import { useFeatures } from '@/features/flags/useFeatures';
import { fd } from '@/session/session';
import { Avatar } from '@/ui/Avatar';
import { Button } from '@/ui/Button';
import { groupAccount } from '@/ui/format';
import { enter } from '@/ui/motion';
import { Screen } from '@/ui/Screen';
import { EmptyState, Notice } from '@/ui/States';
import { Text } from '@/ui/Text';
import { TextField } from '@/ui/TextField';
import { colors, elevation, radius } from '@/ui/theme';

import { RecipientCard } from './RecipientCard';

const DEBOUNCE_MS = 300;
const MIN_CHARS = 2;

/** A whole username or a whole 10-digit account number: what an exact lookup can find. */
const isComplete = (value: string) => /^\d{10}$/.test(value) || /^[a-z][a-z0-9._]{2,29}$/i.test(value);

/** What the server will search for: no spaces, no leading @. */
const searchTerm = (value: string) => value.trim().replace(/^@/, '').trim();

function ResultRow({ result, index, onPress }: { result: SearchResult; index: number; onPress: () => void }) {
  const name = result.username ? `@${result.username}` : 'Chưa đặt username';
  return (
    <Animated.View entering={enter(Math.min(index, 6))}>
      <Pressable
        accessibilityRole="button"
        accessibilityLabel={`${name}, số tài khoản ${result.accountNumber}`}
        onPress={onPress}
        android_ripple={{ color: colors.primarySoft }}
        style={[styles.row, elevation(1)]}
      >
        <Avatar name={result.username ?? result.accountNumber} uri={result.avatarUrl} />
        <View style={{ flex: 1 }}>
          <Text variant="bodyStrong" numberOfLines={1}>
            {name}
          </Text>
          <Text variant="caption" color={colors.muted} numberOfLines={1}>
            STK {groupAccount(result.accountNumber)}
          </Text>
        </View>
        <ChevronRight size={20} color={colors.subtle} />
      </Pressable>
    </Animated.View>
  );
}

/**
 * Find who to pay: type a part of a username or the first digits of an account number and the
 * matching people appear while typing. A scanned QR (param `q`) opens that person directly. When
 * an admin switches the live search off, a whole username or account number is still looked up
 * exactly.
 */
export function FindRecipientScreen() {
  const params = useLocalSearchParams<{ q?: string }>();
  const fromScan = typeof params.q === 'string' && params.q.length > 0;
  const [query, setQuery] = useState('');
  const [term, setTerm] = useState('');
  const [picked, setPicked] = useState<Recipient | null>(null);
  const lookup = useMutation({ mutationFn: (q: string) => fd.lookup(q.trim()) });
  const live = useFeatures().isOn('RECIPIENT_SEARCH');

  useEffect(() => {
    if (fromScan) lookup.mutate(params.q as string);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [params.q]);

  useEffect(() => {
    const timer = setTimeout(() => setTerm(searchTerm(query)), DEBOUNCE_MS);
    return () => clearTimeout(timer);
  }, [query]);

  const enabled = live ? term.length >= MIN_CHARS : isComplete(term);
  const results = useQuery({
    queryKey: [live ? 'recipient-search' : 'recipient-exact', term],
    queryFn: async (): Promise<SearchResult[]> => {
      if (live) return fd.search(term);
      try {
        const found = await fd.lookup(term);
        return found.self ? [] : [{ accountNumber: found.accountNumber, username: found.username, avatarUrl: found.avatarUrl }];
      } catch (cause) {
        if (cause instanceof ApiError && cause.code === 'ACCOUNT_NOT_FOUND') return [];
        throw cause;
      }
    },
    enabled,
    placeholderData: keepPreviousData,
    staleTime: 15_000,
    retry: false,
  });

  const typing = searchTerm(query) !== term;
  const scanned = lookup.data && !lookup.isPending ? lookup.data : null;
  const shown = picked ?? scanned;
  const lookupError = lookup.error;
  const notFound = lookupError instanceof ApiError && lookupError.code === 'ACCOUNT_NOT_FOUND';
  const badQr = fromScan && lookupError instanceof ApiError && lookupError.code === 'LOOKUP_QUERY_INVALID';

  const choose = (result: SearchResult) =>
    setPicked({ accountNumber: result.accountNumber, username: result.username, avatarUrl: result.avatarUrl, self: false });

  const reset = () => {
    setPicked(null);
    lookup.reset();
  };

  if (shown) {
    return (
      <Screen title="Người nhận" back>
        <RecipientCard key={shown.accountNumber} recipient={shown} />
        <Button title="Chọn người khác" kind="ghost" icon={<Search size={18} color={colors.primary} />} onPress={reset} style={{ marginTop: 12 }} />
      </Screen>
    );
  }

  return (
    <Screen title="Tìm người nhận" back>
      <TextField
        label="Username hoặc số tài khoản"
        icon={Search}
        placeholder="vd: minh.tam hoặc 1234…"
        autoCapitalize="none"
        autoFocus={!fromScan}
        returnKeyType="search"
        value={query}
        onChangeText={setQuery}
        trailing={enabled && (typing || results.isFetching) ? <ActivityIndicator size="small" color={colors.primary} accessibilityLabel="Đang tìm" /> : null}
      />

      {lookup.isPending && <ActivityIndicator color={colors.primary} style={{ marginTop: 24 }} accessibilityLabel="Đang mở mã QR" />}
      {badQr && <Notice tone="danger" message="Mã QR này không phải mã nhận tiền của Secure Shark." />}
      {notFound && <Notice tone="danger" message="Không tìm thấy tài khoản của mã QR này." />}
      {lookupError && !notFound && !badQr && <Notice tone="danger" message={messageFor(lookupError)} />}

      {!enabled ? (
        !fromScan && (
          <View style={styles.hint}>
            <UserSearch size={20} color={colors.muted} />
            <Text variant="label" color={colors.muted} style={{ flex: 1 }}>
              {live
                ? 'Gõ ít nhất 2 ký tự của username, hoặc vài số đầu của số tài khoản.'
                : 'Gợi ý khi gõ đang tạm tắt. Nhập đúng username hoặc đủ 10 số tài khoản.'}
            </Text>
          </View>
        )
      ) : results.isError ? (
        <Notice tone="danger" message={messageFor(results.error)} />
      ) : results.data && results.data.length > 0 ? (
        <View style={{ gap: 10 }} accessibilityRole="list" accessibilityLabel="Kết quả tìm kiếm">
          {results.data.map((result, index) => (
            <ResultRow key={result.accountNumber} result={result} index={index} onPress={() => choose(result)} />
          ))}
        </View>
      ) : results.data && !typing && !results.isFetching ? (
        <EmptyState
          icon={Search}
          title="Không tìm thấy"
          message="Kiểm tra lại username hoặc số tài khoản, hoặc nhờ người nhận gửi mã QR để quét."
        />
      ) : null}
    </Screen>
  );
}

const styles = StyleSheet.create({
  row: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 12,
    minHeight: 64,
    paddingHorizontal: 14,
    paddingVertical: 10,
    borderRadius: radius.md,
    backgroundColor: colors.surface,
  },
  hint: { flexDirection: 'row', alignItems: 'center', gap: 10, marginTop: 4, paddingHorizontal: 4 },
});
