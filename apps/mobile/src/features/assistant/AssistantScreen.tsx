import { router } from 'expo-router';
import { Bot, ChevronLeft, EllipsisVertical, RotateCw, SendHorizontal, ShieldCheck } from 'lucide-react-native';
import { useEffect, useState } from 'react';
import { Alert, Animated, FlatList, KeyboardAvoidingView, Platform, Pressable, ScrollView, StyleSheet, TextInput, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

import type { AssistantMessage } from '@/api/assistantTypes';
import { messageFor } from '@/api/messages';
import { useFeatures } from '@/features/flags/useFeatures';
import { EmptyState } from '@/ui/States';
import { Text } from '@/ui/Text';
import { toast } from '@/ui/Toast';
import { colors, fonts, minTouch, radius } from '@/ui/theme';

import { chatTime } from '../chat/chatUi';
import { type PendingQuestion, useAssistant } from './useAssistant';

const MAX_TEXT = 1000;

/**
 * Starting questions (P29 addendum): the same labels as the written answers of risk-service
 * (`apps/risk-service/src/presets.vi.json`), so a tap gets its written answer, never the LLM.
 */
export const QUICK_QUESTIONS = [
  'Công an, ngân hàng có bao giờ yêu cầu chuyển tiền qua điện thoại không?',
  'Người gọi bảo giữ bí mật, không được cúp máy thì sao?',
  'Làm sao kiểm tra người nhận có thật không?',
  'Tôi lỡ chia sẻ màn hình hoặc cài app lạ thì làm gì?',
  'Nếu đã chuyển rồi thì làm sao?',
];
const QUICK_SHOWN = 4;

type Item =
  | { key: string; type: 'message'; message: AssistantMessage }
  | { key: string; type: 'pending'; pending: PendingQuestion }
  | { key: string; type: 'typing' };

/** Question chips; {@code horizontal} scrolls them in one row (the welcome, P29 addendum). */
export function Chips({ items, onPick, label, horizontal = false }: {
  items: string[]; onPick: (text: string) => void; label: string; horizontal?: boolean;
}) {
  const chips = items.map((item) => (
    <Pressable key={item} accessibilityRole="button" accessibilityLabel={item} onPress={() => onPick(item)}
      style={[styles.chip, horizontal && styles.chipRow]}>
      <Text variant="label" color={colors.primary}>{item}</Text>
    </Pressable>
  ));
  return horizontal ? (
    <ScrollView horizontal showsHorizontalScrollIndicator={false} accessibilityLabel={label} contentContainerStyle={styles.chipsRow}>
      {chips}
    </ScrollView>
  ) : (
    <View style={styles.chips} accessibilityLabel={label}>{chips}</View>
  );
}

/** Three dots that pulse while the answer is on its way. Also used by the precheck chat (P29). */
export function Typing() {
  const [pulse] = useState(() => new Animated.Value(0.3));
  useEffect(() => {
    const loop = Animated.loop(Animated.sequence([
      Animated.timing(pulse, { toValue: 1, duration: 450, useNativeDriver: true }),
      Animated.timing(pulse, { toValue: 0.3, duration: 450, useNativeDriver: true }),
    ]));
    loop.start();
    return () => loop.stop();
  }, [pulse]);
  return (
    <View style={[styles.row, styles.left]} accessibilityRole="progressbar" accessibilityLabel="Trợ lý đang trả lời">
      <View style={styles.botAvatar}><Bot size={16} color={colors.primary} /></View>
      <View style={[styles.bubble, styles.theirs, styles.typing]}>
        {[0, 1, 2].map((dot) => <Animated.View key={dot} style={[styles.dot, { opacity: pulse }]} />)}
      </View>
    </View>
  );
}

function Intro({ showQuick, onPick, asked }: { showQuick: boolean; onPick: (text: string) => void; asked: Set<string> }) {
  const quick = QUICK_QUESTIONS.filter((q) => !asked.has(q)).slice(0, QUICK_SHOWN);
  return (
    <View style={styles.intro}>
      <View style={styles.introHead}>
        <View style={styles.introIcon}><Bot size={26} color={colors.primary} /></View>
        <View style={{ flex: 1 }}>
          <Text variant="heading">Trợ lý an toàn Secure Shark</Text>
          <Text variant="label" color={colors.muted}>Hỏi khi nghi bị lừa, hoặc tìm hiểu các kiểu lừa đảo.</Text>
        </View>
      </View>
      <View style={styles.disclaimer}>
        <ShieldCheck size={16} color={colors.teal} />
        <Text variant="caption" color={colors.ink} style={{ flex: 1 }}>
          Trợ lý chỉ đưa lời khuyên, không thay ngân hàng hay công an. Đừng gửi mã OTP, mật khẩu hay mã PIN.
          Số tài khoản, số điện thoại và email được che trước khi gửi cho AI.
        </Text>
      </View>
      {showQuick && quick.length ? <Chips items={quick} onPick={onPick} label="Câu hỏi gợi ý" horizontal /> : null}
    </View>
  );
}

/**
 * Chat with the safety assistant (P19), laid out like a chat thread: intro with what it can do and a
 * disclaimer, starting questions, bubbles, a typing indicator while waiting, follow-up suggestions
 * under the latest answer, retry for a failed question and "Xoá lịch sử" in the menu.
 */
export function AssistantScreen() {
  const insets = useSafeAreaInsets();
  const on = useFeatures().isOn('ASSISTANT');
  const assistant = useAssistant(on);
  const [text, setText] = useState('');

  const ask = (value: string) => {
    const question = value.trim();
    if (!question) return;
    assistant.ask(question.slice(0, MAX_TEXT));
  };

  const sendTyped = () => {
    if (!text.trim()) return;
    ask(text);
    setText('');
  };

  const clear = () => Alert.alert('Xoá lịch sử trò chuyện?', 'Mọi câu hỏi và câu trả lời với trợ lý sẽ bị xoá vĩnh viễn.', [
    { text: 'Huỷ', style: 'cancel' },
    {
      text: 'Xoá',
      style: 'destructive',
      onPress: () => void assistant.clear().then(() => toast('Đã xoá lịch sử')).catch((cause) => toast(messageFor(cause), 'danger')),
    },
  ]);

  const menu = () => Alert.alert('Trợ lý AI', undefined, [
    { text: 'Xoá lịch sử', style: 'destructive', onPress: clear },
    { text: 'Đóng', style: 'cancel' },
  ]);

  const messages = assistant.messages;
  const last = messages[messages.length - 1];
  const items: Item[] = [
    ...(assistant.waiting ? [{ key: 'typing', type: 'typing' as const }] : []),
    ...assistant.pending.slice().reverse().map((p) => ({ key: 'p' + p.clientMessageId, type: 'pending' as const, pending: p })),
    ...messages.slice().reverse().map((m) => ({ key: 'm' + m.id, type: 'message' as const, message: m })),
  ];

  const renderItem = ({ item }: { item: Item }) => {
    if (item.type === 'typing') return <Typing />;
    if (item.type === 'pending') {
      const p = item.pending;
      return (
        <View style={[styles.wrap, styles.right]}>
          <View style={[styles.bubble, styles.mine]}><Text color={colors.white}>{p.text}</Text></View>
          {p.status === 'failed' ? (
            <Pressable accessibilityRole="button" accessibilityLabel="Gửi lại câu hỏi" onPress={() => assistant.retry(p.clientMessageId)} style={styles.failed}>
              <RotateCw size={14} color={colors.danger} />
              <Text variant="caption" color={colors.danger}>{p.error ?? 'Chưa gửi được'} · Gửi lại</Text>
            </Pressable>
          ) : (
            <Text variant="caption" color={colors.subtle} style={{ alignSelf: 'flex-end' }}>Đang gửi…</Text>
          )}
        </View>
      );
    }
    const m = item.message;
    const mine = m.role === 'USER';
    const latest = m.id === last?.id && !mine && assistant.pending.length === 0;
    return (
      <View style={[styles.wrap, mine ? styles.right : styles.left]}>
        <View style={[styles.row, { alignItems: 'flex-end' }]}>
          {mine ? null : <View style={styles.botAvatar}><Bot size={16} color={colors.primary} /></View>}
          <View style={[styles.bubble, mine ? styles.mine : styles.theirs, { flexShrink: 1 }]}>
            <Text color={mine ? colors.white : colors.ink} selectable>{m.text}</Text>
          </View>
        </View>
        <Text variant="caption" color={colors.subtle} style={{ alignSelf: mine ? 'flex-end' : 'flex-start', marginLeft: mine ? 0 : 36 }}>
          {chatTime(m.createdAt)}
        </Text>
        {latest && m.suggestions.length > 0 ? (
          <View style={{ marginLeft: 36 }}><Chips items={m.suggestions} onPick={ask} label="Gợi ý hỏi tiếp" /></View>
        ) : null}
      </View>
    );
  };

  return (
    <KeyboardAvoidingView style={[styles.page, { paddingTop: insets.top }]} behavior={Platform.OS === 'ios' ? 'padding' : 'height'}>
      <View style={styles.header}>
        <Pressable accessibilityRole="button" accessibilityLabel="Quay lại" onPress={() => router.back()} style={styles.icon}>
          <ChevronLeft size={26} color={colors.ink} />
        </Pressable>
        <View style={styles.headerIcon}><Bot size={22} color={colors.white} /></View>
        <View style={{ flex: 1 }}>
          <Text variant="heading" accessibilityRole="header" numberOfLines={1}>Trợ lý AI</Text>
          <Text variant="caption" color={colors.muted}>Hỏi đáp về lừa đảo</Text>
        </View>
        <Pressable accessibilityRole="button" accessibilityLabel="Tuỳ chọn" onPress={menu} style={styles.icon}>
          <EllipsisVertical size={22} color={colors.ink} />
        </Pressable>
      </View>
      {!on ? (
        <EmptyState icon={Bot} title="Trợ lý AI đang tạm tắt" message="Bạn vẫn chuyển tiền và nhắn tin như bình thường. Lịch sử cũ vẫn xoá được trong menu." />
      ) : (
        <>
          <FlatList
            inverted
            data={items}
            keyExtractor={(item) => item.key}
            renderItem={renderItem}
            contentContainerStyle={styles.list}
            onEndReached={() => void assistant.loadOlder()}
            onEndReachedThreshold={0.3}
            keyboardShouldPersistTaps="handled"
            ListFooterComponent={assistant.loading ? undefined : (
              <Intro showQuick={messages.length === 0 && assistant.pending.length === 0} onPick={ask}
                asked={new Set(messages.filter((m) => m.role === 'USER').map((m) => m.text))} />
            )}
            ListHeaderComponent={assistant.error ? (
              <Text center variant="label" color={colors.danger} style={{ paddingVertical: 8 }}>{assistant.error}</Text>
            ) : undefined}
          />
          <View style={[styles.composerWrap, { paddingBottom: insets.bottom + 8 }]}>
            <View style={styles.composer}>
              <TextInput
                accessibilityLabel="Câu hỏi cho trợ lý"
                placeholder="Kể tình huống hoặc dán tin nhắn đáng ngờ"
                placeholderTextColor={colors.subtle}
                value={text}
                onChangeText={setText}
                maxLength={MAX_TEXT}
                multiline
                style={styles.input}
              />
              <Pressable accessibilityRole="button" accessibilityLabel="Gửi" accessibilityState={{ disabled: !text.trim() }}
                disabled={!text.trim()} onPress={sendTyped} style={[styles.send, !text.trim() && { opacity: 0.4 }]}>
                <SendHorizontal size={20} color={colors.white} />
              </Pressable>
            </View>
          </View>
        </>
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
  list: { paddingHorizontal: 16, paddingVertical: 12, gap: 10, flexGrow: 1 },
  intro: { gap: 12, padding: 16, marginBottom: 8, borderRadius: radius.lg, backgroundColor: colors.surface, borderWidth: 1, borderColor: colors.border },
  introHead: { flexDirection: 'row', alignItems: 'center', gap: 12 },
  introIcon: { width: 48, height: 48, borderRadius: 24, alignItems: 'center', justifyContent: 'center', backgroundColor: colors.primarySoft },
  disclaimer: { flexDirection: 'row', gap: 8, padding: 10, borderRadius: radius.sm, backgroundColor: colors.tealSoft },
  chips: { flexDirection: 'row', flexWrap: 'wrap', gap: 8, marginTop: 4 },
  chipsRow: { gap: 8, paddingVertical: 4, paddingRight: 8 },
  chipRow: { maxWidth: 260 },
  chip: { minHeight: 36, paddingHorizontal: 14, paddingVertical: 6, maxWidth: '100%', justifyContent: 'center', borderRadius: radius.pill, borderWidth: 1, borderColor: colors.primary, backgroundColor: colors.surface },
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
  composerWrap: { paddingHorizontal: 12, paddingTop: 8, backgroundColor: colors.surface, borderTopWidth: StyleSheet.hairlineWidth, borderTopColor: colors.border },
  composer: { flexDirection: 'row', alignItems: 'flex-end', gap: 8 },
  input: { flex: 1, maxHeight: 120, minHeight: 40, paddingHorizontal: 14, paddingVertical: 9, borderRadius: 20, backgroundColor: colors.background,
    fontFamily: fonts.regular, fontSize: 15, color: colors.ink },
  send: { width: 40, height: 40, borderRadius: 20, alignItems: 'center', justifyContent: 'center', backgroundColor: colors.primary },
});
