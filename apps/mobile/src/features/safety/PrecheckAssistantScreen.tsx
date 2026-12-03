import * as Haptics from 'expo-haptics';
import { router } from 'expo-router';
import { ChevronDown, SendHorizontal, ShieldAlert, ShieldCheck, X } from 'lucide-react-native';
import { useEffect, useRef, useState } from 'react';
import { Image, KeyboardAvoidingView, Pressable, ScrollView, StyleSheet, TextInput, View, type ScrollViewInstance } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

import { messageFor } from '@/api/messages';
import type { CheckAnswer, CheckQuestion, CheckVerdict, PrecheckChatReply } from '@/api/transferTypes';
import { Typing } from '@/features/assistant/AssistantScreen';
import { useTransferDraft } from '@/features/transfer/draft';
import { fd } from '@/session/session';
import { Button } from '@/ui/Button';
import { KEYBOARD_BEHAVIOR } from '@/ui/Screen';
import { Notice } from '@/ui/States';
import { Text } from '@/ui/Text';
import { colors, fonts, minTouch, radius } from '@/ui/theme';
import { HELD_NOTE, VERDICT_COPY, VERDICT_LOCK_SECONDS } from './pauseCopy';
import { cancelDraftedTransfer, confirmCancel, TransferSummary, useBackMeansCancel } from './RiskWarningScreen';
import { useSafetySignals } from './SafetySignals';

const SHARK = require('../../../assets/icon.png');
const MAX_TEXT = 500;
const ANSWERS: { value: CheckAnswer; label: string }[] = [
  { value: 'YES', label: 'Có' },
  { value: 'NO', label: 'Không' },
  { value: 'UNSURE', label: 'Tôi không chắc' },
];
/** Shown when even the platform cannot be reached, so the screen is never empty. */
export const LOCAL_GREETING = 'Mình là trợ lý an toàn của Secure Shark. Chưa có tiền nào được chuyển, bạn có thể huỷ lệnh bất cứ lúc nào.';
const CLOSE_TITLE = 'Huỷ kiểm tra và huỷ lệnh?';

interface Line {
  key: string;
  mine: boolean;
  text: string;
  question?: boolean;
}

function Avatar() {
  return <Image source={SHARK} style={styles.avatar} accessibilityIgnoresInvertColors />;
}

/** Seconds left of a lock started when `active` became true (0 when unlocked). */
function useLock(seconds: number, active: boolean) {
  const [left, setLeft] = useState(seconds);
  useEffect(() => {
    if (!active) return undefined;
    const startedAt = Date.now();
    setLeft(seconds);
    const timer = setInterval(() => {
      const remaining = Math.max(0, seconds - Math.floor((Date.now() - startedAt) / 1000));
      setLeft(remaining);
      if (remaining === 0) clearInterval(timer);
    }, 250);
    return () => clearInterval(timer);
  }, [seconds, active]);
  return left;
}

/** A small ring with the seconds left, shown inside a locked button. */
function Countdown({ left }: { left: number }) {
  return (
    <View style={styles.ring} accessibilityLabel={`Còn ${left} giây`}>
      <Text variant="caption" color={colors.muted}>{left}</Text>
    </View>
  );
}

