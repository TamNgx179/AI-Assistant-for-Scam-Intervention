import { router, useFocusEffect } from 'expo-router';
import {
  ClipboardPaste, Clock, Eye, MonitorSmartphone, Pencil, Phone, Repeat, ShieldAlert, ShieldCheck, UserPlus, Users, Wallet,
  type LucideIcon,
} from 'lucide-react-native';
import { useCallback } from 'react';
import { Alert, BackHandler, Pressable, StyleSheet, View } from 'react-native';
import { clearFlow } from '@/features/transfer/flow';
import { useTransferDraft } from '@/features/transfer/draft';
import { Avatar } from '@/ui/Avatar';
import { Button } from '@/ui/Button';
import { formatMoney } from '@/ui/format';
import { Screen } from '@/ui/Screen';
import { Notice } from '@/ui/States';
import { Text } from '@/ui/Text';
import { colors, minTouch, radius } from '@/ui/theme';
import { toast } from '@/ui/Toast';
import { CANCELLED_TOAST, REASON_SHORT, WARNING_LEAD, WARNING_SAFE, WARNING_TITLE } from './pauseCopy';

const ICONS: Record<string, LucideIcon> = {
  CALL_ACTIVE: Phone,
  NEW_RECIPIENT: UserPlus,
  SCREEN_SHARED: MonitorSmartphone,
  DRAINS_BALANCE: Wallet,
  LARGE_SHARE: Wallet,
  SENSITIVE_IN_CALL: Eye,
  RAPID_NEW_PAYEES: Users,
  APP_SWITCHING: Repeat,
  AMOUNT_EDITS: Pencil,
  HESITATION: Clock,
  ACCOUNT_PASTED: ClipboardPaste,
};

/** Cancels the drafted transfer: nothing was created, so nothing is sent. */
export function cancelDraftedTransfer() {
  useTransferDraft.getState().clear();
  clearFlow();
  if (router.canDismiss()) router.dismissAll();
  else router.replace('/');
  toast(CANCELLED_TOAST);
}

/** Android back and the close button: ask first, then cancel the transfer (P29 addendum). */
export function confirmCancel(title = 'Huỷ lệnh chuyển tiền?') {
  Alert.alert(title, 'Không có tiền nào được chuyển.', [
    { text: 'Ở lại', style: 'cancel' },
    { text: 'Huỷ lệnh', style: 'destructive', onPress: cancelDraftedTransfer },
  ]);
}

/** While focused, the Android back button asks before cancelling instead of leaving silently. */
export function useBackMeansCancel(title?: string) {
  useFocusEffect(
    useCallback(() => {
      const sub = BackHandler.addEventListener('hardwareBackPress', () => {
        confirmCancel(title);
        return true;
      });
      return () => sub.remove();
    }, [title]),
  );
}

/** "•••• 938": enough to recognise the account, not enough to copy it. */
export const maskedAccount = (account?: string | null) => (account ? '•••• ' + account.slice(-3) : '');

/** Who receives and how much, for the warning and pinned at the top of the check. */
export function TransferSummary({ compact = false }: { compact?: boolean }) {
  const draft = useTransferDraft();
  const recipient = draft.recipient;
  const amount = Number(draft.amount);
  const name = recipient?.username ? '@' + recipient.username : 'Người nhận';
  return (
    <View style={[styles.summary, compact && styles.summaryCompact]} accessibilityLabel={`Chuyển ${formatMoney(amount)} tới ${name}`}>
      <Avatar name={recipient?.username ?? recipient?.accountNumber ?? '?'} uri={recipient?.avatarUrl} size={compact ? 32 : 44} />
      <View style={{ flex: 1 }}>
        <Text variant="bodyStrong" numberOfLines={1}>{name}</Text>
        <Text variant="caption" color={colors.muted}>{maskedAccount(recipient?.accountNumber)}</Text>
      </View>
      <Text variant={compact ? 'bodyStrong' : 'heading'}>{amount > 0 ? formatMoney(amount) : ''}</Text>
    </View>
  );
}

