import { router, useFocusEffect } from 'expo-router';
import { ShieldCheck } from 'lucide-react-native';
import { useCallback, useEffect, useRef, useState } from 'react';
import { StyleSheet, View } from 'react-native';

import { messageFor } from '@/api/messages';
import { useFeatures } from '@/features/flags/useFeatures';
import { signalValues, useSafetySignals, useSecureWindow } from '@/features/safety/SafetySignals';
import { fd } from '@/session/session';
import { sessionEpoch } from '@/session/epoch';
import { useSession } from '@/session/store';
import { Avatar } from '@/ui/Avatar';
import { Button } from '@/ui/Button';
import { Card } from '@/ui/Card';
import { formatMoney, groupAccount } from '@/ui/format';
import { PinSheet } from '@/ui/PinSheet';
import { Screen } from '@/ui/Screen';
import { Notice } from '@/ui/States';
import { Text } from '@/ui/Text';
import { colors } from '@/ui/theme';

import { useTransferDraft } from './draft';
import { pendingIntent } from './intent';
import { useSendTransfer } from './useSendTransfer';
import { useTransferBehaviour } from './useTransferBehaviour';

function Line({ label, value, strong = false, last = false }: { label: string; value: string; strong?: boolean; last?: boolean }) {
  return (
    <View style={[styles.line, !last && styles.lineBorder]}>
      <Text color={colors.muted}>{label}</Text>
      <Text variant={strong ? 'heading' : 'bodyStrong'} style={styles.lineValue}>
        {value}
      </Text>
    </View>
  );
}

/**
 * MoMo-style confirmation: who receives (photo, @username, account), the detail rows and the total,
 * then "Chuyển tiền" opens the PIN popup on this screen. An unresolved earlier send is shown instead
 * of the draft and is re-sent with its original idempotency key.
 */
