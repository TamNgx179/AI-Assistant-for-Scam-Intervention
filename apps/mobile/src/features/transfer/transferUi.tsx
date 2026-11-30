import { BadgeCheck, ShieldCheck } from 'lucide-react-native';
import { StyleSheet, View } from 'react-native';

import type { Recipient } from '@/api/types';
import { Avatar } from '@/ui/Avatar';
import { Card } from '@/ui/Card';
import { formatMoney, groupAccount } from '@/ui/format';
import { Text } from '@/ui/Text';
import { colors, radius } from '@/ui/theme';

export const transferLabels = { HELD: 'Đang xác minh', RELEASED: 'Chuyển tiền thành công', CANCELLED: 'Đã huỷ', EXPIRED: 'Đã hết hạn' };
export const dateText = (time: string) => new Date(time).toLocaleString('vi-VN');

/**
 * Who the money goes to, MoMo-style: photo (or initials), @username and the full account number,
 * with a strip saying the transfer is checked before money moves. It states what the platform does,
 * not a fraud-report lookup the backend does not have.
 */
export function RecipientSummary({ recipient }: { recipient: Pick<Recipient, 'username' | 'accountNumber' | 'avatarUrl'> }) {
  return (
    <Card raised={1} style={styles.card}>
      <View style={styles.row}>
        <Avatar name={recipient.username ?? recipient.accountNumber} uri={recipient.avatarUrl} size={56} />
        <View style={{ flex: 1 }}>
          <View style={styles.name}>
            <Text variant="heading" numberOfLines={1} style={{ flexShrink: 1 }}>
              {recipient.username ? '@' + recipient.username : 'Người nhận'}
            </Text>
            <BadgeCheck size={18} color={colors.primary} accessibilityLabel="Tài khoản Secure Shark" />
          </View>
          <Text color={colors.muted}>{groupAccount(recipient.accountNumber)}</Text>
        </View>
      </View>
      <View style={styles.strip}>
        <ShieldCheck size={18} color={colors.success} />
        <Text variant="label" color={colors.success} style={{ flex: 1 }}>
          Secure Shark kiểm tra an toàn trước khi tiền được chuyển
        </Text>
      </View>
    </Card>
  );
}

export function Recap({ amount, note, account }: { amount: number; note: string; account: string }) {
  return (
    <Card style={{ gap: 16, marginVertical: 16 }}>
      <Text variant="money">{formatMoney(amount)}</Text>
      <Text>Nguồn tiền: Ví Secure Shark</Text>
      <Text>Số tài khoản nhận: {groupAccount(account)}</Text>
      <Text>Nội dung chuyển khoản: {note || 'Không có'}</Text>
    </Card>
  );
}

const styles = StyleSheet.create({
  card: { marginBottom: 16, padding: 0, overflow: 'hidden' },
  row: { flexDirection: 'row', alignItems: 'center', gap: 14, padding: 16 },
  name: { flexDirection: 'row', alignItems: 'center', gap: 6 },
  strip: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 8,
    paddingHorizontal: 16,
    paddingVertical: 10,
    backgroundColor: colors.successSoft,
    borderBottomLeftRadius: radius.md,
    borderBottomRightRadius: radius.md,
  },
});
