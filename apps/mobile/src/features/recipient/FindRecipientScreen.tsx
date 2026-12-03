import { keepPreviousData, useMutation, useQuery } from '@tanstack/react-query';
import { router, useLocalSearchParams } from 'expo-router';
import { ChevronRight, ScanLine, Search, UserSearch } from 'lucide-react-native';
import { useEffect, useState } from 'react';
import { ActivityIndicator, Pressable, ScrollView, StyleSheet, View } from 'react-native';

import { ApiError } from '@/api/errors';
import { messageFor } from '@/api/messages';
import type { Recipient, SearchResult } from '@/api/types';
import { useFeatures } from '@/features/flags/useFeatures';
import { fd } from '@/session/session';
import { useSession } from '@/session/store';
import { usePayees } from '@/features/wallet/queries';
import { Avatar } from '@/ui/Avatar';
import { Button } from '@/ui/Button';
import { groupAccount } from '@/ui/format';
import { Screen } from '@/ui/Screen';
import { EmptyState, Notice } from '@/ui/States';
import { Text } from '@/ui/Text';
import { TextField } from '@/ui/TextField';
import { colors, elevation, radius } from '@/ui/theme';

import { openChat } from '../chat/chatUi';
import { RecipientCard } from './RecipientCard';

const DEBOUNCE_MS = 300;
const MIN_CHARS = 2;

/** A whole username or a whole 10-digit account number: what an exact lookup can find. */
const isComplete = (value: string) => /^\d{10}$/.test(value) || /^[a-z][a-z0-9._]{2,29}$/i.test(value);

/** What the server will search for: no spaces, no leading @. */
const searchTerm = (value: string) => value.trim().replace(/^@/, '').trim();

/**
 * One search result. P23c: no entering animation. The list is replaced on every debounced keystroke,
 * and an animating row could sit away from where it is drawn when the finger lands on it.
 */
function ResultRow({ result, onPress }: { result: SearchResult; onPress: () => void }) {
  const name = result.username ? `@${result.username}` : 'Chưa đặt username';
  return (
    <View>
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
    </View>
  );
}

interface Person {
  accountNumber: string;
  username: string | null;
  avatarUrl: string | null;
  label: string;
}

const openAmount = (accountNumber: string) => router.push({ pathname: '/transfer/amount', params: { account: accountNumber } });

/** MoMo-style row of round avatars; a tap goes straight to the amount screen (or the chat). */
function PeopleRow({ title, people, verb = 'Chuyển tiền cho', onPick = openAmount }: {
  title: string; people: Person[]; verb?: string; onPick?: (accountNumber: string) => void;
}) {
  if (people.length === 0) return null;
  return (
    <View style={styles.section}>
      <Text variant="heading" accessibilityRole="header">
        {title}
      </Text>
      <View accessibilityRole="list" accessibilityLabel={title}>
      <ScrollView horizontal showsHorizontalScrollIndicator={false} contentContainerStyle={styles.people}>
        {people.map((person) => (
          <Pressable
            key={person.accountNumber}
            accessibilityRole="button"
            accessibilityLabel={`${verb} ${person.label}, số tài khoản ${person.accountNumber}`}
            onPress={() => onPick(person.accountNumber)}
            style={styles.person}
          >
            <Avatar name={person.username ?? person.accountNumber} uri={person.avatarUrl} size={60} />
            <Text variant="label" center numberOfLines={2}>
              {person.label}
            </Text>
          </Pressable>
        ))}
      </ScrollView>
      </View>
    </View>
  );
}

/** Up to 10 people the user recently paid, newest first, from the first history page. */
function useRecentRecipients(): Person[] {
  const owner = useSession((state) => state.me?.id);
  const { data } = useQuery({
    queryKey: ['recent-recipients', owner],
    queryFn: ({ signal }) => fd.history(undefined, signal),
    enabled: !!owner,
    staleTime: 30_000,
  });
  const seen = new Set<string>();
  const people: Person[] = [];
  for (const transfer of data?.items ?? []) {
    const account = transfer.counterparty.accountNumber;
    if (transfer.direction !== 'OUT' || !account || seen.has(account)) continue;
    seen.add(account);
    const username = transfer.counterparty.username;
    people.push({ accountNumber: account, username, avatarUrl: transfer.counterparty.avatarUrl, label: username ? '@' + username : groupAccount(account) });
    if (people.length === 10) break;
  }
  return people;
}

/**
 * Find who to pay: type a part of a username or the first digits of an account number and the
 * matching people appear while typing. A scanned QR (param `q`) opens that person directly. When
 * an admin switches the live search off, a whole username or account number is still looked up
 * exactly. Opened from the Tin nhắn tab (`purpose=chat`), the same search starts a 1-1 chat with
 * the chosen person instead of a transfer, and the QR (pay) shortcut is hidden.
 */
