import { router } from 'expo-router';
import { ShieldCheck } from 'lucide-react-native';
import { useEffect, useState } from 'react';
import { StyleSheet, View } from 'react-native';

import { messageFor } from '@/api/messages';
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

  const open = () => {
    setError('');
    setSheet(true);
  };

  return (
    <Screen title="Xác nhận giao dịch" back footer={<Button title="Chuyển tiền" onPress={open} />}>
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