export function TransferReviewScreen() {
  const draft = useTransferDraft();
  const owner = useSession((s) => s.me?.id);
  const { call, collector } = useTransferBehaviour(owner);
  const { send, busy, error, setError } = useSendTransfer(owner, collector);
  const [ready, setReady] = useState(false);
  const [loadError, setLoadError] = useState('');
  const [sheet, setSheet] = useState(false);
  const safety = useSafetySignals();
  const { isOn } = useFeatures();
  const [checking, setChecking] = useState(false);
  // P29: time on this screen before "Chuyển tiền" (confirmDwellMs), from the latest focus.
  const focusedAt = useRef(Date.now());
  useSecureWindow();
  // P28a rule 68: sharing closes an open PIN sheet; confirmation stays locked until it stops.
  useEffect(() => {
    if (safety.sharing) setSheet(false);
  }, [safety.sharing]);
  // P28a: back from "Khoan đã" with "Vẫn chuyển" or "Nói chuyện với trợ lý": ask for the PIN.
  // P29: back from the assistant chat with "Vẫn chuyển": ask for the PIN too.
  useFocusEffect(
    useCallback(() => {
      focusedAt.current = Date.now();
      const state = useTransferDraft.getState();
      if (state.resumePin) {
        state.set({ resumePin: false });
        if (!safety.sharing) setSheet(true);
      }
    }, [safety.sharing]),
  );

  useEffect(() => {
    const epoch = sessionEpoch();
    let active = true;
    if (!owner) return;
    void pendingIntent(owner)
      .then((intent) => {
        if (active && epoch === sessionEpoch()) {
          if (intent) draft.set({ owner, intent });
          setReady(true);
        }
      })
      .catch((e) => {
        if (active) setLoadError(messageFor(e));
      });
    return () => {
      active = false;
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [owner]);

  const intent = draft.owner === owner ? draft.intent : null;
  const recipient = draft.owner === owner ? draft.recipient : null;
  const amount = intent?.amountMinor ?? Number(draft.amount);
  const account = intent?.recipient ?? recipient?.accountNumber;
  const shown = recipient && recipient.accountNumber === account ? recipient : null;
  const note = intent?.note ?? draft.note;

  if (!ready || !account) {
    return (
      <Screen title="Xác nhận giao dịch" back>
        <Notice message={loadError || 'Chọn người nhận và nhập số tiền trước.'} />
      </Screen>
    );
  }

  // P29: opening the PIN is no longer "sensitive_screen_in_call"; that signal now means the balance,
  // the receive QR or the account number was opened during a call (SafetySignals.markSensitive).
  const showPin = () => setSheet(true);
  const open = async () => {
    setError('');
    if (safety.sharing || checking) return;
    // A pending intent is re-sent with its own key; a pause already answered is not asked again, and
    // neither is a P29 chat already held for this very recipient and amount.
    const chatted = !!draft.precheckId && draft.risk?.precheckId === draft.precheckId
      && draft.risk.recipient === draft.recipient?.accountNumber && draft.risk.amountMinor === Number(draft.amount);
    if (intent || draft.pauseAnswer || chatted || !isOn('PAUSE_CHECK') || !draft.recipient) {
      showPin();
      return;
    }
    // P28a rule 64: ask the platform first. Never skip the pause because the check failed (EC-4).
    setChecking(true);
    const epoch = sessionEpoch();
    try {
      await Promise.race([collector?.flush(), new Promise((resolve) => setTimeout(resolve, 1200))]);
      const snapshot = collector?.snapshot();
      // P29 (rule 72): these are sent again unchanged with the transfer, so time spent in the chat
      // does not count as hesitation.
      const scoreSignals = {
        amountEdits: draft.amountEdits,
        backtracks: Math.max(0, draft.reviewVisits - 1),
        confirmDwellMs: Math.min(3_600_000, Math.max(0, Date.now() - focusedAt.current)),
      };
      const result = await fd.precheckTransfer({
        recipient: draft.recipient.accountNumber,
        amountMinor: Number(draft.amount),
        signals: {
          ...(snapshot?.signals ?? draft.signals ?? { msFromOpenToConfirm: 0, accountPasted: false, backgroundCount: 0, confirmAttempts: 1 }),
          ...scoreSignals,
          ...signalValues(safety),
        },
        sessionId: snapshot?.sessionId ?? draft.sessionId,
      });
      if (epoch !== sessionEpoch()) return;
      draft.set({ scoreSignals, precheckId: null });
      if ((result.level === 'WARN' || result.level === 'HIGH') && result.precheckId) {
        // P29: warning, then the assistant chat; "Vẫn chuyển" there brings the PIN back here.
        draft.set({
          risk: {
            level: result.level,
            topReasons: result.topReasons ?? result.reasons,
            precheckId: result.precheckId,
            recipient: draft.recipient.accountNumber,
            amountMinor: Number(draft.amount),
          },
        });
        router.push('/transfer/warning');
      } else if (result.pause) {
        draft.set({ pause: { reasons: result.reasons, question: result.question } });
        router.push('/transfer/pause');
      } else {
        showPin();
      }
    } catch (e) {
      if (epoch === sessionEpoch()) setError(messageFor(e));
    } finally {
      setChecking(false);
    }
  };
  return (
    <Screen
      title="Xác nhận giao dịch"
      back
      footer={<Button title="Chuyển tiền" loading={checking} disabled={safety.sharing} onPress={() => void open()} />}
    >
      <View style={styles.who}>
        <Avatar name={shown?.username ?? account} uri={shown?.avatarUrl} size={72} />
        <Text variant="caption" color={colors.muted}>
          Chuyển tiền tới
        </Text>
        <Text variant="title" center numberOfLines={1}>
          {shown?.username ? '@' + shown.username : 'Tài khoản ' + groupAccount(account)}
        </Text>
        {shown?.username ? <Text color={colors.muted}>{groupAccount(account)}</Text> : null}
      </View>

      {intent && (
        <>
          <Notice message="Lần gửi trước chưa rõ kết quả. Chuyển tiền lần này dùng đúng mã lệnh cũ, không tạo giao dịch mới." />
          <Button title="Xem lịch sử trước" kind="secondary" onPress={() => router.push('/history')} style={{ marginBottom: 16 }} />
        </>
      )}
      {safety.sharing && (
        <Notice tone="danger" message="Tạm khoá chuyển tiền khi màn hình đang được chia sẻ. Hãy dừng chia sẻ để tiếp tục." />
      )}
      {!sheet && error ? <Notice tone="danger" message={error} /> : null}
      {call.state === 'active' && <Notice message="Bạn đang có cuộc gọi. Hãy xác minh độc lập trước khi tiếp tục." />}

      <Card raised={1} style={styles.card}>
        <Line label="Số tiền" value={formatMoney(amount)} />
        <Line label="Phí giao dịch" value="Miễn phí" />
        <Line label="Nguồn tiền" value="Ví Secure Shark" />
        <Line label="Nội dung" value={note || 'Không có'} last />
      </Card>
      <Card raised={1} style={[styles.card, styles.total]}>
        <Text variant="bodyStrong">Tổng tiền</Text>
        <Text variant="title" color={colors.primary}>
          {formatMoney(amount)}
        </Text>
      </Card>
      <View style={styles.safe}>
        <ShieldCheck size={16} color={colors.success} />
        <Text variant="caption" color={colors.muted} style={{ flex: 1 }}>
          Kiểm tra kỹ người nhận và số tiền. Chỉ chuyển khi bạn tự quyết định.
        </Text>
      </View>

      <PinSheet
        visible={sheet}
        onClose={() => setSheet(false)}
        busy={busy}
        error={error}
        subtitle={`${formatMoney(amount)} tới ${shown?.username ? '@' + shown.username : groupAccount(account)}`}
        warning={call.state === 'active' ? 'Bạn đang có cuộc gọi. Đừng xác nhận nếu đang bị hối thúc chuyển tiền.' : undefined}
        onSubmit={send}
        onForgot={() => {
          setSheet(false);
          router.push({ pathname: '/pin-security', params: { mode: 'reset' } });
        }}
      />
    </Screen>
  );
}

const styles = StyleSheet.create({
  who: { alignItems: 'center', gap: 4, marginTop: 4, marginBottom: 20 },
  card: { paddingVertical: 4, marginBottom: 12 },
  line: { flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between', gap: 12, minHeight: 52, paddingVertical: 10 },
  lineBorder: { borderBottomWidth: StyleSheet.hairlineWidth, borderBottomColor: colors.border },
  lineValue: { flexShrink: 1, textAlign: 'right' },
  total: { flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between', paddingVertical: 16 },
  safe: { flexDirection: 'row', alignItems: 'center', gap: 8, marginTop: 4, paddingHorizontal: 4 },
});