/**
 * P29 warning (docs/spec.md rule 78, addendum UI): before the PIN when the risk score is WARN or HIGH.
 * A calm amber card with a shield, at most two reasons as icon rows in plain words, the transfer
 * summary, "Chưa có tiền nào được chuyển", then "Kiểm tra cùng trợ lý" (the only way on) or "Huỷ lệnh".
 */
export function RiskWarningScreen() {
  const draft = useTransferDraft();
  const risk = draft.risk;
  useBackMeansCancel();
  const reasons = (risk?.topReasons ?? []).filter((code) => REASON_SHORT[code]).slice(0, 2);
  return (
    <Screen
      title="Kiểm tra an toàn"
      footer={
        <View style={{ gap: 6 }}>
          <Button title="Kiểm tra cùng trợ lý" icon={<ShieldCheck size={18} color={colors.white} />} disabled={!risk}
            onPress={() => router.replace('/transfer/assistant')} />
          <Pressable accessibilityRole="button" accessibilityLabel="Huỷ lệnh" onPress={cancelDraftedTransfer} style={styles.textButton}>
            <Text variant="bodyStrong" color={colors.muted}>Huỷ lệnh</Text>
          </Pressable>
        </View>
      }
    >
      <View style={styles.card}>
        <View style={styles.head}>
          <View style={styles.shield}><ShieldAlert size={26} color={colors.accentInk} /></View>
          <Text variant="title" style={{ flex: 1 }} accessibilityRole="header">{WARNING_TITLE}</Text>
        </View>
        <Text style={styles.lead}>{WARNING_LEAD}</Text>
        {reasons.map((code) => {
          const Icon = ICONS[code] ?? ShieldAlert;
          return (
            <View key={code} style={styles.reason}>
              <View style={styles.reasonIcon}><Icon size={18} color={colors.accentInk} /></View>
              <Text style={styles.reasonText}>{REASON_SHORT[code]}</Text>
            </View>
          );
        })}
      </View>
      <TransferSummary />
      <View style={styles.safe}>
        <ShieldCheck size={18} color={colors.success} />
        <Text variant="bodyStrong" color={colors.success}>{WARNING_SAFE}</Text>
      </View>
      {risk ? null : <Notice tone="danger" message="Phiên kiểm tra đã kết thúc. Hãy huỷ và tạo lại lệnh." />}
      <Text variant="caption" color={colors.muted} style={{ marginTop: 8 }}>
        Trợ lý không bao giờ hỏi mã OTP, mã PIN hay mật khẩu của bạn.
      </Text>
    </Screen>
  );
}

const styles = StyleSheet.create({
  card: { padding: 18, gap: 12, borderRadius: radius.lg, backgroundColor: colors.accentSoft, borderWidth: 1, borderColor: '#F7D2BD', marginBottom: 12 },
  head: { flexDirection: 'row', alignItems: 'center', gap: 12 },
  shield: { width: 48, height: 48, borderRadius: 24, alignItems: 'center', justifyContent: 'center', backgroundColor: colors.surface },
  lead: { fontSize: 16, lineHeight: 24, color: colors.ink },
  reason: { flexDirection: 'row', alignItems: 'center', gap: 12, minHeight: 44 },
  reasonIcon: { width: 36, height: 36, borderRadius: 18, alignItems: 'center', justifyContent: 'center', backgroundColor: colors.surface },
  reasonText: { flex: 1, fontSize: 16, lineHeight: 22, color: colors.ink },
  summary: { flexDirection: 'row', alignItems: 'center', gap: 12, padding: 14, borderRadius: radius.lg, backgroundColor: colors.surface,
    borderWidth: StyleSheet.hairlineWidth, borderColor: colors.border, marginBottom: 12 },
  summaryCompact: { padding: 10, marginBottom: 0, borderRadius: radius.md },
  safe: { flexDirection: 'row', alignItems: 'center', gap: 8, paddingHorizontal: 4 },
  textButton: { minHeight: minTouch, alignItems: 'center', justifyContent: 'center' },
});