function VerdictCard({ verdict, high, sharing, onContinue }: { verdict: CheckVerdict; high: boolean; sharing: boolean; onContinue: () => void }) {
  const copy = VERDICT_COPY[verdict];
  const left = useLock(VERDICT_LOCK_SECONDS[verdict], true);
  const locked = left > 0 || sharing;
  const tone = verdict === 'RED_FLAG' ? styles.red : verdict === 'UNSURE' ? styles.amber : styles.green;
  const ink = verdict === 'RED_FLAG' ? colors.danger : verdict === 'UNSURE' ? colors.accentInk : colors.success;
  const Icon = verdict === 'OK' ? ShieldCheck : ShieldAlert;
  const held = verdict === 'RED_FLAG' || high;
  const go = verdict === 'OK' ? 'Tiếp tục chuyển' : 'Vẫn chuyển';
  return (
    <View style={[styles.verdict, tone]} accessibilityRole="summary" accessibilityLiveRegion="polite">
      <View style={styles.verdictHead}>
        <Icon size={24} color={ink} />
        <Text variant="heading" color={ink} style={{ flex: 1 }}>{copy.title}</Text>
      </View>
      {copy.steps.map((step) => (
        <Text key={step} style={styles.step}>{'• ' + step}</Text>
      ))}
      {held ? <Text variant="label" color={colors.muted}>{HELD_NOTE}</Text> : null}
      {verdict === 'RED_FLAG' ? (
        <>
          <Button title="Huỷ lệnh" kind="danger" onPress={cancelDraftedTransfer} />
          <Pressable accessibilityRole="button" accessibilityLabel={go} accessibilityState={{ disabled: locked }} disabled={locked}
            onPress={onContinue} style={styles.link}>
            {left > 0 ? <Countdown left={left} /> : null}
            <Text variant="label" color={locked ? colors.subtle : colors.muted} style={{ textDecorationLine: 'underline' }}>{go}</Text>
          </Pressable>
        </>
      ) : verdict === 'UNSURE' ? (
        // Two equal choices, stacked so "Vẫn chuyển" and its countdown never get cut at 360 dp.
        <View style={styles.pair}>
          <Button title={go} kind="secondary" disabled={locked} icon={left > 0 ? <Countdown left={left} /> : undefined} onPress={onContinue} />
          <Button title="Huỷ lệnh" kind="secondary" onPress={cancelDraftedTransfer} />
        </View>
      ) : (
        <>
          <Button title={go} disabled={locked} icon={left > 0 ? <Countdown left={left} /> : undefined} onPress={onContinue} />
          <Pressable accessibilityRole="button" accessibilityLabel="Huỷ lệnh" onPress={cancelDraftedTransfer} style={styles.link}>
            <Text variant="label" color={colors.muted}>Huỷ lệnh</Text>
          </Pressable>
        </>
      )}
    </View>
  );
}

/**
 * P29 addendum, docs/spec.md rules 77-79: the assistant ASKS before the PIN. It greets with the
 * reasons, then asks fixed check questions one at a time ("Câu 1/3"); the user answers with big
 * buttons (Có / Không / Tôi không chắc) or in their own words. The server keeps the answers and
 * decides the verdict card (red, amber, green). "Vẫn chuyển" / "Tiếp tục chuyển" unlock after the
 * card's lock and bring the PIN back with this precheck's id; closing or Android back asks first and
 * cancels. Whether money moves is decided by the platform when the transfer is created.
 */