export function FindRecipientScreen() {
  const params = useLocalSearchParams<{ q?: string; purpose?: string }>();
  const forChat = params.purpose === 'chat';
  const fromScan = !forChat && typeof params.q === 'string' && params.q.length > 0;
  const [opening, setOpening] = useState<string | null>(null);
  const [chatError, setChatError] = useState<string | null>(null);
  const startChat = async (accountNumber: string) => {
    if (opening) return;
    setOpening(accountNumber);
    setChatError(null);
    try {
      await openChat(accountNumber);
    } catch (cause) {
      setChatError(messageFor(cause));
    } finally {
      setOpening(null);
    }
  };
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

  const choose = (result: SearchResult) => {
    if (forChat) return void startChat(result.accountNumber);
    setPicked({ accountNumber: result.accountNumber, username: result.username, avatarUrl: result.avatarUrl, self: false });
  };

  const reset = () => {
    setPicked(null);
    lookup.reset();
  };

  const recent = useRecentRecipients();
  const payees = usePayees();
  const saved: Person[] = (payees.data ?? []).map((payee) => ({
    accountNumber: payee.accountNumber,
    username: payee.username,
    avatarUrl: payee.avatarUrl,
    label: payee.nickname || (payee.username ? '@' + payee.username : groupAccount(payee.accountNumber)),
  }));

  if (shown) {
    return (
      <Screen title="Người nhận" back>
        <RecipientCard key={shown.accountNumber} recipient={shown} />
        <Button title="Chọn người khác" kind="secondary" icon={<Search size={18} color={colors.ink} />} onPress={reset} style={{ marginTop: 12 }} />
      </Screen>
    );
  }

  return (
    <Screen title={forChat ? 'Nhắn tin mới' : 'Chuyển tiền'} back>
      <TextField
        label="Username hoặc số tài khoản"
        icon={Search}
        placeholder="vd: minh.tam hoặc 1234…"
        autoCapitalize="none"
        autoFocus={false}
        returnKeyType="search"
        value={query}
        onChangeText={setQuery}
        trailing={enabled && (typing || results.isFetching) ? <ActivityIndicator size="small" color={colors.primary} accessibilityLabel="Đang tìm" /> : null}
      />

      {lookup.isPending && <ActivityIndicator color={colors.primary} style={{ marginTop: 24 }} accessibilityLabel="Đang mở mã QR" />}
      {badQr && <Notice tone="danger" message="Mã QR này không phải mã nhận tiền của Secure Shark." />}
      {notFound && <Notice tone="danger" message="Không tìm thấy tài khoản của mã QR này." />}
      {lookupError && !notFound && !badQr && <Notice tone="danger" message={messageFor(lookupError)} />}
      {chatError && <Notice tone="danger" message={chatError} />}
      {opening && <ActivityIndicator color={colors.primary} style={{ marginTop: 12 }} accessibilityLabel="Đang mở cuộc trò chuyện" />}

      {!enabled ? (
        !fromScan && (
          <>
          <PeopleRow title={forChat ? 'Gần đây' : 'Người nhận gần đây'} people={recent}
            {...(forChat ? { verb: 'Nhắn tin cho', onPick: (account: string) => void startChat(account) } : {})} />
          <PeopleRow title="Danh bạ" people={saved}
            {...(forChat ? { verb: 'Nhắn tin cho', onPick: (account: string) => void startChat(account) } : {})} />
          {!forChat && <Pressable accessibilityRole="button" accessibilityLabel="Quét mã QR để chuyển tiền" onPress={() => router.push('/scan')} style={[styles.row, elevation(1), styles.section]}>
            <View style={styles.scanIcon}>
              <ScanLine size={22} color={colors.accentInk} />
            </View>
            <View style={{ flex: 1 }}>
              <Text variant="bodyStrong">Quét mã QR</Text>
              <Text variant="caption" color={colors.muted}>
                Chuyển tới người có mã QR nhận tiền Secure Shark
              </Text>
            </View>
            <ChevronRight size={20} color={colors.subtle} />
          </Pressable>}
          {!live && (
            <View style={[styles.hint, styles.section]}>
              <UserSearch size={20} color={colors.muted} />
              <Text variant="label" color={colors.muted} style={{ flex: 1 }}>
                Gợi ý khi gõ đang tạm tắt. Nhập đúng username hoặc đủ 10 số tài khoản.
              </Text>
            </View>
          )}
          </>
        )
      ) : results.isError ? (
        <Notice tone="danger" message={messageFor(results.error)} />
      ) : results.data && results.data.length > 0 ? (
        <View style={{ gap: 10 }} accessibilityRole="list" accessibilityLabel="Kết quả tìm kiếm">
          {results.data.map((result) => (
            <ResultRow key={result.accountNumber} result={result} onPress={() => choose(result)} />
          ))}
        </View>
      ) : results.data && !typing && !results.isFetching ? (
        <EmptyState
          icon={Search}
          title="Không tìm thấy"
          message={forChat
            ? 'Kiểm tra lại username hoặc số tài khoản, hoặc chọn một người trong danh bạ.'
            : 'Kiểm tra lại username hoặc số tài khoản, hoặc nhờ người nhận gửi mã QR để quét.'}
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
  section: { marginTop: 20, gap: 12 },
  people: { gap: 16, paddingRight: 8 },
  person: { width: 76, alignItems: 'center', gap: 6 },
  scanIcon: { width: 44, height: 44, borderRadius: 22, alignItems: 'center', justifyContent: 'center', backgroundColor: colors.accentSoft },
});
