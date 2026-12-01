import { useQuery, useQueryClient } from '@tanstack/react-query';
import { router, useFocusEffect, useLocalSearchParams } from 'expo-router';
import { Bot, ChevronLeft, CircleCheck, CircleX, Hourglass, RotateCw, SendHorizontal, ShieldAlert } from 'lucide-react-native';
import { useCallback, useEffect, useRef, useState } from 'react';
import { Alert, AppState, FlatList, KeyboardAvoidingView, Platform, Pressable, StyleSheet, TextInput, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

import { ApiError } from '@/api/errors';
import { messageFor } from '@/api/messages';
import type { Transfer } from '@/api/transferTypes';
import { validTransferId } from '@/push/transferLink';
import { sessionEpoch } from '@/session/epoch';
import { fd } from '@/session/session';
import { useSession } from '@/session/store';
import { Button } from '@/ui/Button';
import { formatMoney } from '@/ui/format';
import { PinBoxes } from '@/ui/PinBoxes';
import { Notice } from '@/ui/States';
import { Text } from '@/ui/Text';
import { toast } from '@/ui/Toast';
import { colors, fonts, minTouch, radius } from '@/ui/theme';

export const MAX_ANSWER = 500;

type Pending = { seq: number; text: string; status: 'sending' | 'failed'; error?: string };
type Item =
  | { key: string; type: 'ai'; text: string }
  | { key: string; type: 'me'; text: string; pending?: Pending }
  | { key: string; type: 'typing' };

const clock = (time: string) => new Date(time).toLocaleTimeString('vi-VN', { hour: '2-digit', minute: '2-digit' });

function remaining(expiresAt: string | undefined, now: number): string | null {
  if (!expiresAt) return null;
  const left = Math.max(0, Date.parse(expiresAt) - now);
  const minutes = Math.floor(left / 60_000);
  const seconds = Math.floor((left % 60_000) / 1000);
  return `${minutes}:${String(seconds).padStart(2, '0')}`;
}

/** Three pulsing dots while the assistant reads the answer. */
function Typing() {
  return (
    <View style={[styles.row, styles.left]} accessibilityRole="progressbar" accessibilityLabel="Trợ lý đang đọc câu trả lời">
      <View style={styles.botAvatar}><Bot size={16} color={colors.primary} /></View>
      <View style={[styles.bubble, styles.theirs, styles.typing]}>
        {[0, 1, 2].map((dot) => <View key={dot} style={styles.dot} />)}
      </View>
    </View>
  );
}

/** Turns of the dialogue as chat lines, oldest first (the list is inverted, so reversed at the end). */
export function chatItems(transfer: Transfer | undefined, pending: Pending | null): Item[] {
  if (!transfer) return [];
  const items: Item[] = [];
  const turns = transfer.intervention?.turns ?? [];
  for (const turn of turns) {
    items.push({ key: 'q' + turn.seq, type: 'ai', text: turn.question });
    items.push({ key: 'a' + turn.seq, type: 'me', text: turn.answer });
  }
  const current = transfer.intervention?.turn;
  // Before the first answer an older server sends no turns: start from the hold's first question.
  if (current) items.push({ key: 'q' + current.seq, type: 'ai', text: current.question });
  else if (turns.length === 0 && transfer.hold?.firstQuestion) items.push({ key: 'q1', type: 'ai', text: transfer.hold.firstQuestion });
  if (pending && current && pending.seq === current.seq) {
    items.push({ key: 'p' + pending.seq, type: 'me', text: pending.text, pending });
    if (pending.status === 'sending') items.push({ key: 'typing', type: 'typing' });
  }
  return items.reverse();
}

/**
 * P21: verification of a held transfer as a chat with the AI assistant. Opens right after a transfer
 * is held (and from the detail screen): the assistant's questions and the user's answers as bubbles,
 * a typing indicator while the answer is processed, then release with the PIN when the server allows
 * it, or cancel. The platform decides; the chat only shows what the server returns.
 */
export function VerifyChatScreen() {
  const insets = useSafeAreaInsets();
  const { id } = useLocalSearchParams<{ id?: string }>();
  const owner = useSession((state) => state.me?.id);
  const queryClient = useQueryClient();
  const [now, setNow] = useState(Date.now());
  const [focused, setFocused] = useState(false);
  const [text, setText] = useState('');
  const [pending, setPending] = useState<Pending | null>(null);
  const [pinMode, setPinMode] = useState(false);
  const [pin, setPin] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const lock = useRef(false);
  const alive = useRef(true);
  const valid = validTransferId(id);

  const query = useQuery({
    queryKey: ['transfer', owner, id],
    queryFn: ({ signal }) => fd.transfer(id!, signal),
    enabled: !!owner && valid,
    refetchInterval: (q) => (focused && q.state.data?.status === 'HELD' && !pending ? 5000 : false),
    refetchIntervalInBackground: false,
  });
  useFocusEffect(useCallback(() => {
    setFocused(AppState.currentState === 'active');
    const timer = setInterval(() => setNow(Date.now()), 1000);
    const sub = AppState.addEventListener('change', (state) => {
      setFocused(state === 'active');
      setPin('');
    });
    return () => { clearInterval(timer); sub.remove(); setFocused(false); setPin(''); };
  }, []));
  useEffect(() => { alive.current = true; return () => { alive.current = false; }; }, []);

  const data = query.data;
  const intervention = data?.intervention;
  const turn = intervention?.turn;
  const expired = data?.status === 'EXPIRED' || (data?.status === 'HELD' && !!data.hold && now >= Date.parse(data.hold.expiresAt));
  const held = data?.status === 'HELD' && !expired;
  useEffect(() => { setPinMode(false); setPin(''); }, [data?.status]);

  const store = (next: Transfer) => {
    queryClient.setQueryData(['transfer', owner, next.id], next);
    void queryClient.invalidateQueries({ queryKey: ['history'] });
    void queryClient.invalidateQueries({ queryKey: ['me'] });
  };

  const sendAnswer = async (value: string, seq: number) => {
    if (lock.current || !data || !owner) return;
    const answer = value.trim();
    if (!answer || answer.length > MAX_ANSWER || expired) return;
    const epoch = sessionEpoch();
    lock.current = true;
    setError('');
    setPending({ seq, text: answer, status: 'sending' });
    try {
      const next = await fd.answer(data.id, seq, answer);
      if (epoch !== sessionEpoch()) return;
      store(next);
      if (alive.current) setPending(null);
    } catch (cause) {
      if (epoch !== sessionEpoch() || !alive.current) return;
      // A changed or closed dialogue is not the user's fault to retry: reload and show the server state.
      if (cause instanceof ApiError && (cause.status === 409 || cause.status === 404)) {
        setPending(null);
        setError(messageFor(cause));
        void query.refetch();
      } else {
        setPending({ seq, text: answer, status: 'failed', error: messageFor(cause) });
      }
    } finally {
      lock.current = false;
    }
  };

  const submit = () => {
    if (!turn || !text.trim() || text.trim().length > MAX_ANSWER) return;
    const value = text;
    setText('');
    void sendAnswer(value, turn.seq);
  };

  const act = async (action: 'release' | 'cancel', entered = pin) => {
    if (lock.current || !data || !owner) return;
    if (action === 'release' && (entered.length !== 6 || !intervention?.canRelease || expired)) return;
    const epoch = sessionEpoch();
    lock.current = true;
    setBusy(true);
    setPin('');
    setError('');
    try {
      const next = action === 'release' ? await fd.release(data.id, data.version, entered) : await fd.cancel(data.id, data.version);
      if (epoch !== sessionEpoch()) return;
      store(next);
      if (action === 'cancel') toast('Đã huỷ lệnh chuyển');
    } catch (cause) {
      if (epoch === sessionEpoch() && alive.current) {
        setError(messageFor(cause));
        void query.refetch();
      }
    } finally {
      lock.current = false;
      if (alive.current) setBusy(false);
    }
  };

  const confirmCancel = () => Alert.alert('Huỷ lệnh chuyển?', 'Tiền chưa bị trừ nên không phát sinh hoàn tiền.', [
    { text: 'Quay lại', style: 'cancel' },
    { text: 'Huỷ lệnh', style: 'destructive', onPress: () => void act('cancel') },
  ]);

  const back = () => (router.canGoBack() ? router.back() : router.replace('/'));

  if (!valid) {
    return (
      <View style={[styles.page, { paddingTop: insets.top, padding: 16 }]}>
        <Notice tone="danger" message="Mã giao dịch không hợp lệ." />
      </View>
    );
  }

  const items = chatItems(data, pending);
  const who = data?.counterparty.username ? '@' + data.counterparty.username : data?.counterparty.accountNumber ?? '';
  const left = held ? remaining(data?.hold?.expiresAt, now) : null;
  const open = held && !!turn && intervention?.status !== 'CLOSED';

  const renderItem = ({ item }: { item: Item }) => {
    if (item.type === 'typing') return <Typing />;
    if (item.type === 'ai') {
      return (
        <View style={[styles.row, styles.left, styles.wrap, { alignItems: 'flex-end' }]}>
          <View style={styles.botAvatar}><Bot size={16} color={colors.primary} /></View>
          <View style={[styles.bubble, styles.theirs, { flexShrink: 1 }]}>
            <Text color={colors.ink}>{item.text}</Text>
          </View>
        </View>
      );
    }
    const p = item.pending;
    return (
      <View style={[styles.wrap, styles.right]}>
        <View style={[styles.bubble, styles.mine]}><Text color={colors.white}>{item.text}</Text></View>
        {p?.status === 'failed' ? (
          <Pressable accessibilityRole="button" accessibilityLabel="Gửi lại câu trả lời" onPress={() => void sendAnswer(p.text, p.seq)} style={styles.failed}>
            <RotateCw size={14} color={colors.danger} />
            <Text variant="caption" color={colors.danger}>{p.error ?? 'Chưa gửi được'} · Gửi lại</Text>
          </Pressable>
        ) : p ? (
          <Text variant="caption" color={colors.subtle} style={{ alignSelf: 'flex-end' }}>Đang gửi…</Text>
        ) : null}
      </View>
    );
  };

  /** What the chat ends with once there is no question to answer. */
  const outcome = () => {
    if (!data) return null;
    if (data.status === 'RELEASED') {
      return (
        <View style={styles.outcome}>
          <View style={styles.outcomeHead}><CircleCheck size={22} color={colors.success} /><Text variant="heading">Đã chuyển tiền thành công</Text></View>
          <Button title="Xem biên lai" onPress={() => router.replace({ pathname: '/transfers/[id]', params: { id: data.id } })} />
        </View>
      );
    }
    if (data.status === 'CANCELLED') {
      return (
        <View style={styles.outcome}>
          <View style={styles.outcomeHead}><CircleX size={22} color={colors.danger} /><Text variant="heading">Đã huỷ lệnh chuyển</Text></View>
          <Text color={colors.muted}>Tiền không bị trừ khỏi ví của bạn.</Text>
          <Button title="Về ví" onPress={() => router.replace('/')} />
        </View>
      );
    }
    if (expired) {
      return (
        <View style={styles.outcome}>
          <View style={styles.outcomeHead}><Hourglass size={22} color={colors.muted} /><Text variant="heading">Hết hạn xác minh</Text></View>
          <Text color={colors.muted}>Lệnh không thể chuyển tiếp và tiền không bị trừ. Nếu vẫn cần chuyển, hãy tạo lệnh mới sau khi tự kiểm tra người nhận.</Text>
          <Button title="Về ví" onPress={() => router.replace('/')} />
        </View>
      );
    }
    if (open) return null;
    if (intervention?.canRelease) {
      return (
        <View style={styles.outcome}>
          <Text>Trợ lý chưa thấy dấu hiệu bất thường. Chỉ tiếp tục nếu chính bạn đã kiểm tra người nhận qua kênh quen thuộc.</Text>
          {pinMode ? (
            <>
              <PinBoxes value={pin} onChange={setPin} disabled={busy} error={!!error} label="Nhập mã PIN để xác nhận"
                onComplete={(value) => void act('release', value)} />
              <Button title="Quay lại" kind="secondary" disabled={busy} onPress={() => { setPin(''); setPinMode(false); }} />
            </>
          ) : (
            <Button title="Xác nhận bằng PIN" disabled={busy} onPress={() => setPinMode(true)} />
          )}
        </View>
      );
    }
    return (
      <View style={styles.outcome}>
        <View style={styles.outcomeHead}><ShieldAlert size={22} color={colors.accentInk} /><Text variant="heading">Chưa thể chuyển tiền</Text></View>
        <Text color={colors.muted}>
          {intervention?.recommendation === 'CANCEL_SUGGESTED'
            ? 'Câu trả lời có dấu hiệu bạn đang bị hướng dẫn chuyển tiền. Hãy dừng lại, cúp máy và tự gọi tổng đài chính thức. Bạn nên huỷ lệnh này.'
            : intervention?.releasableAt
              ? 'Đã xong câu hỏi. Hãy đợi đến ' + clock(intervention.releasableAt) + ' rồi mở lại để xác nhận.'
              : 'Lệnh đang chờ kiểm tra thêm. Bạn có thể huỷ hoặc quay lại sau.'}
        </Text>
      </View>
    );
  };

  const canSend = !!text.trim() && text.trim().length <= MAX_ANSWER && !pending;

  return (
    <KeyboardAvoidingView style={[styles.page, { paddingTop: insets.top }]} behavior={Platform.OS === 'ios' ? 'padding' : 'height'}>
      <View style={styles.header}>
        <Pressable accessibilityRole="button" accessibilityLabel="Quay lại" onPress={back} style={styles.icon}>
          <ChevronLeft size={26} color={colors.ink} />
        </Pressable>
        <View style={styles.headerIcon}><Bot size={22} color={colors.white} /></View>
        <View style={{ flex: 1 }}>
          <Text variant="heading" accessibilityRole="header" numberOfLines={1}>Xác minh giao dịch</Text>
          <Text variant="caption" color={colors.muted} numberOfLines={1}>
            {data ? formatMoney(data.amountMinor) + (who ? ' · ' + who : '') : 'Đang tải…'}
          </Text>
        </View>
        {held ? (
          <Pressable accessibilityRole="button" accessibilityLabel="Huỷ lệnh" disabled={busy} onPress={confirmCancel} style={styles.cancel}>
            <Text variant="label" color={colors.danger}>Huỷ lệnh</Text>
          </Pressable>
        ) : null}
      </View>
      {held ? (
        <View style={styles.banner} accessibilityLabel={'Tiền chưa bị trừ' + (left ? ', còn ' + left + ' để xác minh' : '')}>
          <Text variant="label" color={colors.ink} style={{ flex: 1 }}>Tiền chưa bị trừ. Trả lời vài câu hỏi để kiểm tra an toàn.</Text>
          {left ? <Text variant="label" color={colors.accentInk}>Còn {left}</Text> : null}
        </View>
      ) : null}
      {query.isError ? <Notice tone="danger" message={messageFor(query.error)} style={{ margin: 12 }} /> : null}
      <FlatList
        inverted
        data={items}
        keyExtractor={(item) => item.key}
        renderItem={renderItem}
        contentContainerStyle={styles.list}
        keyboardShouldPersistTaps="handled"
        ListHeaderComponent={
          <>
            {error ? <Text center variant="label" color={colors.danger} style={{ paddingVertical: 8 }}>{error}</Text> : null}
            {outcome()}
          </>
        }
      />
      {open ? (
        <View style={[styles.composerWrap, { paddingBottom: insets.bottom + 8 }]}>
          <View style={styles.composer}>
            <TextInput
              accessibilityLabel="Câu trả lời cho trợ lý"
              placeholder="Nhập câu trả lời của bạn"
              placeholderTextColor={colors.subtle}
              value={text}
              onChangeText={setText}
              maxLength={MAX_ANSWER}
              multiline
              editable={!pending}
              style={styles.input}
            />
            <Pressable accessibilityRole="button" accessibilityLabel="Gửi câu trả lời" accessibilityState={{ disabled: !canSend }}
              disabled={!canSend} onPress={submit} style={[styles.send, !canSend && { opacity: 0.4 }]}>
              <SendHorizontal size={20} color={colors.white} />
            </Pressable>
          </View>
          {text.length > 0 ? (
            <Text variant="caption" color={colors.muted} style={{ alignSelf: 'flex-end', marginTop: 2 }}>{text.trim().length}/{MAX_ANSWER} ký tự</Text>
          ) : null}
        </View>
      ) : (
        <View style={{ height: insets.bottom }} />
      )}
    </KeyboardAvoidingView>
  );
}

const styles = StyleSheet.create({
  page: { flex: 1, backgroundColor: colors.background },
  header: { flexDirection: 'row', alignItems: 'center', gap: 8, minHeight: 56, paddingLeft: 4, paddingRight: 8,
    borderBottomWidth: StyleSheet.hairlineWidth, borderBottomColor: colors.border, backgroundColor: colors.surface },
  icon: { width: minTouch, height: minTouch, alignItems: 'center', justifyContent: 'center' },
  headerIcon: { width: 40, height: 40, borderRadius: 20, alignItems: 'center', justifyContent: 'center', backgroundColor: colors.primary },
  cancel: { minHeight: minTouch, paddingHorizontal: 10, justifyContent: 'center' },
  banner: { flexDirection: 'row', alignItems: 'center', gap: 8, paddingHorizontal: 16, paddingVertical: 10, backgroundColor: colors.accentSoft },
  list: { paddingHorizontal: 16, paddingVertical: 12, gap: 10, flexGrow: 1 },
  left: { alignSelf: 'flex-start' },
  right: { alignSelf: 'flex-end' },
  wrap: { maxWidth: '86%', gap: 2 },
  row: { flexDirection: 'row', gap: 8 },
  botAvatar: { width: 28, height: 28, borderRadius: 14, alignItems: 'center', justifyContent: 'center', backgroundColor: colors.primarySoft },
  bubble: { paddingHorizontal: 14, paddingVertical: 10, borderRadius: 18 },
  mine: { backgroundColor: colors.primary, borderBottomRightRadius: 6 },
  theirs: { backgroundColor: colors.surface, borderBottomLeftRadius: 6, borderWidth: StyleSheet.hairlineWidth, borderColor: colors.border },
  typing: { flexDirection: 'row', gap: 5, alignItems: 'center', minHeight: 40 },
  dot: { width: 8, height: 8, borderRadius: 4, backgroundColor: colors.muted },
  failed: { flexDirection: 'row', alignItems: 'center', gap: 4, alignSelf: 'flex-end', minHeight: 32 },
  outcome: { gap: 12, padding: 16, marginTop: 8, borderRadius: radius.lg, backgroundColor: colors.surface, borderWidth: 1, borderColor: colors.border },
  outcomeHead: { flexDirection: 'row', alignItems: 'center', gap: 8 },
  composerWrap: { paddingHorizontal: 12, paddingTop: 8, backgroundColor: colors.surface, borderTopWidth: StyleSheet.hairlineWidth, borderTopColor: colors.border },
  composer: { flexDirection: 'row', alignItems: 'flex-end', gap: 8 },
  input: { flex: 1, maxHeight: 120, minHeight: 40, paddingHorizontal: 14, paddingVertical: 9, borderRadius: 20, backgroundColor: colors.background,
    fontFamily: fonts.regular, fontSize: 15, color: colors.ink },
  send: { width: 40, height: 40, borderRadius: 20, alignItems: 'center', justifyContent: 'center', backgroundColor: colors.primary },
});