export function PrecheckAssistantScreen() {
  const insets = useSafeAreaInsets();
  const draft = useTransferDraft();
  const risk = draft.risk;
  const { sharing } = useSafetySignals();
  const [lines, setLines] = useState<Line[]>([]);
  const [question, setQuestion] = useState<CheckQuestion | null>(null);
  const [verdict, setVerdict] = useState<CheckVerdict | null>(null);
  const [answered, setAnswered] = useState(0);
  const [busy, setBusy] = useState(true);
  const [error, setError] = useState('');
  const [typing, setTyping] = useState(false);
  const [text, setText] = useState('');
  const scroll = useRef<ScrollViewInstance>(null);
  const precheckId = risk?.precheckId;
  useBackMeansCancel(CLOSE_TITLE);

  const show = (reply: PrecheckChatReply) => {
    setLines((current) => {
      const next = [...current];
      if (reply.answer) next.push({ key: 'b' + next.length, mine: false, text: reply.answer });
      if (reply.question) next.push({ key: 'q' + next.length, mine: false, text: reply.question.text, question: true });
      return next;
    });
    setQuestion(reply.question);
    setAnswered(reply.answered);
    if (reply.verdict) {
      setVerdict(reply.verdict);
      const kind = reply.verdict === 'RED_FLAG' ? Haptics.NotificationFeedbackType.Error
        : reply.verdict === 'UNSURE' ? Haptics.NotificationFeedbackType.Warning : Haptics.NotificationFeedbackType.Success;
      void Haptics.notificationAsync(kind).catch(() => undefined);
    }
  };

  useEffect(() => {
    if (!precheckId) {
      setBusy(false);
      return undefined;
    }
    let alive = true;
    fd.precheckAssistant(precheckId)
      .then((reply) => {
        if (alive) show(reply);
      })
      .catch((e) => {
        if (!alive) return;
        setLines([{ key: 'greeting', mine: false, text: LOCAL_GREETING }]);
        setError(messageFor(e));
      })
      .finally(() => {
        if (alive) setBusy(false);
      });
    return () => {
      alive = false;
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [precheckId]);

  const reply = async (answer: { choice?: CheckAnswer; message?: string }, shown: string) => {
    if (!precheckId || busy || !question) return;
    setBusy(true);
    setError('');
    setLines((current) => [...current, { key: 'a' + current.length, mine: true, text: shown }]);
    try {
      show(await fd.precheckAssistant(precheckId, answer));
      setTyping(false);
      setText('');
    } catch (e) {
      setError(messageFor(e));
    } finally {
      setBusy(false);
    }
  };

  const proceed = () => {
    if (!precheckId || !verdict) return;
    draft.set({ precheckId, resumePin: true, afterSend: 'receipt' });
    router.back();
  };

  const total = question?.total ?? 3;
  const number = verdict ? total : question?.number ?? Math.min(answered + 1, total);
  const progress = verdict ? 1 : Math.max(0, (number - 1) / total);
  return (
    <KeyboardAvoidingView style={[styles.page, { paddingTop: insets.top }]} behavior={KEYBOARD_BEHAVIOR}>
      <View style={styles.header}>
        <Avatar />
        <View style={{ flex: 1 }}>
          <Text variant="heading" accessibilityRole="header" numberOfLines={1}>Trợ lý an toàn</Text>
          <Text variant="caption" color={colors.muted}>{verdict ? 'Đã kiểm tra xong' : `Câu ${number}/${total}`}</Text>
        </View>
        <Pressable accessibilityRole="button" accessibilityLabel="Đóng" onPress={() => confirmCancel(CLOSE_TITLE)} style={styles.icon}>
          <X size={24} color={colors.ink} />
        </Pressable>
      </View>
      <View style={styles.track} accessibilityRole="progressbar" accessibilityValue={{ min: 0, max: total, now: verdict ? total : number - 1 }}>
        <View style={[styles.bar, { width: `${Math.round(progress * 100)}%` }]} />
      </View>
      <View style={styles.pinned}><TransferSummary compact /></View>
      <ScrollView
        ref={scroll}
        style={{ flex: 1 }}
        contentContainerStyle={styles.list}
        keyboardShouldPersistTaps="handled"
        onContentSizeChange={() => scroll.current?.scrollToEnd({ animated: true })}
      >
        {lines.map((line) => (
          <View key={line.key} style={[styles.wrap, line.mine ? styles.right : styles.left]}>
            <View style={styles.row}>
              {line.mine ? null : <Avatar />}
              <View style={[styles.bubble, line.mine ? styles.mine : styles.theirs, { flexShrink: 1 }]}>
                <Text variant={line.question ? 'bodyStrong' : 'body'} color={line.mine ? colors.white : colors.ink} style={styles.bubbleText}>
                  {line.text}
                </Text>
              </View>
            </View>
          </View>
        ))}
        {busy ? <Typing /> : null}
        {verdict ? <VerdictCard verdict={verdict} high={risk?.level === 'HIGH'} sharing={sharing} onContinue={proceed} /> : null}
        {error ? (
          <View accessibilityLiveRegion="polite">
            <Notice tone="danger" message={error} />
          </View>
        ) : null}
        {!precheckId ? <Notice tone="danger" message="Phiên kiểm tra đã kết thúc. Hãy huỷ và tạo lại lệnh." /> : null}
        {!question && !verdict && !busy ? (
          <Button title="Huỷ lệnh" kind="secondary" onPress={cancelDraftedTransfer} />
        ) : null}
      </ScrollView>
      {question && !verdict ? (
        <View style={[styles.answers, { paddingBottom: insets.bottom + 12 }]}>
          {ANSWERS.map((option) => (
            <Pressable key={option.value} accessibilityRole="button" accessibilityLabel={option.label}
              accessibilityState={{ disabled: busy }} disabled={busy}
              onPress={() => void reply({ choice: option.value }, option.label)} style={[styles.answer, busy && { opacity: 0.5 }]}>
              <Text variant="bodyStrong" color={colors.primary} style={{ fontSize: 17 }}>{option.label}</Text>
            </Pressable>
          ))}
          {typing ? (
            <View style={styles.composer}>
              <TextInput value={text} onChangeText={setText} placeholder="Trả lời bằng lời của bạn" placeholderTextColor={colors.subtle}
                maxLength={MAX_TEXT} multiline autoFocus accessibilityLabel="Câu trả lời khác" style={styles.input} />
              <Pressable accessibilityRole="button" accessibilityLabel="Gửi câu trả lời" disabled={!text.trim() || busy}
                onPress={() => void reply({ message: text.trim() }, text.trim())}
                style={[styles.send, (!text.trim() || busy) && { opacity: 0.4 }]}>
                <SendHorizontal size={20} color={colors.white} />
              </Pressable>
            </View>
          ) : (
            <Pressable accessibilityRole="button" accessibilityLabel="Trả lời khác" onPress={() => setTyping(true)} style={styles.other}>
              <Text variant="label" color={colors.muted}>Trả lời khác…</Text>
              <ChevronDown size={16} color={colors.muted} />
            </Pressable>
          )}
        </View>
      ) : null}
    </KeyboardAvoidingView>
  );
}

const styles = StyleSheet.create({
  page: { flex: 1, backgroundColor: colors.background },
  header: { flexDirection: 'row', alignItems: 'center', gap: 10, minHeight: 60, paddingLeft: 16, paddingRight: 4, backgroundColor: colors.surface },
  icon: { width: minTouch, height: minTouch, alignItems: 'center', justifyContent: 'center' },
  avatar: { width: 32, height: 32, borderRadius: 16 },
  track: { height: 4, backgroundColor: colors.border },
  bar: { height: 4, backgroundColor: colors.primary },
  pinned: { paddingHorizontal: 16, paddingVertical: 8, backgroundColor: colors.background },
  list: { paddingHorizontal: 16, paddingVertical: 8, gap: 10, flexGrow: 1 },
  left: { alignSelf: 'flex-start' },
  right: { alignSelf: 'flex-end' },
  wrap: { maxWidth: '90%' },
  row: { flexDirection: 'row', gap: 8, alignItems: 'flex-end' },
  bubble: { paddingHorizontal: 14, paddingVertical: 10, borderRadius: 18 },
  bubbleText: { fontSize: 16, lineHeight: 23 },
  mine: { backgroundColor: colors.primary, borderBottomRightRadius: 6 },
  theirs: { backgroundColor: colors.surface, borderBottomLeftRadius: 6, borderWidth: StyleSheet.hairlineWidth, borderColor: colors.border },
  verdict: { padding: 16, gap: 10, borderRadius: radius.lg, borderWidth: 1, marginTop: 4 },
  red: { backgroundColor: colors.dangerSoft, borderColor: '#F5B8BE' },
  amber: { backgroundColor: colors.accentSoft, borderColor: '#F7D2BD' },
  green: { backgroundColor: colors.successSoft, borderColor: '#A8E0CA' },
  verdictHead: { flexDirection: 'row', alignItems: 'center', gap: 10 },
  step: { fontSize: 16, lineHeight: 23, color: colors.ink },
  link: { minHeight: minTouch, flexDirection: 'row', gap: 8, alignItems: 'center', justifyContent: 'center' },
  pair: { gap: 10 },
  ring: { width: 26, height: 26, borderRadius: 13, borderWidth: 2, borderColor: colors.subtle, alignItems: 'center', justifyContent: 'center' },
  answers: { gap: 10, paddingHorizontal: 16, paddingTop: 12, backgroundColor: colors.surface,
    borderTopWidth: StyleSheet.hairlineWidth, borderTopColor: colors.border },
  answer: { minHeight: 52, borderRadius: radius.md, borderWidth: 1.5, borderColor: colors.primary, alignItems: 'center', justifyContent: 'center',
    backgroundColor: colors.surface },
  other: { minHeight: minTouch, flexDirection: 'row', gap: 6, alignItems: 'center', justifyContent: 'center' },
  composer: { flexDirection: 'row', alignItems: 'flex-end', gap: 8 },
  input: { flex: 1, maxHeight: 96, minHeight: 48, paddingHorizontal: 14, paddingVertical: 10, borderRadius: radius.lg,
    borderWidth: 1, borderColor: colors.border, backgroundColor: colors.background, fontFamily: fonts.regular, fontSize: 16, color: colors.ink },
  send: { width: 48, height: 48, borderRadius: 24, alignItems: 'center', justifyContent: 'center', backgroundColor: colors.primary },
});
