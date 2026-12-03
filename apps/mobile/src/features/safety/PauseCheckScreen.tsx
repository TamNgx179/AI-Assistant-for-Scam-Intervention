import { router } from 'expo-router';
import { Bot, ShieldAlert } from 'lucide-react-native';
import { useEffect, useState } from 'react';
import { StyleSheet, View } from 'react-native';
import { clearFlow } from '@/features/transfer/flow';
import { useTransferDraft } from '@/features/transfer/draft';
import { Button } from '@/ui/Button';
import { Card } from '@/ui/Card';
import { formatMoney } from '@/ui/format';
import { Screen } from '@/ui/Screen';
import { Notice } from '@/ui/States';
import { Text } from '@/ui/Text';
import { colors } from '@/ui/theme';
import { toast } from '@/ui/Toast';
import { FALLBACK_QUESTION, guidanceFor, PAUSE_LOCK_SECONDS, PAUSE_TITLE, reasonLines, type PauseAnswer } from './pauseCopy';
import { useSafetySignals } from './SafetySignals';

/**
 * Mức 3 (P28a, docs/spec.md rules 64–67): shown before the PIN when the platform would hold this
 * transfer. One concrete reason, one question, three choices. "Huỷ lệnh" creates nothing;
 * "Vẫn chuyển" unlocks after PAUSE_LOCK_SECONDS and is not available while the screen is shared;
 * both other choices go back to the PIN, and the platform then holds the transfer (rule 65).
 * This is an app screen, not the AI chat: the chat opens only from "Nói chuyện với trợ lý".
 */
export function PauseCheckScreen() {
  const draft = useTransferDraft();
  const { sharing } = useSafetySignals();
  const [answer, setAnswer] = useState<'YES' | 'NO' | null>(null);
  const [left, setLeft] = useState(PAUSE_LOCK_SECONDS);
  useEffect(() => {
    // Counts from when the screen opened; a call ending or sharing changing does not reset it.
    const startedAt = Date.now();
    const timer = setInterval(() => {
      const remaining = Math.max(0, PAUSE_LOCK_SECONDS - Math.floor((Date.now() - startedAt) / 1000));
      setLeft(remaining);
      if (remaining === 0) clearInterval(timer);
    }, 250);
    return () => clearInterval(timer);
  }, []);

  const pause = draft.pause;
  const question = pause?.question ?? FALLBACK_QUESTION;
  const amount = draft.intent?.amountMinor ?? Number(draft.amount);
  const chosen: PauseAnswer = answer ?? 'SKIPPED';

  const cancel = () => {
    draft.clear();
    clearFlow();
    if (router.canDismiss()) router.dismissAll();
    else router.replace('/');
    toast('Đã huỷ. Không có tiền nào được chuyển.');
  };
  const proceed = (afterSend: 'receipt' | 'verify') => {
    draft.set({ pauseAnswer: chosen, resumePin: true, afterSend });
    router.back();
  };

  const locked = left > 0 || sharing;
  const continueTitle = left > 0 ? `Vẫn chuyển (${left} giây)` : 'Vẫn chuyển';
  return (
    <Screen
      title={PAUSE_TITLE}
      back
      footer={
        <View style={{ gap: 10 }}>
          {answer === 'YES' ? (
            <>
              <Button title="Huỷ lệnh" onPress={cancel} />
              <Button
                title="Nói chuyện với trợ lý"
                kind="secondary"
                icon={<Bot size={18} color={colors.ink} />}
                onPress={() => proceed('verify')}
              />
            </>
          ) : (
            <>
              <Button title="Nói chuyện với trợ lý" icon={<Bot size={18} color={colors.white} />} onPress={() => proceed('verify')} />
              <Button title="Huỷ lệnh" kind="danger" onPress={cancel} />
            </>
          )}
          <Button title={continueTitle} kind="ghost" disabled={locked} onPress={() => proceed('receipt')} />
        </View>
      }
    >
      <Card raised={1} style={styles.card}>
        <View style={styles.head}>
          <ShieldAlert size={22} color={colors.danger} />
          <Text variant="bodyStrong" style={{ flex: 1 }}>
            {amount > 0 ? `Trước khi chuyển ${formatMoney(amount)}` : 'Trước khi chuyển tiền'}
          </Text>
        </View>
        {reasonLines(pause?.reasons ?? []).map((line) => (
          <Text key={line} color={colors.ink} style={styles.reason}>
            {'• ' + line}
          </Text>
        ))}
      </Card>
      <Card raised={1} style={styles.card}>
        <Text variant="bodyStrong" accessibilityRole="header">
          {question.text}
        </Text>
        <View style={styles.answers}>
          <Button
            title="Có"
            kind={answer === 'YES' ? 'primary' : 'secondary'}
            style={{ flex: 1 }}
            accessibilityHint="Có người đang hướng dẫn tôi"
            onPress={() => setAnswer('YES')}
          />
          <Button
            title="Không"
            kind={answer === 'NO' ? 'primary' : 'secondary'}
            style={{ flex: 1 }}
            onPress={() => setAnswer('NO')}
          />
        </View>
      </Card>
      {answer === 'YES' ? <Notice tone="danger" message={guidanceFor(question.id)} /> : null}
      {sharing ? <Notice tone="danger" message="Tạm khoá chuyển tiền khi màn hình đang được chia sẻ. Hãy dừng chia sẻ để tiếp tục." /> : null}
      <Text variant="caption" color={colors.muted} accessibilityLiveRegion="polite">
        {left > 0
          ? `Bạn có thể chọn "Vẫn chuyển" sau ${PAUSE_LOCK_SECONDS} giây. Lệnh sẽ được giữ lại để xác minh trước khi tiền đi.`
          : 'Nếu vẫn chuyển, lệnh được giữ lại để xác minh trước khi tiền đi. Bạn có thể huỷ bất cứ lúc nào.'}
      </Text>
    </Screen>
  );
}

const styles = StyleSheet.create({
  card: { padding: 16, marginBottom: 12, gap: 8 },
  head: { flexDirection: 'row', alignItems: 'center', gap: 10, marginBottom: 2 },
  reason: { lineHeight: 22 },
  answers: { flexDirection: 'row', gap: 10, marginTop: 6 },
});
